/*
 * A stand-in for PulseAudio's client library, for Soloist running on Android.
 *
 * Soloist plays through libpulse, which it loads by name when playback starts. Android has no PulseAudio server, so this
 * library answers in its place with the part of the API Soloist calls: a threaded main loop, a context, one playback
 * stream per song, its volume and its timing. The sound itself goes over a local socket to the Sonora app, which plays
 * it with Android's AudioTrack and reports back how much of it has been heard.
 *
 * The socket is the abstract Unix socket named by SONORA_SOLOIST_BRIDGE. A stream opens its own connection and starts
 * it with one line, "A <format> <rate> <channels>\n" (format: s16le or f32le). Messages follow, each a type byte, a
 * little-endian u32 length and that many bytes:
 *   to the app:   'D' samples, 'C' cork (1 byte, 1 to pause and 0 to play), 'F' flush, 'V' volume (u32, 0 to 65536)
 *   from the app: 'P' bytes played so far (u64), counting flushed bytes as played, 'U' an underrun (no payload)
 *
 * Built against the real PulseAudio 16 headers, so every function has the exact signature Soloist expects.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <pthread.h>
#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

#include <pulse/pulseaudio.h>

#define EXPORT __attribute__((visibility("default")))

static void note(const char *format, ...) {
    if (!getenv("SONORA_SOLOIST_TRACE")) return;
    va_list args;
    va_start(args, format);
    fputs("sonora-pulse: ", stderr);
    vfprintf(stderr, format, args);
    fputc('\n', stderr);
    va_end(args);
}

/* ---- Main loop ---------------------------------------------------------------------------------------------------- */

/* Work the loop thread runs with the lock held: a callback owed to Soloist, or one of its own timers. */
typedef struct job {
    void (*run)(struct job *);
    void (*release)(void *); /* drops the reference the job holds on `a`, once it has run */
    struct job *next;
    void *a, *b, *c;
    int n;
    uint32_t i;
} job;

struct pa_time_event {
    pa_threaded_mainloop *loop;
    struct timeval when;
    int armed;
    pa_time_event_cb_t cb;
    pa_time_event_destroy_cb_t destroy;
    void *userdata;
    pa_time_event *next;
};

struct pa_defer_event {
    pa_threaded_mainloop *loop;
    int enabled;
    pa_defer_event_cb_t cb;
    pa_defer_event_destroy_cb_t destroy;
    void *userdata;
    pa_defer_event *next;
};

struct pa_threaded_mainloop {
    pa_mainloop_api api; /* first, so the api Soloist holds leads back here */
    pthread_mutex_t lock;
    pthread_cond_t wake;   /* the loop thread waits on this for work */
    pthread_cond_t signal; /* pa_threaded_mainloop_wait waits on this */
    pthread_t thread;
    int running, stopping, in_loop_thread_set;
    job *head, *tail;
    pa_time_event *timers;
    pa_defer_event *defers;
};

static pa_threaded_mainloop *loop_of(pa_mainloop_api *api) { return (pa_threaded_mainloop *)api; }

/* Queues `j` for the loop thread. The caller holds the lock or the loop is not running yet. */
static void post(pa_threaded_mainloop *m, job *j) {
    j->next = NULL;
    if (m->tail) m->tail->next = j; else m->head = j;
    m->tail = j;
    pthread_cond_signal(&m->wake);
}

static job *make(void (*run)(job *)) {
    job *j = calloc(1, sizeof *j);
    j->run = run;
    return j;
}

static int64_t micros(const struct timeval *tv) { return (int64_t)tv->tv_sec * 1000000 + tv->tv_usec; }

static void *loop_main(void *data) {
    pa_threaded_mainloop *m = data;
    pthread_mutex_lock(&m->lock);
    while (!m->stopping) {
        if (m->head) {
            job *j = m->head;
            m->head = j->next;
            if (!m->head) m->tail = NULL;
            j->run(j);
            if (j->release) j->release(j->a);
            free(j);
            continue;
        }
        int ran = 0;
        for (pa_defer_event *d = m->defers; d; d = d->next)
            if (d->enabled && d->cb) { d->cb(&m->api, d, d->userdata); ran = 1; }
        struct timeval now;
        gettimeofday(&now, NULL);
        int64_t next = INT64_MAX;
        for (pa_time_event *t = m->timers; t; t = t->next) {
            if (!t->armed) continue;
            if (micros(&t->when) <= micros(&now)) {
                t->armed = 0;
                if (t->cb) t->cb(&m->api, t, &t->when, t->userdata);
                ran = 1;
                break; /* the list may have changed */
            }
            if (micros(&t->when) < next) next = micros(&t->when);
        }
        if (ran || m->head) continue;
        if (next == INT64_MAX) {
            pthread_cond_wait(&m->wake, &m->lock);
        } else {
            struct timespec until = {.tv_sec = next / 1000000, .tv_nsec = (next % 1000000) * 1000};
            pthread_cond_timedwait(&m->wake, &m->lock, &until);
        }
    }
    pthread_mutex_unlock(&m->lock);
    return NULL;
}

