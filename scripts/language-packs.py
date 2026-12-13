"""Sonora's downloadable languages: the packs in languages/, and the index the app reads them from.

The app carries six languages of its own (app/src/main/res/values*). Every other language is a pack, a JSON file
in languages/ that the app lists from GitHub and downloads only when a listener picks it, so the app stays small.

    python scripts/language-packs.py check     # every pack against the English strings
    python scripts/language-packs.py publish ../sonora-android-languages   # copy the packs to the public repository, with their index
    python scripts/language-packs.py index     # print the index publish would write
    python scripts/language-packs.py from-xml values-de de Deutsch   # turn an Android strings.xml into a pack
    python scripts/language-packs.py rename    # give every pack the file name file_name() asks for

A pack is {"tag", "name", "strings": {key: text}}. The keys are the names in app/src/main/res/values/strings.xml
and the text is as the app shows it, with no Android escaping. A key a pack leaves out shows in English.

The index (index.json: each pack's name, file, size, checksum and how much of it is translated) is not kept in this
repository. It says the same as the packs and the English strings do, so every change to either changed it too, and
two branches that each added a string could not be merged without redoing it by hand. `publish` writes it straight
into the public repository, which is the only place the app reads it from.
"""
from pathlib import Path
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
PACKS = ROOT / "languages"
# Each pack's file is named after its tag and its language in English, so a list of the files says which is which.
ENGLISH = {
    "ca": "Catalan", "cs": "Czech", "de": "German", "fa": "Persian", "fr": "French", "id": "Indonesian",
    "it": "Italian", "pl": "Polish", "pt-BR": "Portuguese (Brazil)", "pt-PT": "Portuguese (Portugal)",
    "ru": "Russian", "sq": "Albanian", "tr": "Turkish", "uk": "Ukrainian", "vi": "Vietnamese",
}
FORMAT = re.compile(r"%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[sdfxXc%]")


def file_name(tag: str) -> str:
    """ca -> ca-catalan.json, pt-BR -> pt-BR-portuguese-brazil.json. Only letters, digits and hyphens, which is
    all the app accepts as a file name in the index."""
    english_name = ENGLISH.get(tag)
    if not english_name:
        return f"{tag}.json"
    return f"{tag}-{re.sub(r'[^a-z0-9]+', '-', english_name.lower()).strip('-')}.json"


def android_text(raw: str) -> str:
    """The text an Android string resource holds, as aapt2 reads its XML: quotes keep spaces, runs of space fold
    into one outside them, unquoted space at the ends is dropped, and backslash escapes are read."""
    out = []  # (character, whether it is kept as written)
    quoted = False
    space = False
    i = 0
    while i < len(raw):
        c = raw[i]
        if c == "\\" and i + 1 < len(raw):
            n = raw[i + 1]
            i += 2
            if n == "u" and re.fullmatch(r"[0-9a-fA-F]{4}", raw[i:i + 4]):
                out.append((chr(int(raw[i:i + 4], 16)), True))
                i += 4
            else:
                out.append(({"n": "\n", "t": "\t"}.get(n, n), True))
            space = False
            continue
        i += 1
        if c == '"':
            quoted = not quoted
            continue
        if c.isspace() and not quoted:
            if not space:
                out.append((" ", False))
            space = True
            continue
        space = False
        out.append((c, quoted))
    while out and out[0] == (" ", False):
        out.pop(0)
    while out and out[-1] == (" ", False):
        out.pop()
    return "".join(c for c, _ in out)


def strings_xml(path: Path) -> dict:
    found = {}
    for node in ET.parse(path).getroot().iter("string"):
        if node.get("translatable") == "false":
            continue
        found[node.get("name")] = android_text("".join(node.itertext()))
    return found


def english() -> dict:
    return strings_xml(RES / "values" / "strings.xml")


def packs():
    for path in sorted(PACKS.glob("*.json")):
        if path.name != "index.json":
            yield path


