/*
 * Preloaded into Soloist on Android, where glibc cannot find the network on its own.
 *
 * Android keeps no /etc/resolv.conf, so glibc's resolver has no server to ask, and apps may not list network
 * interfaces through netlink, which glibc's getifaddrs needs. The Sonora app knows both, so name lookups and the
 * interface list are asked of it over the abstract Unix socket named by SONORA_SOLOIST_BRIDGE:
 *   "R <name>\n"  answered by one address per line, then an empty line
 *   "I\n"         answered by "<name> <flags> <address> <prefix>" per line, then an empty line
 * Numeric addresses and anything the app cannot answer fall back to glibc.
 *
 * Android also filters the system calls an app may make, and stops it with SIGSYS on one it does not allow. glibc tries
 * some newer calls first (clone3, faccessat2, rseq) and goes back to older ones when the kernel says it lacks them, so
 * a blocked call is answered here as missing (ENOSYS) instead. accept is the one blocked call with no such way back:
 * Android only allows accept4, so accept is made through that.
 *
 * Soloist joins its mDNS groups on "any" interface, which the kernel picks through the main routing table. Android
 * routes per network instead, so that pick can fail or land on mobile data, and the questions Spotify apps ask on the
 * Wi-Fi then never arrive. Such a join is repeated here on every interface the app lists.
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <signal.h>
#include <ucontext.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netdb.h>
#include <netinet/in.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#define EXPORT __attribute__((visibility("default")))

#define NR_ACCEPT 202
#define NR_ACCEPT4 242

/* A system call made directly, answered as the kernel does: the result, or a negative error number. */
static long direct(long number, long a, long b, long c, long d) {
    register long x8 __asm__("x8") = number;
    register long x0 __asm__("x0") = a;
    register long x1 __asm__("x1") = b;
    register long x2 __asm__("x2") = c;
    register long x3 __asm__("x3") = d;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static void blocked(int signal, siginfo_t *info, void *context) {
    (void)signal;
    ucontext_t *uc = context;
    if (info->si_syscall == NR_ACCEPT) {
        /* Reached only by code that does not go through accept() below. */
        uc->uc_mcontext.regs[0] = (unsigned long long)direct(NR_ACCEPT4, (long)uc->uc_mcontext.regs[0],
                                                             (long)uc->uc_mcontext.regs[1], (long)uc->uc_mcontext.regs[2], 0);
        return;
    }
    uc->uc_mcontext.regs[0] = (unsigned long long)-ENOSYS;
    /* Said once per call number, with what a signal handler may use. */
    static volatile unsigned char said[512];
    int number = info->si_syscall;
    if (number >= 0 && number < 512 && !said[number]) {
        said[number] = 1;
        char line[64] = "sonora: system call 000 is blocked, answered ENOSYS\n";
        line[20] = (char)('0' + number / 100 % 10), line[21] = (char)('0' + number / 10 % 10), line[22] = (char)('0' + number % 10);
        ssize_t ignored = write(2, line, strlen(line));
        (void)ignored;
    }
}

__attribute__((constructor)) static void start(void) {
    struct sigaction action;
    memset(&action, 0, sizeof action);
    action.sa_sigaction = blocked;
    action.sa_flags = SA_SIGINFO | SA_NODEFER;
    sigemptyset(&action.sa_mask);
    sigaction(SIGSYS, &action, NULL);
}

EXPORT int accept(int fd, struct sockaddr *address, socklen_t *length) {
    return accept4(fd, address, length, 0);
}

static int dial(void) {
    const char *name = getenv("SONORA_SOLOIST_BRIDGE");
    if (!name) return -1;
    size_t length = strlen(name);
    struct sockaddr_un address = {.sun_family = AF_UNIX};
    if (length + 1 > sizeof address.sun_path) return -1;
    memcpy(address.sun_path + 1, name, length);
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    if (connect(fd, (struct sockaddr *)&address, (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + length))) {
        close(fd);
        return -1;
    }
    return fd;
}

/* Sends `question` and reads the answer up to its empty line into a malloc'd text, or NULL. */
static char *ask(const char *question) {
    int fd = dial();
    if (fd < 0) return NULL;
    size_t size = strlen(question);
    for (size_t sent = 0; sent < size;) {
        ssize_t n = send(fd, question + sent, size - sent, MSG_NOSIGNAL);
        if (n <= 0) { close(fd); return NULL; }
        sent += (size_t)n;
    }
    size_t capacity = 1024, used = 0;
    char *text = malloc(capacity);
    for (;;) {
        if (used + 1 >= capacity) text = realloc(text, capacity *= 2);
        ssize_t n = recv(fd, text + used, capacity - used - 1, 0);
        if (n <= 0) break;
        used += (size_t)n;
        text[used] = 0;
        if ((used == 1 && text[0] == '\n') || (used >= 2 && strstr(text, "\n\n"))) break;
    }
    close(fd);
    text[used] = 0;
    if (!used) { free(text); return NULL; }
    return text;
}

typedef int (*getaddrinfo_t)(const char *, const char *, const struct addrinfo *, struct addrinfo **);

static int numeric(const char *node) {
    unsigned char buffer[sizeof(struct in6_addr)];
    return inet_pton(AF_INET, node, buffer) == 1 || inet_pton(AF_INET6, node, buffer) == 1;
}

EXPORT int getaddrinfo(const char *node, const char *service, const struct addrinfo *hints, struct addrinfo **res) {
    static getaddrinfo_t real;
    if (!real) real = (getaddrinfo_t)dlsym(RTLD_NEXT, "getaddrinfo");
    if (!node || numeric(node) || (hints && (hints->ai_flags & AI_NUMERICHOST)) || !strcmp(node, "localhost"))
        return real(node, service, hints, res);
    char question[300];
    if (snprintf(question, sizeof question, "R %s\n", node) >= (int)sizeof question) return EAI_NONAME;
    char *answer = ask(question);
    if (!answer) return real(node, service, hints, res);
    struct addrinfo numeric_hints = {0};
    if (hints) numeric_hints = *hints;
    numeric_hints.ai_flags = (numeric_hints.ai_flags | AI_NUMERICHOST) & ~(AI_CANONNAME | AI_ADDRCONFIG);
    struct addrinfo *first = NULL, **tail = &first;
    int status = EAI_NONAME;
    char *rest = NULL; /* strtok keeps one place for every thread, and Soloist asks on several */
    for (char *line = strtok_r(answer, "\n", &rest); line; line = strtok_r(NULL, "\n", &rest)) {
        struct addrinfo *found = NULL;
        int result = real(line, service, &numeric_hints, &found);
        if (result) { if (status == EAI_NONAME) status = result; continue; }
        *tail = found;
        while (*tail) tail = &(*tail)->ai_next;
    }
    free(answer);
    if (!first) return status == 0 ? EAI_NONAME : status;
    *res = first;
    return 0;
}

EXPORT struct hostent *gethostbyname(const char *name) {
    static struct hostent entry;
    static char *addresses[17];
    static struct in_addr storage[16];
    static char canonical[256];
    struct addrinfo hints = {.ai_family = AF_INET, .ai_socktype = SOCK_STREAM}, *found = NULL;
    if (getaddrinfo(name, NULL, &hints, &found)) { h_errno = HOST_NOT_FOUND; return NULL; }
    int count = 0;
    for (struct addrinfo *at = found; at && count < 16; at = at->ai_next)
        storage[count] = ((struct sockaddr_in *)at->ai_addr)->sin_addr, addresses[count] = (char *)&storage[count], count++;
    addresses[count] = NULL;
    freeaddrinfo(found);
    snprintf(canonical, sizeof canonical, "%s", name);
    entry = (struct hostent){.h_name = canonical, .h_aliases = addresses + count, .h_addrtype = AF_INET,
                             .h_length = sizeof(struct in_addr), .h_addr_list = addresses};
    return &entry;
}

/* One block per interface, freed one by one in freeifaddrs. */
struct entry {
    struct ifaddrs ifa;
    char name[IFNAMSIZ];
    struct sockaddr_storage address, netmask, broadcast;
};

static int is_ours(struct ifaddrs *list) {
    /* An address list of ours starts with a marker the real getifaddrs never writes. */
    return list && list->ifa_data == (void *)&is_ours;
}

static void mask(struct sockaddr_storage *into, int family, int prefix) {
    memset(into, 0, sizeof *into);
    into->ss_family = (sa_family_t)family;
    unsigned char *bytes = family == AF_INET ? (unsigned char *)&((struct sockaddr_in *)into)->sin_addr
                                             : (unsigned char *)&((struct sockaddr_in6 *)into)->sin6_addr;
    int size = family == AF_INET ? 4 : 16;
    for (int i = 0; i < size; i++, prefix -= 8) bytes[i] = prefix >= 8 ? 0xff : prefix > 0 ? (unsigned char)(0xff << (8 - prefix)) : 0;
}

EXPORT int getifaddrs(struct ifaddrs **list) {
    char *answer = ask("I\n");
    if (!answer) {
        int (*real)(struct ifaddrs **) = (int (*)(struct ifaddrs **))dlsym(RTLD_NEXT, "getifaddrs");
        return real ? real(list) : -1;
    }
    struct ifaddrs *first = NULL, **tail = &first;
    char *rest = NULL; /* strtok keeps one place for every thread, and Soloist asks on several */
    for (char *line = strtok_r(answer, "\n", &rest); line; line = strtok_r(NULL, "\n", &rest)) {
        char name[IFNAMSIZ + 1], text[INET6_ADDRSTRLEN + 1];
        unsigned flags;
        int prefix;
        if (sscanf(line, "%16s %u %46s %d", name, &flags, text, &prefix) != 4) continue;
        struct entry *e = calloc(1, sizeof *e);
        snprintf(e->name, sizeof e->name, "%s", name);
        e->ifa.ifa_name = e->name;
        e->ifa.ifa_flags = flags;
        int family = strchr(text, ':') ? AF_INET6 : AF_INET;
        e->address.ss_family = (sa_family_t)family;
        void *into = family == AF_INET ? (void *)&((struct sockaddr_in *)&e->address)->sin_addr
                                       : (void *)&((struct sockaddr_in6 *)&e->address)->sin6_addr;
        if (inet_pton(family, text, into) != 1) { free(e); continue; }
        if (family == AF_INET6) ((struct sockaddr_in6 *)&e->address)->sin6_scope_id = if_nametoindex(name);
        mask(&e->netmask, family, prefix);
        e->ifa.ifa_addr = (struct sockaddr *)&e->address;
        e->ifa.ifa_netmask = (struct sockaddr *)&e->netmask;
        if (family == AF_INET && (flags & IFF_BROADCAST)) {
            struct sockaddr_in *b = (struct sockaddr_in *)&e->broadcast, *a = (struct sockaddr_in *)&e->address,
                               *m = (struct sockaddr_in *)&e->netmask;
            b->sin_family = AF_INET;
            b->sin_addr.s_addr = a->sin_addr.s_addr | ~m->sin_addr.s_addr;
            e->ifa.ifa_broadaddr = (struct sockaddr *)&e->broadcast;
        }
        *tail = &e->ifa;
        tail = &e->ifa.ifa_next;
    }
    free(answer);
    if (first) first->ifa_data = (void *)&is_ours;
    *list = first;
    return 0;
}

EXPORT void freeifaddrs(struct ifaddrs *list) {
    if (!is_ours(list)) {
        void (*real)(struct ifaddrs *) = (void (*)(struct ifaddrs *))dlsym(RTLD_NEXT, "freeifaddrs");
        if (real && list) real(list);
        return;
    }
    while (list) {
        struct ifaddrs *next = list->ifa_next;
        free((struct entry *)list); /* ifa is the first member */
        list = next;
    }
}

static void told(const char *what, const char *group, const char *where, int failed, int why) {
    if (failed) dprintf(2, "sonora: multicast group %s could not be joined on %s: error %d\n", group, where, why);
    else dprintf(2, "sonora: multicast group %s %s on %s\n", group, what, where);
}

EXPORT int setsockopt(int fd, int level, int name, const void *value, socklen_t size) {
    static int (*real)(int, int, int, const void *, socklen_t);
    if (!real) real = (int (*)(int, int, int, const void *, socklen_t))dlsym(RTLD_NEXT, "setsockopt");
    int result = real(fd, level, name, value, size);
    int why = errno;
    struct ip_mreq four;
    struct ipv6_mreq six;
    int v4 = level == IPPROTO_IP && name == IP_ADD_MEMBERSHIP && value && size >= sizeof four;
    int v6 = level == IPPROTO_IPV6 && name == IPV6_JOIN_GROUP && value && size >= sizeof six;
    if (v4) memcpy(&four, value, sizeof four);
    if (v6) memcpy(&six, value, sizeof six);
    if (!(v4 && four.imr_interface.s_addr == htonl(INADDR_ANY)) && !(v6 && six.ipv6mr_interface == 0)) {
        errno = why;
        return result;
    }
    char group[INET6_ADDRSTRLEN] = "";
    inet_ntop(v4 ? AF_INET : AF_INET6, v4 ? (void *)&four.imr_multiaddr : (void *)&six.ipv6mr_multiaddr, group, sizeof group);
    told("joined", group, "the interface Linux picked", result, why);
    struct ifaddrs *list = NULL;
    if (getifaddrs(&list)) list = NULL;
    for (struct ifaddrs *i = list; i; i = i->ifa_next) {
        if (!i->ifa_addr || i->ifa_addr->sa_family != (v4 ? AF_INET : AF_INET6)) continue;
        if (!(i->ifa_flags & IFF_UP) || !(i->ifa_flags & IFF_MULTICAST) || (i->ifa_flags & IFF_LOOPBACK)) continue;
        int joined;
        if (v4) {
            four.imr_interface = ((struct sockaddr_in *)i->ifa_addr)->sin_addr;
            joined = real(fd, level, name, &four, sizeof four);
        } else {
            if (!(six.ipv6mr_interface = if_nametoindex(i->ifa_name))) continue;
            joined = real(fd, level, name, &six, sizeof six);
        }
        int reason = errno;
        /* EADDRINUSE: Linux had picked this very interface. */
        int already = joined && reason == EADDRINUSE;
        told(already ? "was already joined" : "joined", group, i->ifa_name, joined && !already, reason);
        if (!joined || already) result = 0;
    }
    if (list) freeifaddrs(list);
    errno = why;
    return result;
}