static pa_time_event *time_new(pa_mainloop_api *a, const struct timeval *tv, pa_time_event_cb_t cb, void *userdata) {
    pa_threaded_mainloop *m = loop_of(a);
    pa_time_event *t = calloc(1, sizeof *t);
    t->loop = m, t->cb = cb, t->userdata = userdata;
    if (tv) t->when = *tv, t->armed = 1;
    t->next = m->timers, m->timers = t;
    pthread_cond_signal(&m->wake);
    return t;
}
static void time_restart(pa_time_event *t, const struct timeval *tv) {
    if (tv) t->when = *tv, t->armed = 1; else t->armed = 0;
    pthread_cond_signal(&t->loop->wake);
}
static void time_free(pa_time_event *t) {
    pa_time_event **at = &t->loop->timers;
    while (*at && *at != t) at = &(*at)->next;
    if (*at) *at = t->next;
    if (t->destroy) t->destroy(&t->loop->api, t, t->userdata);
    free(t);
}
static void time_set_destroy(pa_time_event *t, pa_time_event_destroy_cb_t cb) { t->destroy = cb; }

static pa_defer_event *defer_new(pa_mainloop_api *a, pa_defer_event_cb_t cb, void *userdata) {
    pa_threaded_mainloop *m = loop_of(a);
    pa_defer_event *d = calloc(1, sizeof *d);
    d->loop = m, d->cb = cb, d->userdata = userdata, d->enabled = 1;
    d->next = m->defers, m->defers = d;
    pthread_cond_signal(&m->wake);
    return d;
}
static void defer_enable(pa_defer_event *d, int on) {
    d->enabled = on;
    pthread_cond_signal(&d->loop->wake);
}
static void defer_free(pa_defer_event *d) {
    pa_defer_event **at = &d->loop->defers;
    while (*at && *at != d) at = &(*at)->next;
    if (*at) *at = d->next;
    if (d->destroy) d->destroy(&d->loop->api, d, d->userdata);
    free(d);
}
static void defer_set_destroy(pa_defer_event *d, pa_defer_event_destroy_cb_t cb) { d->destroy = cb; }

/* No file descriptors are watched: nothing Soloist reaches through this library has one. */
static pa_io_event *io_new(pa_mainloop_api *a, int fd, pa_io_event_flags_t events, pa_io_event_cb_t cb, void *userdata) {
    (void)a, (void)fd, (void)events, (void)cb, (void)userdata;
    note("io_new is not supported");
    return NULL;
}
static void io_enable(pa_io_event *e, pa_io_event_flags_t events) { (void)e, (void)events; }
static void io_free(pa_io_event *e) { (void)e; }
static void io_set_destroy(pa_io_event *e, pa_io_event_destroy_cb_t cb) { (void)e, (void)cb; }
static void quit(pa_mainloop_api *a, int retval) { (void)a, (void)retval; }

EXPORT pa_threaded_mainloop *pa_threaded_mainloop_new(void) {
    pa_threaded_mainloop *m = calloc(1, sizeof *m);
    pthread_mutexattr_t attr;
    pthread_mutexattr_init(&attr);
    pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_RECURSIVE);
    pthread_mutex_init(&m->lock, &attr);
    pthread_mutexattr_destroy(&attr);
    pthread_cond_init(&m->wake, NULL);
    pthread_cond_init(&m->signal, NULL);
    m->api = (pa_mainloop_api){
        .userdata = m,
        .io_new = io_new, .io_enable = io_enable, .io_free = io_free, .io_set_destroy = io_set_destroy,
        .time_new = time_new, .time_restart = time_restart, .time_free = time_free, .time_set_destroy = time_set_destroy,
        .defer_new = defer_new, .defer_enable = defer_enable, .defer_free = defer_free,
        .defer_set_destroy = defer_set_destroy, .quit = quit,
    };
    return m;
}

EXPORT int pa_threaded_mainloop_start(pa_threaded_mainloop *m) {
    if (m->running) return -1;
    m->stopping = 0;
    if (pthread_create(&m->thread, NULL, loop_main, m) != 0) return -1;
    m->running = 1;
    return 0;
}

EXPORT void pa_threaded_mainloop_stop(pa_threaded_mainloop *m) {
    if (!m->running) return;
    pthread_mutex_lock(&m->lock);
    m->stopping = 1;
    pthread_cond_signal(&m->wake);
    pthread_mutex_unlock(&m->lock);
    if (!pthread_equal(pthread_self(), m->thread)) pthread_join(m->thread, NULL);
    m->running = 0;
}