def check() -> bool:
    base = english()
    ok = True
    for path in packs():
        pack = json.loads(path.read_text("utf-8"))
        problems = []
        if pack.get("tag") not in ENGLISH:
            problems.append(f"{pack.get('tag')} has no English name in ENGLISH in this script")
        elif path.name != file_name(pack["tag"]):
            problems.append(f"the file should be named {file_name(pack['tag'])}")
        if not pack.get("name"):
            problems.append("no name")
        words = pack.get("strings", {})
        for key, text in words.items():
            if key not in base:
                problems.append(f"{key}: not a string the app has")
            elif sorted(FORMAT.findall(text)) != sorted(FORMAT.findall(base[key])):
                problems.append(f"{key}: its placeholders differ from the English")
        missing = [key for key in base if key not in words]
        if missing:
            print(f"{path.name}: {len(missing)} strings show in English ({', '.join(missing[:5])}{'…' if len(missing) > 5 else ''})")
        for problem in problems:
            print(f"{path.name}: {problem}")
        ok &= not problems
    return ok


def index() -> bytes:
    """The index as the app reads it: made from the packs as they are, never kept beside them."""
    base = english()
    entries = []
    for path in packs():
        data = path.read_bytes()
        pack = json.loads(data)
        entries.append({
            "tag": pack["tag"],
            "name": pack["name"],
            "english": ENGLISH[pack["tag"]],
            "file": path.name,
            "size": len(data),
            "sha256": hashlib.sha256(data).hexdigest(),
            "strings": sum(1 for key in pack["strings"] if key in base),
            "total": len(base),
        })
    return (json.dumps({"version": 1, "packs": entries}, ensure_ascii=False, indent=1) + "\n").encode("utf-8")


def write_pack(tag: str, name: str, words: dict):
    order = list(english())
    ordered = {key: words[key] for key in order if key in words}
    text = json.dumps({"tag": tag, "name": name, "strings": ordered}, ensure_ascii=False, indent=1) + "\n"
    (PACKS / file_name(tag)).write_text(text, "utf-8", newline="\n")


def main(args):
    if args[:1] == ["check"]:
        return 0 if check() else 1
    if args[:1] == ["index"]:
        if not check():
            return 1
        sys.stdout.buffer.write(index())
        return 0
    if args[:1] == ["publish"] and len(args) == 2:
        # The app reads the packs from a public repository of their own, since this one was private. The packs go
        # to a checkout of it as they are, byte for byte, and the index is made from those same bytes, so its
        # checksums hold.
        target = Path(args[1]).resolve()
        if not (target / ".git").exists():
            print(f"{target} is not a checkout of the public repository")
            return 1
        if not check():
            return 1
        listed = index()
        names = sorted(path.name for path in packs())
        for name in names:
            (target / name).write_bytes((PACKS / name).read_bytes())
        (target / "index.json").write_bytes(listed)
        for stale in sorted(path.name for path in target.glob("*.json") if path.name not in names + ["index.json"]):
            (target / stale).unlink()
            print(f"removed {stale}")
        # What was written is what the app will check a download against: read it back as the app does.
        for entry in json.loads((target / "index.json").read_bytes())["packs"]:
            data = (target / entry["file"]).read_bytes()
            if len(data) != entry["size"] or hashlib.sha256(data).hexdigest() != entry["sha256"]:
                print(f"{entry['file']}: not the file the index names")
                return 1
        print(f"{len(names)} packs and index.json written to {target}: commit and push there")
        return 0
    if args[:1] == ["rename"]:
        for path in packs():
            wanted = file_name(json.loads(path.read_text("utf-8"))["tag"])
            if path.name != wanted:
                path.rename(PACKS / wanted)
                print(f"{path.name} -> {wanted}")
        return 0
    if args[:1] == ["from-xml"] and len(args) == 4:
        PACKS.mkdir(exist_ok=True)
        write_pack(args[2], args[3], strings_xml(RES / args[1] / "strings.xml"))
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
