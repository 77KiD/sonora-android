"""Builds what Soloist needs to run inside the Android app, into app/src/main/jniLibs/arm64-v8a.

Soloist is Spotify's player for Linux. It is built against glibc and plays through PulseAudio, and Android has
neither. This puts beside the app's own native library:

- glibc's loader and the libraries Soloist links against, from Ubuntu 24.04's arm64 packages, pinned below by
  checksum. The app starts Soloist through that loader, which is how a program in the app's files may run at all.
- native/soloist/pulse.c built as Soloist's libpulse, which hands the sound to the app instead of a sound server.
- native/soloist/preload.c, which asks the app for name lookups and network interfaces.

Soloist itself is not part of the app: the app downloads it from Spotify when the listener asks it to.

Android only installs files named lib*.so from jniLibs, so each library gets such a name here and the app links the
names glibc looks for to them when it starts Soloist (Soloist.java).

Usage: python3 scripts/soloist-runtime.py [--ndk <path>] [--out <dir>]
The packages are kept in native/target/soloist-runtime. Ubuntu packs them with zstd: Python 3.14 reads that itself,
older ones need `pip install zstandard` or the zstd program.
"""

import argparse
import glob
import hashlib
import io
import os
import shutil
import subprocess
import sys
import tarfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MIRROR = "https://ports.ubuntu.com/ubuntu-ports/"

# Ubuntu 24.04's own release of each package, which stays on the mirror. (name, path, sha256)
PACKAGES = [
    ("libc6", "pool/main/g/glibc/libc6_2.39-0ubuntu8_arm64.deb",
     "04d7cb73e608b41713b63ef915577f7f5d75e95b1b33174e82e05687fdb6cfaf"),
    ("libc6-dev", "pool/main/g/glibc/libc6-dev_2.39-0ubuntu8_arm64.deb",
     "cf8d2af040044ea5f9205a7a7a3eceabe9bc182fd780a1dac8e849f8eccee1f1"),
    ("linux-libc-dev", "pool/main/l/linux/linux-libc-dev_6.8.0-31.31_arm64.deb",
     "7fd438efa44a794b438e7dde7ac280166fb8d4b1cf7846393ce019714d8bb3e3"),
    ("libgcc-s1", "pool/main/g/gcc-14/libgcc-s1_14-20240412-0ubuntu1_arm64.deb",
     "bb1c262f2ac9aeb357d3344a06f22f1057306694f6200896775a03ecced08b13"),
    ("libatomic1", "pool/main/g/gcc-14/libatomic1_14-20240412-0ubuntu1_arm64.deb",
     "017fa4bd88e8ff1cbaf75a26765b8c1255a5cd91d6ce838273bcb64190f15e37"),
    ("libpulse-dev", "pool/universe/p/pulseaudio/libpulse-dev_16.1+dfsg1-2ubuntu10_arm64.deb",
     "1113ada1190151042d556e041fb3b40dd362403c17ddb8a214b92ccfc46d4c5c"),
]

# The name glibc looks for, and the name the app ships it under. Soloist.java keeps the same list.
LIBRARIES = {
    "ld-linux-aarch64.so.1": "libsoloist_ld.so",
    "libc.so.6": "libsoloist_c.so",
    "libm.so.6": "libsoloist_m.so",
    "libpthread.so.0": "libsoloist_pthread.so",
    "libdl.so.2": "libsoloist_dl.so",
    "librt.so.1": "libsoloist_rt.so",
    "libatomic.so.1": "libsoloist_atomic.so",
    "libgcc_s.so.1": "libsoloist_gcc_s.so",
}


def unzstd(data: bytes) -> bytes:
    try:
        from compression import zstd  # Python 3.14
        return zstd.decompress(data)
    except ImportError:
        pass
    try:
        import zstandard
        return zstandard.ZstdDecompressor().stream_reader(io.BytesIO(data)).read()
    except ImportError:
        pass
    if shutil.which("zstd"):
        return subprocess.run(["zstd", "-dc"], input=data, stdout=subprocess.PIPE, check=True).stdout
    sys.exit("Ubuntu's packages are zstd-compressed: run `pip install zstandard` or install zstd.")