EXPORT void pa_threaded_mainloop_free(pa_threaded_mainloop *m) {
    if (!m) return;
    pa_threaded_mainloop_stop(m);
    while (m->head) { job *j = m->head; m->head = j->next; if (j->release) j->release(j->a); free(j); }
    while (m->timers) time_free(m->timers);
    while (m->defers) defer_free(m->defers);
    pthread_mutex_destroy(&m->lock);
    pthread_cond_destroy(&m->wake);
    pthread_cond_destroy(&m->signal);
    free(m);
}

EXPORT pa_mainloop_api *pa_threaded_mainloop_get_api(pa_threaded_mainloop *m) { return &m->api; }
EXPORT void pa_threaded_mainloop_lock(pa_threaded_mainloop *m) { pthread_mutex_lock(&m->lock); }
EXPORT void pa_threaded_mainloop_unlock(pa_threaded_mainloop *m) { pthread_mutex_unlock(&m->lock); }
EXPORT void pa_threaded_mainloop_wait(pa_threaded_mainloop *m) { pthread_cond_wait(&m->signal, &m->lock); }
EXPORT void pa_threaded_mainloop_signal(pa_threaded_mainloop *m, int wait_for_accept) {
    (void)wait_for_accept;
    pthread_cond_broadcast(&m->signal);
}
EXPORT void pa_threaded_mainloop_accept(pa_threaded_mainloop *m) { (void)m; }
EXPORT int pa_threaded_mainloop_in_thread(pa_threaded_mainloop *m) {
    return m->running && pthread_equal(pthread_self(), m->thread);
}

/* ---- Small helpers Soloist calls ---------------------------------------------------------------------------------- */

struct pa_proplist { int unused; };
EXPORT pa_proplist *pa_proplist_new(void) { return calloc(1, sizeof(pa_proplist)); }
EXPORT void pa_proplist_free(pa_proplist *p) { free(p); }
EXPORT int pa_proplist_sets(pa_proplist *p, const char *key, const char *value) { (void)p, (void)key, (void)value; return 0; }

EXPORT struct timeval *pa_gettimeofday(struct timeval *tv) { gettimeofday(tv, NULL); return tv; }
EXPORT pa_usec_t pa_timeval_diff(const struct timeval *a, const struct timeval *b) {
    int64_t d = micros(a) - micros(b);
    return (pa_usec_t)(d < 0 ? -d : d);
}

EXPORT size_t pa_sample_size(const pa_sample_spec *spec) {
    switch (spec->format) {
    case PA_SAMPLE_U8: case PA_SAMPLE_ALAW: case PA_SAMPLE_ULAW: return 1;
    case PA_SAMPLE_S16LE: case PA_SAMPLE_S16BE: return 2;
    case PA_SAMPLE_S24LE: case PA_SAMPLE_S24BE: return 3;
    default: return 4;
    }
}
EXPORT size_t pa_frame_size(const pa_sample_spec *spec) { return pa_sample_size(spec) * spec->channels; }
EXPORT size_t pa_usec_to_bytes(pa_usec_t t, const pa_sample_spec *spec) {
    return (size_t)(t * spec->rate / PA_USEC_PER_SEC) * pa_frame_size(spec);
}
EXPORT pa_usec_t pa_bytes_to_usec(uint64_t length, const pa_sample_spec *spec) {
    size_t frame = pa_frame_size(spec);
    return frame && spec->rate ? (length / frame) * PA_USEC_PER_SEC / spec->rate : 0;
}

EXPORT pa_cvolume *pa_cvolume_set(pa_cvolume *a, unsigned channels, pa_volume_t v) {
    if (channels > PA_CHANNELS_MAX) channels = PA_CHANNELS_MAX;
    a->channels = (uint8_t)channels;
    for (unsigned i = 0; i < channels; i++) a->values[i] = v;
    return a;
}
EXPORT pa_volume_t pa_cvolume_avg(const pa_cvolume *a) {
    if (!a->channels) return PA_VOLUME_MUTED;
    uint64_t sum = 0;
    for (unsigned i = 0; i < a->channels; i++) sum += a->values[i];
    return (pa_volume_t)(sum / a->channels);
}

EXPORT const char *pa_strerror(int error) {
    switch (error) {
    case PA_OK: return "OK";
    case PA_ERR_CONNECTIONREFUSED: return "Connection refused (Sonora is not listening)";
    case PA_ERR_NOTSUPPORTED: return "Not supported";
    case PA_ERR_INVALID: return "Invalid argument";
    default: return "Error";
    }
}
EXPORT const char *pa_get_library_version(void) { return "16.1.0-sonora"; }

/* ---- Operations --------------------------------------------------------------------------------------------------- */

