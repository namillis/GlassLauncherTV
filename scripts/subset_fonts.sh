#!/bin/sh
# Build the four bundled Inter fonts (glasslauncher/app/src/main/res/font/
# inter_{light,regular,medium,semibold}.ttf) from the Inter 4.1 originals,
# subset to Latin, Greek and Cyrillic.
#
# The originals are extras/ttf/Inter-{Light,Regular,Medium,SemiBold}.ttf in
# Inter-4.1.zip from https://github.com/rsms/inter/releases/tag/v4.1
# (SIL Open Font License 1.1, see Inter-LICENSE.txt; the license names no
# Reserved Font Name, so the subset keeps the name Inter).
#
# Kept: Basic Latin through Latin Extended-B, Latin Extended Additional,
# IPA modifiers and combining marks, Greek, Cyrillic, general punctuation,
# currency, letterlike symbols, arrows and the symbols the UI uses (minus,
# circled slash, check mark, multiplication x). Kept OpenType features: the
# ones Android's text shaper applies by default (ccmp, locl, calt, kern,
# mark, mkmk) plus case and tnum. Hinting, the name table and the .notdef
# outline are kept so text renders exactly as before. Dropped: the other
# scripts, the stylistic sets and character variants, and glyph names.
# A character outside the subset falls back to the system font.
#
# Run from the repo root:
#   scripts/subset_fonts.sh [DIR]
# DIR holds the four original TTFs. Without it the script downloads
# Inter-4.1.zip and checks its SHA-256. Needs uvx (https://docs.astral.sh/uv/)
# for fontTools. Ends by running scripts/check_font_coverage.py.
set -eu

FONTTOOLS="fonttools==4.69.1"
ZIP_URL="https://github.com/rsms/inter/releases/download/v4.1/Inter-4.1.zip"
ZIP_SHA256="9883fdd4a49d4fb66bd8177ba6625ef9a64aa45899767dde3d36aa425756b11e"
OUT="glasslauncher/app/src/main/res/font"

LATIN="U+0000-024F,U+02B0-02FF,U+0300-036F,U+1E00-1EFF,U+2000-206F,U+20A0-20CF,U+2100-214F,U+2190-21FF"
SYMBOLS="U+2212,U+2298,U+2713,U+2715,U+FEFF,U+FFFD"
UNICODES="$LATIN,U+0370-03FF,U+0400-04FF,$SYMBOLS"
FEATURES="ccmp,locl,calt,kern,mark,mkmk,case,tnum"

[ -d "$OUT" ] || { echo "run from the repo root" >&2; exit 2; }

if [ $# -ge 1 ]; then
    SRC=$1
else
    SRC=$(mktemp -d)
    trap 'rm -rf "$SRC"' EXIT
    curl -fsSL -o "$SRC/Inter-4.1.zip" "$ZIP_URL"
    echo "$ZIP_SHA256  $SRC/Inter-4.1.zip" | shasum -a 256 -c -
    unzip -q -j "$SRC/Inter-4.1.zip" extras/ttf/Inter-Light.ttf extras/ttf/Inter-Regular.ttf \
        extras/ttf/Inter-Medium.ttf extras/ttf/Inter-SemiBold.ttf -d "$SRC"
fi

for pair in Light:light Regular:regular Medium:medium SemiBold:semibold; do
    name=${pair%%:*}
    res=${pair#*:}
    uvx --from "$FONTTOOLS" pyftsubset "$SRC/Inter-$name.ttf" \
        --unicodes="$UNICODES" \
        --layout-features="$FEATURES" \
        --name-IDs='*' --name-languages='*' --notdef-outline \
        --output-file="$OUT/inter_$res.ttf"
    echo "wrote $OUT/inter_$res.ttf"
done

uvx --from "$FONTTOOLS" python scripts/check_font_coverage.py --originals "$SRC"
