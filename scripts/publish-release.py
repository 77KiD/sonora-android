#!/usr/bin/env python3
"""Publishes the release APK just built, so phones that have Sonora are offered it.

This repository is private and the app cannot read it, so a release goes to the public repository that also holds
the language packs: the APK as a GitHub release there, and app/latest.json, which the app reads to learn the newest
version, where its APK is and its checksum.

    python scripts/publish-release.py ../sonora-android-languages          # write app/latest.json, show what is left to run
    python scripts/publish-release.py ../sonora-android-languages --push   # also make the GitHub release and push

Build first with `build.ps1 -Release`, from a tree with nothing uncommitted: the version is counted from the commits.
"""
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def git(folder: Path, *args: str) -> str:
    return subprocess.run(["git", "-C", str(folder), *args], capture_output=True, text=True, check=True).stdout.strip()


def main(args):
    push = "--push" in args
    args = [a for a in args if a != "--push"]
    if len(args) != 1:
        print(__doc__)
        return 2
    target = Path(args[0]).resolve()
    if not (target / ".git").exists():
        print(f"{target} is not a checkout of the public repository")
        return 1
    if git(ROOT, "status", "--porcelain"):
        print("There are uncommitted changes here: commit them and build again, so the APK is the version it says.")
        return 1
    version = (ROOT / "app" / "build" / "version.txt").read_text("utf-8").strip()
    apk = ROOT / f"Sonora-Personal-{version}-release.apk"
    if not apk.is_file():
        print(f"{apk.name} is not here: build it with build.ps1 -Release")
        return 1
    # The APK must be newer than the last commit, or it was built from an older tree.
    if apk.stat().st_mtime < int(git(ROOT, "log", "-1", "--format=%ct")):
        print(f"{apk.name} is older than the last commit: build again with build.ps1 -Release")
        return 1
    remote = git(target, "remote", "get-url", "origin")
    found = re.search(r"github\.com[:/]([^/]+/[^/]+?)(?:\.git)?$", remote)
    if not found:
        print(f"The public checkout's origin is not on GitHub: {remote}")
        return 1
    repository = found.group(1)
    data = apk.read_bytes()
    latest = {
        "version": version,
        "apk": f"https://github.com/{repository}/releases/download/v{version}/{apk.name}",
        "sha256": hashlib.sha256(data).hexdigest(),
        "size": len(data),
    }
    (target / "app").mkdir(exist_ok=True)
    (target / "app" / "latest.json").write_text(json.dumps(latest, indent=1) + "\n", "utf-8", newline="\n")
    print(f"app/latest.json: Sonora {version}, {len(data)} bytes")
    # The release first: a phone that reads the new latest.json must find the APK already there.
    steps = [
        ["gh", "release", "create", f"v{version}", str(apk), "--repo", repository, "--title", f"Sonora {version}",
         "--notes", f"Sonora for Android {version}. Phones that have Sonora are offered it under Settings → Updates."],
        ["git", "-C", str(target), "add", "app/latest.json"],
        ["git", "-C", str(target), "commit", "-m", f"chore: Sonora {version} is the latest release"],
        ["git", "-C", str(target), "push"],
    ]
    if not push:
        print("Left to run (or run this again with --push):")
        for step in steps:
            print("  " + " ".join(f'"{part}"' if " " in part else part for part in step))
        return 0
    for step in steps:
        done = subprocess.run(step)
        if done.returncode != 0:
            print(f"Stopped: {step[0]} {step[1]} failed")
            return 1
    print(f"Sonora {version} is published")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