struct pa_operation { int refs; };
static pa_operation *done(void) {
    pa_operation *o = calloc(1, sizeof *o);
    o->refs = 1;
    return o;
}
EXPORT pa_operation_state_t pa_operation_get_state(const pa_operation *o) { (void)o; return PA_OPERATION_DONE; }
EXPORT pa_operation *pa_operation_ref(pa_operation *o) { o->refs++; return o; }
EXPORT void pa_operation_unref(pa_operation *o) { if (o && --o->refs == 0) free(o); }
EXPORT void pa_operation_cancel(pa_operation *o) { (void)o; }

static void release_context(void *c);
static void release_stream(void *s);

/* ---- Context ------------------------------------------------------------------------------------------------------ */

struct pa_context {
    int refs;
    pa_threaded_mainloop *loop;
    pa_context_state_t state;
    int error;
    pa_context_notify_cb_t state_cb;
    void *state_data;
    pa_context_subscribe_cb_t subscribe_cb;
    void *subscribe_data;
    pa_stream *streams; /* every stream of this context, for volume and sink input info */
};

struct pa_stream {
    int refs;
    pa_context *context;
    pa_stream *next_in_context;
    pa_sample_spec spec;
    pa_buffer_attr attr;
    pa_stream_state_t state;
    pa_stream_notify_cb_t state_cb, started_cb, underflow_cb;
    void *state_data, *started_data, *underflow_data;
    int fd;
    pthread_t reader;
    int reading;
    int corked, started;
    uint64_t written;           /* bytes handed over so far */
    volatile uint64_t played;   /* bytes the app reports heard, flushed bytes included */
    pa_cvolume volume;
    pa_timing_info timing;
    uint32_t index;
};

static void set_context_state(job *j) {
    pa_context *c = j->a;
    c->state = (pa_context_state_t)j->n;
    if (c->state_cb) c->state_cb(c, c->state_data);
    pa_threaded_mainloop_signal(c->loop, 0);
}

/* A job holds the context or stream it is for, so Soloist may let go of it while the job waits. */
static job *for_context(void (*run)(job *), pa_context *c) {
    job *j = make(run);
    c->refs++;
    j->a = c, j->release = release_context;
    return j;
}

static void post_context_state(pa_context *c, pa_context_state_t state) {
    job *j = for_context(set_context_state, c);
    j->n = state;
    post(c->loop, j);
}

EXPORT pa_context *pa_context_new(pa_mainloop_api *api, const char *name) {
    (void)name;
    pa_context *c = calloc(1, sizeof *c);
    c->refs = 1, c->loop = loop_of(api), c->state = PA_CONTEXT_UNCONNECTED;
    return c;
}
EXPORT pa_context *pa_context_new_with_proplist(pa_mainloop_api *api, const char *name, const pa_proplist *p) {
    (void)p;
    return pa_context_new(api, name);
}
EXPORT pa_context *pa_context_ref(pa_context *c) { c->refs++; return c; }
EXPORT void pa_context_unref(pa_context *c) { if (c && --c->refs == 0) free(c); }
static void release_context(void *c) { pa_context_unref(c); }
EXPORT pa_context_state_t pa_context_get_state(const pa_context *c) { return c->state; }
EXPORT int pa_context_errno(const pa_context *c) { return c->error; }
EXPORT void pa_context_set_state_callback(pa_context *c, pa_context_notify_cb_t cb, void *userdata) {
    c->state_cb = cb, c->state_data = userdata;
}
EXPORT void pa_context_set_subscribe_callback(pa_context *c, pa_context_subscribe_cb_t cb, void *userdata) {
    c->subscribe_cb = cb, c->subscribe_data = userdata;
}

/* Connecting only checks that the app named a socket: each stream dials it when it connects. */
EXPORT int pa_context_connect(pa_context *c, const char *server, pa_context_flags_t flags, const pa_spawn_api *api) {
    (void)server, (void)flags, (void)api;
    if (!getenv("SONORA_SOLOIST_BRIDGE")) {
        c->error = PA_ERR_CONNECTIONREFUSED;
        post_context_state(c, PA_CONTEXT_FAILED);
        return 0;
    }
    /* As in libpulse, connecting is under way, and said so, before the call returns. */
    c->state = PA_CONTEXT_CONNECTING;
    if (c->state_cb) c->state_cb(c, c->state_data);
    post_context_state(c, PA_CONTEXT_AUTHORIZING);
    post_context_state(c, PA_CONTEXT_SETTING_NAME);
    post_context_state(c, PA_CONTEXT_READY);
    return 0;
}
EXPORT void pa_context_disconnect(pa_context *c) {
    if (c->state == PA_CONTEXT_TERMINATED) return;
    post_context_state(c, PA_CONTEXT_TERMINATED);
}

