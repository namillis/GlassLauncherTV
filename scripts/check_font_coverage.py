#!/usr/bin/env python3
"""Check that the bundled Inter fonts cover every character the app writes.

Reads every string in res/values*/strings.xml (strings, plurals and string
arrays) and every string and char literal in the app's main Java sources,
then checks each character against the cmap of each res/font/inter_*.ttf.
A character a font lacks would fall back to the system font, so Inter
would not draw it. Exits 1 and lists the gaps if there are any.

Run from the repo root (needs fontTools):
    uvx --from fonttools==4.69.1 python scripts/check_font_coverage.py [--originals DIR]
scripts/subset_fonts.sh runs it after subsetting, with the originals.
"""

from __future__ import annotations

import argparse
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

from fontTools.ttLib import TTFont

APP = os.path.join("glasslauncher", "app", "src", "main")
FONTS = sorted(glob.glob(os.path.join(APP, "res", "font", "inter_*.ttf")))

# Formatting and layout characters that are never drawn as glyphs.
IGNORED = {"\n", "\t", "\r", "\u200b", "\u200e", "\u200f", "\u2068", "\u2069", "\u00ad"}

ANDROID_ESCAPE = re.compile(r"\\(u[0-9a-fA-F]{4}|.)", re.S)
JAVA_ESCAPE = re.compile(r"\\(u+[0-9a-fA-F]{4}|[0-7]{1,3}|.)", re.S)


def android_text(raw: str) -> str:
    def repl(m):
        e = m.group(1)
        if e[0] == "u" and len(e) == 5:
            return chr(int(e[1:], 16))
        return {"n": "\n", "t": "\t"}.get(e, e)
    return ANDROID_ESCAPE.sub(repl, raw)


def strings_xml_chars() -> dict[str, str]:
    found: dict[str, str] = {}
    for path in sorted(glob.glob(os.path.join(APP, "res", "values*", "strings.xml"))):
        for el in ET.parse(path).getroot().iter():
            if el.tag not in ("string", "item"):
                continue
            text = android_text("".join(el.itertext()))
            for ch in text:
                found.setdefault(ch, f"{os.path.relpath(path)}: {el.get('name') or text[:40]}")
    return found


def java_text(raw: str) -> str:
    def repl(m):
        e = m.group(1)
        if e[0] == "u":
            return chr(int(e.lstrip("u"), 16))
        if e[0].isdigit():
            return chr(int(e, 8))
        return {"n": "\n", "t": "\t", "r": "\r", "b": "\b", "f": "\f", "s": " "}.get(e, e)
    return JAVA_ESCAPE.sub(repl, raw)


def java_literals(src: str):
    """Yield (offset, raw body) for each string and char literal, skipping
    comments (which can hold apostrophes and quotes)."""
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        if src.startswith("//", i):
            i = src.find("\n", i)
            i = n if i < 0 else i
        elif src.startswith("/*", i):
            i = src.find("*/", i + 2)
            i = n if i < 0 else i + 2
        elif src.startswith('"""', i):
            end = src.find('"""', i + 3)
            yield i, src[i + 3:end]
            i = end + 3
        elif c in "\"'":
            j = i + 1
            while j < n and src[j] != c:
                j += 2 if src[j] == "\\" else 1
            yield i, src[i + 1:j]
            i = j + 1
        else:
            i += 1


def java_chars() -> dict[str, str]:
    found: dict[str, str] = {}
    for path in sorted(glob.glob(os.path.join(APP, "java", "**", "*.java"), recursive=True)):
        with open(path, encoding="utf-8") as fh:
            src = fh.read()
        for start, raw in java_literals(src):
            line = src.count("\n", 0, start) + 1
            for ch in java_text(raw):
                found.setdefault(ch, f"{os.path.relpath(path)}:{line}")
    return found


def original_cmap(originals: str | None, font: str):
    """The cmap of the full Inter 4.1 file a subset was made from, if known."""
    if not originals:
        return None
    path = os.path.join(originals, ORIGINAL_NAMES[os.path.basename(font)])
    return TTFont(path)["cmap"].getBestCmap()


ORIGINAL_NAMES = {
    "inter_light.ttf": "Inter-Light.ttf",
    "inter_regular.ttf": "Inter-Regular.ttf",
    "inter_medium.ttf": "Inter-Medium.ttf",
    "inter_semibold.ttf": "Inter-SemiBold.ttf",
}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--originals", help="folder with the full Inter 4.1 TTFs; a character "
                    "they lack too is reported but is not a failure (the system font "
                    "drew it before subsetting as well)")
    args = ap.parse_args()
    if not FONTS:
        print("no res/font/inter_*.ttf found; run from the repo root", file=sys.stderr)
        return 2
    used = strings_xml_chars()
    for ch, where in java_chars().items():
        used.setdefault(ch, where)
    chars = sorted(ch for ch in used if ch not in IGNORED and ord(ch) >= 0x20)
    missing = 0
    never = set()
    for font in FONTS:
        cmap = TTFont(font)["cmap"].getBestCmap()
        full = original_cmap(args.originals, font)
        for ch in chars:
            if ord(ch) in cmap:
                continue
            if full is not None and ord(ch) not in full:
                never.add(ch)
                continue
            print(f"{os.path.basename(font)}: U+{ord(ch):04X} {ch!r} missing (first use {used[ch]})")
            missing += 1
    for ch in sorted(never):
        print(f"not in Inter 4.1 either, drawn by the system font: U+{ord(ch):04X} {ch!r} "
              f"(first use {used[ch]})")
    non_ascii = "".join(ch for ch in chars if ord(ch) > 0x7e)
    print(f"checked {len(chars)} characters ({len(non_ascii)} beyond ASCII: {non_ascii}) "
          f"against {len(FONTS)} fonts: {'OK' if not missing else f'{missing} gaps'}")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
