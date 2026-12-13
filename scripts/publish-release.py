#!/usr/bin/env python3
"""Publishes the release APK just built, so phones that have Sonora are offered it.

A release goes to the public repository that also holds the language packs: the APK as a GitHub release there, and
app/latest.json, which the app reads to learn the newest version, where its APK is, its checksum and what is new.

    python scripts/publish-release.py ../sonora-android-languages          # write app/latest.json, show what is left to run
    python scripts/publish-release.py ../sonora-android-languages --push   # also make the GitHub release and push
    python scripts/publish-release.py ../sonora-android-languages --preview --push   # a version for testing

--preview publishes a version handed out for testing before it is released: a GitHub prerelease, named in
app/preview.json, which only phones with Settings → Updates → Preview versions turned on are offered.

What is new is read from the commits since the release before: the subjects that begin with feat, fix or perf.

The APK comes from scripts/sign-release.ps1, which signs the one GitHub built from the commit checked out here, or
from `build.ps1 -Release` or `build.sh --release` run on a tree with nothing uncommitted: the version is counted
from the commits.

When Sonora-Personal-<version>-unsigned.apk lies beside the release APK, it is the build the release was signed from.
The two are compared first (scripts/verify-release.py), the unsigned one is published in the same release, and its
checksum is written down, so anyone can check a release against what GitHub built.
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


def since(target: Path, names) -> str:
    """The commit of the furthest on of the releases those files name, if it is one HEAD was built on."""
    best, most = "", -1
    for name in names:
        try:
            commit = json.loads((target / "app" / name).read_text("utf-8")).get("commit", "")
        except (OSError, ValueError):
            continue
        if not re.fullmatch(r"[0-9a-f]{40}", commit or ""):
            continue
        if subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", commit, "HEAD"], capture_output=True).returncode != 0:
            continue
        count = int(git(ROOT, "rev-list", "--count", commit))
        if count > most:
            best, most = commit, count
    return best


def notes(before: str):
    """What is new since `before`: the subjects of the commits that add, mend or speed something up, newest first."""
    if not before:
        return []
    out = []
    for subject in git(ROOT, "log", "--no-merges", "--format=%s", f"{before}..HEAD").splitlines():
        found = re.match(r"(feat|fix|perf)(\([^)]*\))?!?:\s*(.+)", subject)
        if not found:
            continue
        line = found.group(3).strip()
        line = line[0].upper() + line[1:]
        if line not in out:
            out.append(line)
    return out[:20]


def main(args):
    push = "--push" in args
    preview = "--preview" in args
    args = [a for a in args if a not in ("--push", "--preview")]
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
    # The build GitHub made, which this release is the signed copy of: nothing is published when they differ.
    unsigned = ROOT / f"Sonora-Personal-{version}-unsigned.apk"
    if unsigned.is_file():
        same = subprocess.run([sys.executable, str(ROOT / "scripts" / "verify-release.py"), str(apk), str(unsigned)])
        if same.returncode != 0:
            print(f"{apk.name} is not the signed copy of {unsigned.name}: sign that build again with scripts/sign-release.ps1")
            return 1
    else:
        unsigned = None
        print("No unsigned build from GitHub lies beside the APK: this release cannot be checked against one.")
    # The commits the APK was built from, as app/build.gradle counts them: it tells two builds of a version apart.
    build = int(git(ROOT, "rev-list", "--count", "HEAD"))
    tag = f"v{version}-preview.{build}" if preview else f"v{version}"
    new = notes(since(target, ["latest.json", "preview.json"] if preview else ["latest.json"]))
    latest = {
        "version": version,
        "apk": f"https://github.com/{repository}/releases/download/{tag}/{apk.name}",
        "sha256": hashlib.sha256(data).hexdigest(),
        "size": len(data),
        "build": build,
        "commit": git(ROOT, "rev-parse", "HEAD"),
        "notes": new,
    }
    if unsigned:
        latest["unsigned"] = f"https://github.com/{repository}/releases/download/{tag}/{unsigned.name}"
        latest["unsigned_sha256"] = hashlib.sha256(unsigned.read_bytes()).hexdigest()
    named = "preview.json" if preview else "latest.json"
    (target / "app").mkdir(exist_ok=True)
    (target / "app" / named).write_text(json.dumps(latest, indent=1, ensure_ascii=False) + "\n", "utf-8", newline="\n")
    print(f"app/{named}: Sonora {version} build {build}, {len(data)} bytes, {len(new)} lines of what is new")
    # The release first: a phone that reads the new latest.json must find the APK already there.
    title = f"Sonora {version} preview {build}" if preview else f"Sonora {version}"
    said = (f"A version of Sonora for Android {version} for testing. Phones with Settings → Updates → Preview versions turned on are offered it."
            if preview else f"Sonora for Android {version}. Phones that have Sonora are offered it under Settings → Updates.")
    if new:
        said += "\n\n" + "\n".join(f"- {line}" for line in new)
    if unsigned:
        said += (f"\n\n{unsigned.name} is this release as GitHub built it, before it was signed. To check the release against it:\n\n"
                 f"```\ngh attestation verify {unsigned.name} --repo 77KiD/sonora-android\n"
                 f"python scripts/verify-release.py {apk.name} {unsigned.name}\n```")
    steps = [
        ["gh", "release", "create", tag, str(apk)] + ([str(unsigned)] if unsigned else []) + ["--repo", repository, "--title", title, "--notes", said] + (["--prerelease"] if preview else []),
        ["git", "-C", str(target), "add", f"app/{named}"],
        ["git", "-C", str(target), "commit", "-m", f"chore: Sonora {version} build {build} is the latest {'preview' if preview else 'release'}"],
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
    print(f"{title} is published")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