static void call_context_success(job *j) {
    pa_context_success_cb_t cb = (pa_context_success_cb_t)j->b;
    cb(j->a, j->n, j->c);
}
static void post_context_success(pa_context *c, pa_context_success_cb_t cb, void *userdata, int success) {
    if (!cb) return;
    job *j = for_context(call_context_success, c);
    j->b = (void *)cb, j->c = userdata, j->n = success;
    post(c->loop, j);
}

EXPORT pa_operation *pa_context_subscribe(pa_context *c, pa_subscription_mask_t m, pa_context_success_cb_t cb, void *userdata) {
    (void)m;
    post_context_success(c, cb, userdata, 1);
    return done();
}

static pa_stream *stream_at(pa_context *c, uint32_t index) {
    for (pa_stream *s = c->streams; s; s = s->next_in_context)
        if (s->index == index) return s;
    return NULL;
}

static void call_sink_input_info(job *j) {
    pa_context *c = j->a;
    pa_sink_input_info_cb_t cb = (pa_sink_input_info_cb_t)j->b;
    pa_stream *s = stream_at(c, j->i);
    if (s) {
        pa_sink_input_info info;
        memset(&info, 0, sizeof info);
        info.index = s->index, info.name = "Soloist", info.owner_module = PA_INVALID_INDEX;
        info.client = PA_INVALID_INDEX, info.sink = 0, info.sample_spec = s->spec, info.volume = s->volume;
        info.driver = "sonora", info.corked = s->corked, info.has_volume = 1, info.volume_writable = 1;
        pa_channel_map_init_extend(&info.channel_map, s->spec.channels, PA_CHANNEL_MAP_DEFAULT);
        cb(c, &info, 0, j->c);
    }
    cb(c, NULL, 1, j->c);
}

EXPORT pa_operation *pa_context_get_sink_input_info(pa_context *c, uint32_t idx, pa_sink_input_info_cb_t cb, void *userdata) {
    if (cb) {
        job *j = for_context(call_sink_input_info, c);
        j->b = (void *)cb, j->c = userdata, j->i = idx;
        post(c->loop, j);
    }
    return done();
}

/* ---- Talking to the app ------------------------------------------------------------------------------------------- */

static int send_all(int fd, const void *data, size_t size) {
    const char *at = data;
    while (size) {
        ssize_t n = send(fd, at, size, MSG_NOSIGNAL);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        at += n, size -= (size_t)n;
    }
    return 0;
}

static int message(pa_stream *s, char type, const void *payload, uint32_t size) {
    if (s->fd < 0) return -1;
    unsigned char head[5] = {(unsigned char)type, size & 0xff, (size >> 8) & 0xff, (size >> 16) & 0xff, size >> 24};
    if (send_all(s->fd, head, sizeof head) || (size && send_all(s->fd, payload, size))) {
        note("the app stopped listening");
        return -1;
    }
    return 0;
}

static int read_all(int fd, void *data, size_t size) {
    char *at = data;
    while (size) {
        ssize_t n = recv(fd, at, size, 0);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        at += n, size -= (size_t)n;
    }
    return 0;
}

static void call_stream_notify(job *j) {
    pa_stream *s = j->a;
    pa_stream_notify_cb_t cb = (pa_stream_notify_cb_t)j->b;
    if (cb) cb(s, j->c);
    pa_threaded_mainloop_signal(s->context->loop, 0);
}
static job *for_stream(void (*run)(job *), pa_stream *s) {
    job *j = make(run);
    s->refs++;
    j->a = s, j->release = release_stream;
    return j;
}

static void post_stream_notify(pa_stream *s, pa_stream_notify_cb_t cb, void *userdata) {
    job *j = for_stream(call_stream_notify, s);
    j->b = (void *)cb, j->c = userdata;
    post(s->context->loop, j);
}

static void set_stream_state(job *j) {
    pa_stream *s = j->a;
    s->state = (pa_stream_state_t)j->n;
    if (s->state_cb) s->state_cb(s, s->state_data);
    pa_threaded_mainloop_signal(s->context->loop, 0);
}
static void post_stream_state(pa_stream *s, pa_stream_state_t state) {
    job *j = for_stream(set_stream_state, s);
    j->n = state;
    post(s->context->loop, j);
}