def members(deb: bytes):
    """The files of an ar archive, as (name, bytes)."""
    assert deb[:8] == b"!<arch>\n", "not a .deb"
    at = 8
    while at + 60 <= len(deb):
        header = deb[at:at + 60]
        name = header[:16].decode().strip().rstrip("/")
        size = int(header[48:58].decode().strip())
        yield name, deb[at + 60:at + 60 + size]
        at += 60 + size + (size & 1)


def fetch(cache: Path, path: str, sha256: str) -> bytes:
    file = cache / Path(path).name
    if file.exists() and hashlib.sha256(file.read_bytes()).hexdigest() == sha256:
        return file.read_bytes()
    print(f"Downloading {Path(path).name}")
    with urllib.request.urlopen(MIRROR + path, timeout=120) as response:
        data = response.read()
    digest = hashlib.sha256(data).hexdigest()
    if digest != sha256:
        sys.exit(f"{Path(path).name}: checksum {digest}, expected {sha256}")
    file.write_bytes(data)
    return data


def unpack(cache: Path, sysroot: Path):
    for name, path, sha256 in PACKAGES:
        deb = fetch(cache, path, sha256)
        data = next(blob for member, blob in members(deb) if member.startswith("data.tar"))
        if Path(next(m for m, _ in members(deb) if m.startswith("data.tar"))).suffix == ".zst":
            data = unzstd(data)
        with tarfile.open(fileobj=io.BytesIO(data)) as archive:
            for entry in archive.getmembers():
                target = (sysroot / entry.name).resolve()
                if not str(target).startswith(str(sysroot.resolve())):
                    continue
                if entry.isdir():
                    target.mkdir(parents=True, exist_ok=True)
                elif entry.isfile():
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_bytes(archive.extractfile(entry).read())
                elif entry.issym():
                    target.parent.mkdir(parents=True, exist_ok=True)
                    if target.is_symlink() or target.exists():
                        target.unlink()
                    # Links are resolved here rather than made, so this works on Windows too.
                    source = (target.parent / entry.linkname) if not entry.linkname.startswith("/") \
                        else sysroot / entry.linkname.lstrip("/")
                    pending.append((target, source))
    # A link may point at another link, so they are settled over several passes.
    for _ in range(8):
        waiting = [(target, source) for target, source in pending if not target.exists()]
        for target, source in waiting:
            if source.is_file():
                target.write_bytes(source.read_bytes())
        if not waiting:
            break


pending = []


# Android's seccomp filter answers a system call it does not allow for apps with SIGSYS. preload.c turns that into
# ENOSYS, but only once its constructor has run and only while the signal is not held. glibc makes four such calls
# either before that (set_robust_list and rseq while ld.so sets up the first thread) or with every signal held (the
# same two in every new thread, clone3 in pthread_create), so the process is stopped instead. Each of those calls in
# ld.so and libc is turned into the ENOSYS answer here, and so is fchmodat2, which Android blocks as well. glibc copes
# with all of them being missing: no robust futex list, no rseq, clone in place of clone3, and faccessat and fchmodat
# in place of faccessat2 and fchmodat2.
SVC = 0xD4000001                                      # svc #0
ENOSYS = (0x928004A0).to_bytes(4, "little")           # mov x0, #-38
BLOCKED = {99: "set_robust_list", 293: "rseq", 435: "clone3", 439: "faccessat2", 452: "fchmodat2"}
NEEDED = {"ld-linux-aarch64.so.1": {99, 293}, "libc.so.6": {99, 293, 435, 439}}


def word(data: bytes, at: int) -> int:
    return int.from_bytes(data[at:at + 4], "little")


def writes_x8(insn: int) -> bool:
    if insn & 0x0A000000 == 0x08000000:               # loads and stores: only a load can write x8
        return insn & 0x00400000 != 0 and insn & 0x1F == 8
    return insn & 0x1F == 8


def branches(insn: int) -> bool:
    return (insn & 0x7C000000 == 0x14000000           # b, bl
            or insn & 0x7E000000 == 0x34000000        # cbz, cbnz
            or insn & 0x7E000000 == 0x36000000        # tbz, tbnz
            or insn & 0xFF000010 == 0x54000000        # b.cond
            or insn & 0xFE000000 == 0xD6000000)       # br, blr, ret


