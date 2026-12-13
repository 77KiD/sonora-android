#!/usr/bin/env python3
"""Shows that a signed release APK holds the same files as the unsigned APK GitHub built.

    python scripts/verify-release.py Sonora-Personal-<version>-release.apk Sonora-Personal-<version>-unsigned.apk

The Release workflow builds the unsigned APK and attests where it came from; the maintainer signs it on the computer
that holds the key. Signing adds a block of signatures beside the files and changes none of them, so the two APKs
must list the same files, in the same order, each stored the same way and byte for byte the same.

Each of the three checks answers a question of its own:

    gh attestation verify <unsigned.apk> --repo 77KiD/sonora-android    was it built by this repository's workflow?
    python scripts/verify-release.py <release.apk> <unsigned.apk>       is the release that same build?
    apksigner verify --print-certs <release.apk>                        is it signed with Sonora's key?

Returns 0 when they hold the same files, 1 when they differ.
"""
import hashlib
import sys
import zipfile

# What a v1 (JAR) signature adds. Sonora is signed with v2 and v3 only, which add no files, but an APK someone
# signed otherwise is still compared on everything else.
SIGNATURE = ("META-INF/MANIFEST.MF",)
SIGNATURE_ENDS = (".SF", ".RSA", ".DSA", ".EC")


def signature(name: str) -> bool:
    return name in SIGNATURE or (name.startswith("META-INF/") and name.upper().endswith(SIGNATURE_ENDS))


def entries(path: str):
    """Every file of an APK but a v1 signature's: its name, how it is stored, and what it holds, as stored and unpacked."""
    out = []
    with zipfile.ZipFile(path) as apk, open(path, "rb") as raw:
        bad = apk.testzip()
        if bad:
            raise ValueError(f"{path}: {bad} is damaged")
        for info in apk.infolist():
            if signature(info.filename):
                continue
            # The stored bytes too: a file packed another way unpacks the same and is still not the same build.
            raw.seek(info.header_offset)
            header = raw.read(30)
            name_length = int.from_bytes(header[26:28], "little")
            extra_length = int.from_bytes(header[28:30], "little")
            raw.seek(info.header_offset + 30 + name_length + extra_length)
            stored = hashlib.sha256(raw.read(info.compress_size)).hexdigest()
            out.append((info.filename, info.compress_type, info.file_size, info.CRC, stored, hashlib.sha256(apk.read(info)).hexdigest()))
    return out


def main(args):
    if len(args) != 2:
        print(__doc__)
        return 2
    signed, unsigned = entries(args[0]), entries(args[1])
    theirs = {entry[0]: entry for entry in unsigned}
    ours = {entry[0]: entry for entry in signed}
    differences = []
    for name in ours:
        if name not in theirs:
            differences.append(f"only in {args[0]}: {name}")
        elif ours[name] != theirs[name]:
            differences.append(f"differs: {name}")
    for name in theirs:
        if name not in ours:
            differences.append(f"only in {args[1]}: {name}")
    if not differences and [entry[0] for entry in signed] != [entry[0] for entry in unsigned]:
        differences.append("the files are the same but listed in another order")
    if differences:
        print(f"NOT the same build: {len(differences)} differences")
        for line in differences[:40]:
            print("  " + line)
        return 1
    print(f"The same build: {len(signed)} files, each byte for byte the same.")
    for path in args:
        with open(path, "rb") as apk:
            print(f"  {hashlib.sha256(apk.read()).hexdigest()}  {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