/* Reads what the app reports about the stream until the connection closes. */
static void *reader_main(void *data) {
    pa_stream *s = data;
    pa_threaded_mainloop *m = s->context->loop;
    for (;;) {
        unsigned char head[5];
        if (read_all(s->fd, head, sizeof head)) break;
        uint32_t size = head[1] | head[2] << 8 | head[3] << 16 | (uint32_t)head[4] << 24;
        unsigned char payload[64];
        if (size > sizeof payload || read_all(s->fd, payload, size)) break;
        pthread_mutex_lock(&m->lock);
        if (head[0] == 'P' && size == 8) {
            uint64_t played = 0;
            for (int i = 7; i >= 0; i--) played = played << 8 | payload[i];
            s->played = played;
        } else if (head[0] == 'U') {
            /* As PulseAudio: sound that ran dry starts again with the next that comes, and Soloist is told of both. */
            note("stream %u: ran dry, %llu written and %llu played", s->index, (unsigned long long)s->written,
                 (unsigned long long)s->played);
            s->started = 0;
            if (s->underflow_cb) post_stream_notify(s, s->underflow_cb, s->underflow_data);
        }
        pthread_mutex_unlock(&m->lock);
    }
    pthread_mutex_lock(&m->lock);
    if (s->reading && s->state == PA_STREAM_READY) {
        s->context->error = PA_ERR_CONNECTIONTERMINATED;
        post_stream_state(s, PA_STREAM_FAILED);
    }
    pthread_mutex_unlock(&m->lock);
    return NULL;
}

static int dial(void) {
    const char *name = getenv("SONORA_SOLOIST_BRIDGE");
    if (!name) return -1;
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    struct sockaddr_un address = {.sun_family = AF_UNIX};
    size_t length = strlen(name);
    if (length + 1 > sizeof address.sun_path) { close(fd); return -1; }
    memcpy(address.sun_path + 1, name, length); /* abstract: a leading zero byte */
    if (connect(fd, (struct sockaddr *)&address, (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + length))) {
        close(fd);
        return -1;
    }
    int buffer = 1 << 20;
    setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &buffer, sizeof buffer);
    return fd;
}

/* ---- Stream ------------------------------------------------------------------------------------------------------- */

static uint32_t next_index = 1;

EXPORT pa_stream *pa_stream_new_with_proplist(pa_context *c, const char *name, const pa_sample_spec *ss,
                                              const pa_channel_map *map, pa_proplist *p) {
    (void)name, (void)map, (void)p;
    pa_stream *s = calloc(1, sizeof *s);
    s->refs = 1, s->context = c, s->spec = *ss, s->state = PA_STREAM_UNCONNECTED, s->fd = -1, s->index = next_index++;
    pa_cvolume_set(&s->volume, ss->channels, PA_VOLUME_NORM);
    pa_context_ref(c);
    s->next_in_context = c->streams, c->streams = s;
    return s;
}
EXPORT pa_stream *pa_stream_new(pa_context *c, const char *name, const pa_sample_spec *ss, const pa_channel_map *map) {
    return pa_stream_new_with_proplist(c, name, ss, map, NULL);
}

static void close_stream(pa_stream *s) {
    if (s->fd < 0) return;
    s->reading = 0;
    shutdown(s->fd, SHUT_RDWR);
    pa_threaded_mainloop *m = s->context->loop;
    /* The reader takes the lock on its way out, so it is let go of while it finishes. */
    int depth = 0;
    while (pthread_mutex_unlock(&m->lock) == 0) depth++;
    pthread_join(s->reader, NULL);
    while (depth--) pthread_mutex_lock(&m->lock);
    close(s->fd);
    s->fd = -1;
}

EXPORT pa_stream *pa_stream_ref(pa_stream *s) { s->refs++; return s; }
EXPORT void pa_stream_unref(pa_stream *s) {
    if (!s || --s->refs) return;
    close_stream(s);
    pa_stream **at = &s->context->streams;
    while (*at && *at != s) at = &(*at)->next_in_context;
    if (*at) *at = s->next_in_context;
    pa_context_unref(s->context);
    free(s);
}

static void release_stream(void *s) { pa_stream_unref(s); }

EXPORT pa_stream_state_t pa_stream_get_state(const pa_stream *s) { return s->state; }
EXPORT uint32_t pa_stream_get_index(const pa_stream *s) { return s->index; }
EXPORT pa_context *pa_stream_get_context(const pa_stream *s) { return s->context; }
EXPORT const pa_sample_spec *pa_stream_get_sample_spec(pa_stream *s) { return &s->spec; }
EXPORT const pa_buffer_attr *pa_stream_get_buffer_attr(pa_stream *s) { return &s->attr; }
EXPORT int pa_stream_is_corked(const pa_stream *s) { return s->corked; }
EXPORT void pa_stream_set_state_callback(pa_stream *s, pa_stream_notify_cb_t cb, void *userdata) {
    s->state_cb = cb, s->state_data = userdata;
}
EXPORT void pa_stream_set_started_callback(pa_stream *s, pa_stream_notify_cb_t cb, void *userdata) {
    s->started_cb = cb, s->started_data = userdata;
}
EXPORT void pa_stream_set_underflow_callback(pa_stream *s, pa_stream_notify_cb_t cb, void *userdata) {
    s->underflow_cb = cb, s->underflow_data = userdata;
}

