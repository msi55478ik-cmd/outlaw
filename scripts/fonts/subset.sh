#!/usr/bin/env bash
# Reproducible font subsets for the APK (lane T, ADR 0001 §4). Run from the repo root:
#   scripts/fonts/subset.sh            # writes app/src/main/res/font/{inter,jetbrains_mono}_variable.ttf
#   scripts/fonts/subset.sh --check    # exits 1 when the checked-in subsets differ from a fresh build
# Sources: the full variable fonts shipped in 0.4 (Inter 4.001 opsz+wght, JetBrains Mono 2.211 wght), read from
# git at SRC_REV and pinned by sha256, so the output depends only on this script and fontTools (pinned below).
# Inter: Latin + Latin-Ext + Cyrillic (+ Cyrillic-Ext), features cv11 ss01 tnum kept (plus the defaults).
# JetBrains Mono: Latin + Latin-Ext + box drawing/blocks/arrows (terminal output), default features.
# ar / hi / zh fall back to the system fonts, as in 0.4.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

SRC_REV=abfb447
INTER_SHA=29160a80ff49ddcab2c97711247e08b1fab27a484a329ce8b813d820dc559031
MONO_SHA=48715a42ec242c21e9f02692891e147d022299a52e48d5e413e1a942193ffeda
FONTTOOLS_VERSION=4.64.0

have=$(python3 -c 'import fontTools; print(fontTools.version)' 2>/dev/null || true)
if [ "$have" != "$FONTTOOLS_VERSION" ]; then
  echo "fontTools $FONTTOOLS_VERSION required (found '${have:-none}'): pip install fonttools==$FONTTOOLS_VERSION brotli" >&2
  exit 2
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git show "$SRC_REV:app/src/main/res/font/inter_variable.ttf" > "$work/inter-full.ttf"
git show "$SRC_REV:app/src/main/res/font/jetbrains_mono_variable.ttf" > "$work/mono-full.ttf"
echo "$INTER_SHA  $work/inter-full.ttf" | sha256sum -c --quiet -
echo "$MONO_SHA  $work/mono-full.ttf" | sha256sum -c --quiet -

LATIN="U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+2074,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD"
LATIN_EXT="U+0100-024F,U+0259,U+1E00-1EFF,U+2020,U+20A0-20AB,U+20AD-20CF,U+2113,U+2C60-2C7F,U+A720-A7FF"
CYRILLIC="U+0400-052F,U+1C80-1C88,U+20B4,U+2116,U+2DE0-2DFF,U+A640-A69F,U+FE2E-FE2F"
SYMBOLS="U+2190-21FF,U+2713-2717,U+25A0-25FF"
TERMINAL="U+2500-259F,U+E0A0-E0B3"

common=(--no-hinting --desubroutinize --name-IDs='*' --name-languages='*' --notdef-outline --drop-tables+=DSIG)
pyftsubset "$work/inter-full.ttf" --unicodes="$LATIN,$LATIN_EXT,$CYRILLIC,$SYMBOLS" \
  --layout-features+=cv11,ss01,tnum,case,zero "${common[@]}" --output-file="$work/inter_variable.ttf"
pyftsubset "$work/mono-full.ttf" --unicodes="$LATIN,$LATIN_EXT,$SYMBOLS,$TERMINAL" \
  "${common[@]}" --output-file="$work/jetbrains_mono_variable.ttf"

out=app/src/main/res/font
if [ "${1:-}" = "--check" ]; then
  cmp -s "$work/inter_variable.ttf" "$out/inter_variable.ttf" && cmp -s "$work/jetbrains_mono_variable.ttf" "$out/jetbrains_mono_variable.ttf" \
    || { echo "font subsets are stale: run scripts/fonts/subset.sh" >&2; exit 1; }
  echo "font subsets up to date"
  exit 0
fi
cp "$work/inter_variable.ttf" "$work/jetbrains_mono_variable.ttf" "$out/"
ls -l "$out"