def without_blocked_calls(name: str, data: bytes) -> bytes:
    out = bytearray(data)
    found = set()
    for at in range(0, len(data) - 4, 4):
        insn = word(data, at)
        if insn & 0x7FE0001F != 0x52800008:           # movz w8/x8, #imm
            continue
        number = (insn >> 5) & 0xFFFF
        if number not in BLOCKED or insn & 0x00600000:
            continue
        for step in range(1, 17):
            nxt = word(data, at + 4 * step)
            if nxt == SVC:
                out[at + 4 * step:at + 4 * step + 4] = ENOSYS
                found.add(number)
                break
            if branches(nxt) or writes_x8(nxt):
                sys.exit(f"{name}: the {BLOCKED[number]} call at {at:#x} is not shaped as expected")
        else:
            sys.exit(f"{name}: no system call follows the {BLOCKED[number]} number at {at:#x}")
    missing = NEEDED.get(name, set()) - found
    if missing:
        sys.exit(f"{name}: {', '.join(BLOCKED[n] for n in sorted(missing))} not found")
    return bytes(out)


def clang(ndk: Path) -> Path:
    found = glob.glob(str(ndk / "toolchains" / "llvm" / "prebuilt" / "*" / "bin" / "clang*"))
    for name in ("clang", "clang.exe"):
        for candidate in found:
            if Path(candidate).name == name:
                return Path(candidate)
    sys.exit(f"No clang in the NDK at {ndk}")


def build(compiler: Path, sysroot: Path, source: Path, output: Path, soname: str):
    lib = sysroot / "usr" / "lib" / "aarch64-linux-gnu"
    command = [
        str(compiler), "--target=aarch64-linux-gnu", f"--sysroot={sysroot}", "-fuse-ld=lld",
        "-O2", "-fPIC", "-shared", "-nostdlib", "-fvisibility=hidden", "-mno-outline-atomics",
        "-Wall", "-Wextra", "-Werror",
        f"-I{sysroot / 'usr' / 'include'}", f"-I{sysroot / 'usr' / 'include' / 'aarch64-linux-gnu'}",
        f"-Wl,-soname,{soname}", "-Wl,--hash-style=both", "-Wl,-z,now",
        str(source), "-o", str(output),
        str(lib / "libc.so.6"), str(lib / "libpthread.so.0"), str(lib / "libdl.so.2"),
    ]
    subprocess.run(command, check=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--out", default=str(ROOT / "app" / "src" / "main" / "jniLibs" / "arm64-v8a"))
    args = parser.parse_args()
    if not args.ndk:
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        ndks = sorted(glob.glob(os.path.join(sdk, "ndk", "*"))) if sdk else []
        if not ndks:
            sys.exit("Set ANDROID_NDK_HOME, or ANDROID_HOME with an NDK installed.")
        args.ndk = ndks[-1]
    cache = ROOT / "native" / "target" / "soloist-runtime"
    sysroot = cache / "sysroot"
    cache.mkdir(parents=True, exist_ok=True)
    if sysroot.exists():
        shutil.rmtree(sysroot)
    sysroot.mkdir()
    unpack(cache, sysroot)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    lib = sysroot / "usr" / "lib" / "aarch64-linux-gnu"
    for name, shipped in LIBRARIES.items():
        source = lib / name
        if not source.exists():
            sys.exit(f"{name} is missing from the packages")
        data = source.read_bytes()
        if name in NEEDED:
            data = without_blocked_calls(name, data)
        (out / shipped).write_bytes(data)
    compiler = clang(Path(args.ndk))
    build(compiler, sysroot, ROOT / "native" / "soloist" / "pulse.c", out / "libsoloist_pulse.so", "libpulse.so.0")
    build(compiler, sysroot, ROOT / "native" / "soloist" / "preload.c", out / "libsoloist_preload.so",
          "libsoloist_preload.so")
    print(f"Soloist runtime: {len(LIBRARIES) + 2} libraries in {out}")


if __name__ == "__main__":
    main()