static uint32_t volume_word(const pa_stream *s) {
    uint64_t v = pa_cvolume_avg(&s->volume);
    return v > PA_VOLUME_NORM ? 65536u : (uint32_t)(v * 65536u / PA_VOLUME_NORM);
}

EXPORT int pa_stream_connect_playback(pa_stream *s, const char *dev, const pa_buffer_attr *attr, pa_stream_flags_t flags,
                                      const pa_cvolume *volume, pa_stream *sync_stream) {
    (void)dev, (void)sync_stream;
    const char *format = s->spec.format == PA_SAMPLE_S16LE ? "s16le" : s->spec.format == PA_SAMPLE_FLOAT32LE ? "f32le" : NULL;
    if (!format) {
        note("sample format %d is not supported", s->spec.format);
        s->context->error = PA_ERR_NOTSUPPORTED;
        return -PA_ERR_NOTSUPPORTED;
    }
    s->fd = dial();
    if (s->fd < 0) {
        note("cannot reach the app: %s", strerror(errno));
        s->context->error = PA_ERR_CONNECTIONREFUSED;
        post_stream_state(s, PA_STREAM_FAILED);
        return -PA_ERR_CONNECTIONREFUSED;
    }
    char line[64];
    int n = snprintf(line, sizeof line, "A %s %u %u\n", format, s->spec.rate, s->spec.channels);
    if (send_all(s->fd, line, (size_t)n)) {
        close(s->fd), s->fd = -1;
        s->context->error = PA_ERR_CONNECTIONREFUSED;
        return -PA_ERR_CONNECTIONREFUSED;
    }
    size_t second = pa_usec_to_bytes(PA_USEC_PER_SEC, &s->spec);
    s->attr = attr ? *attr : (pa_buffer_attr){(uint32_t)-1, (uint32_t)-1, (uint32_t)-1, (uint32_t)-1, (uint32_t)-1};
    if (s->attr.tlength == (uint32_t)-1 || s->attr.tlength == 0) s->attr.tlength = (uint32_t)(second / 2);
    if (s->attr.maxlength == (uint32_t)-1) s->attr.maxlength = (uint32_t)(second * 2);
    if (s->attr.minreq == (uint32_t)-1) s->attr.minreq = (uint32_t)(second / 50);
    if (s->attr.prebuf == (uint32_t)-1) s->attr.prebuf = s->attr.tlength;
    if (volume) s->volume = *volume;
    s->corked = (flags & PA_STREAM_START_CORKED) != 0;
    s->reading = 1;
    pthread_create(&s->reader, NULL, reader_main, s);
    uint32_t word = volume_word(s);
    message(s, 'V', &word, 4);
    unsigned char corked = (unsigned char)s->corked;
    message(s, 'C', &corked, 1);
    note("stream %u: %s %u Hz %u channels, target %u bytes, least request %u, starts %s", s->index, format, s->spec.rate,
         s->spec.channels, s->attr.tlength, s->attr.minreq, s->corked ? "corked" : "playing");
    s->state = PA_STREAM_CREATING;
    if (s->state_cb) s->state_cb(s, s->state_data);
    post_stream_state(s, PA_STREAM_READY);
    return 0;
}

EXPORT int pa_stream_disconnect(pa_stream *s) {
    if (s->state == PA_STREAM_TERMINATED || s->state == PA_STREAM_UNCONNECTED) return 0;
    note("stream %u: disconnected, %llu written and %llu played", s->index, (unsigned long long)s->written,
         (unsigned long long)s->played);
    close_stream(s);
    post_stream_state(s, PA_STREAM_TERMINATED);
    return 0;
}

static uint64_t queued(const pa_stream *s) { return s->written > s->played ? s->written - s->played : 0; }

EXPORT size_t pa_stream_writable_size(const pa_stream *s) {
    if (s->state != PA_STREAM_READY) return (size_t)-1;
    uint64_t waiting = queued(s);
    if (waiting >= s->attr.tlength) return 0;
    size_t frame = pa_frame_size(&s->spec);
    size_t room = (size_t)(s->attr.tlength - waiting);
    return frame ? room - room % frame : room;
}

EXPORT int pa_stream_write(pa_stream *s, const void *data, size_t nbytes, pa_free_cb_t free_cb, int64_t offset,
                           pa_seek_mode_t seek) {
    (void)offset, (void)seek;
    if (s->state != PA_STREAM_READY) return -PA_ERR_BADSTATE;
    const char *at = data;
    size_t left = nbytes;
    while (left) {
        uint32_t piece = left > 65536 ? 65536 : (uint32_t)left;
        if (message(s, 'D', at, piece)) {
            if (free_cb) free_cb((void *)data);
            return -PA_ERR_CONNECTIONTERMINATED;
        }
        at += piece, left -= piece;
    }
    s->written += nbytes;
    if (free_cb) free_cb((void *)data);
    if (!s->started && !s->corked) {
        s->started = 1;
        note("stream %u: started with a write", s->index);
        if (s->started_cb) post_stream_notify(s, s->started_cb, s->started_data);
    }
    return 0;
}

static void call_stream_success(job *j) {
    pa_stream_success_cb_t cb = (pa_stream_success_cb_t)j->b;
    cb(j->a, j->n, j->c);
    pa_threaded_mainloop_signal(((pa_stream *)j->a)->context->loop, 0);
}
static pa_operation *succeeded(pa_stream *s, pa_stream_success_cb_t cb, void *userdata, int success) {
    if (cb) {
        job *j = for_stream(call_stream_success, s);
        j->b = (void *)cb, j->c = userdata, j->n = success;
        post(s->context->loop, j);
    }
    return done();
}

EXPORT pa_operation *pa_stream_cork(pa_stream *s, int b, pa_stream_success_cb_t cb, void *userdata) {
    s->corked = b != 0;
    unsigned char corked = (unsigned char)s->corked;
    int sent = message(s, 'C', &corked, 1) == 0;
    note("stream %u: %s, %llu written and %llu played", s->index, s->corked ? "corked" : "uncorked",
         (unsigned long long)s->written, (unsigned long long)s->played);
    /* Only sound that waits can start: after a flush it is the next write that starts the stream. */
    if (!s->corked && queued(s) > 0 && !s->started) {
        s->started = 1;
        note("stream %u: started with the uncork", s->index);
        if (s->started_cb) post_stream_notify(s, s->started_cb, s->started_data);
    }
    return succeeded(s, cb, userdata, sent);
}

/* What was waiting is dropped, so it counts as played and the app's next report starts from here. */
EXPORT pa_operation *pa_stream_flush(pa_stream *s, pa_stream_success_cb_t cb, void *userdata) {
    int sent = message(s, 'F', NULL, 0) == 0;
    note("stream %u: flushed, %llu written and %llu played", s->index, (unsigned long long)s->written,
         (unsigned long long)s->played);
    s->played = s->written;
    s->started = 0;
    return succeeded(s, cb, userdata, sent);
}

EXPORT pa_operation *pa_stream_update_timing_info(pa_stream *s, pa_stream_success_cb_t cb, void *userdata) {
    pa_timing_info *t = &s->timing;
    memset(t, 0, sizeof *t);
    gettimeofday(&t->timestamp, NULL);
    t->synchronized_clocks = 1;
    t->sink_usec = 0;
    t->transport_usec = 0;
    t->playing = !s->corked && queued(s) > 0;
    t->write_index_corrupt = 0;
    t->write_index = (int64_t)s->written;
    t->read_index_corrupt = 0;
    t->read_index = (int64_t)s->played;
    t->configured_sink_usec = 0;
    t->since_underrun = (int64_t)s->played;
    return succeeded(s, cb, userdata, 1);
}

EXPORT const pa_timing_info *pa_stream_get_timing_info(pa_stream *s) { return &s->timing; }

EXPORT int pa_stream_get_latency(pa_stream *s, pa_usec_t *r_usec, int *negative) {
    if (r_usec) *r_usec = pa_bytes_to_usec(queued(s), &s->spec);
    if (negative) *negative = 0;
    return 0;
}

EXPORT pa_operation *pa_context_set_sink_input_volume(pa_context *c, uint32_t idx, const pa_cvolume *volume,
                                                      pa_context_success_cb_t cb, void *userdata) {
    pa_stream *s = stream_at(c, idx);
    int ok = 0;
    if (s && volume) {
        s->volume = *volume;
        uint32_t word = volume_word(s);
        ok = message(s, 'V', &word, 4) == 0;
    }
    post_context_success(c, cb, userdata, ok);
    return done();
}

/* pa_channel_map_init_extend is used above for the sink input info; only the default stereo and mono maps are needed. */
EXPORT pa_channel_map *pa_channel_map_init_extend(pa_channel_map *m, unsigned channels, pa_channel_map_def_t def) {
    (void)def;
    memset(m, 0, sizeof *m);
    m->channels = (uint8_t)(channels > PA_CHANNELS_MAX ? PA_CHANNELS_MAX : channels);
    if (channels == 1) m->map[0] = PA_CHANNEL_POSITION_MONO;
    else if (channels >= 2) {
        m->map[0] = PA_CHANNEL_POSITION_FRONT_LEFT, m->map[1] = PA_CHANNEL_POSITION_FRONT_RIGHT;
        for (unsigned i = 2; i < m->channels; i++) m->map[i] = (pa_channel_position_t)(PA_CHANNEL_POSITION_AUX0 + i - 2);
    }
    return m;
}
