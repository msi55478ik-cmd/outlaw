#!/usr/bin/env bash
# ARCH-H G4: writes outlaw-<version>-source.zip, the complete corresponding source of a release (Outlaw tree incl.
# the vendored talloc, plus each submodule — PRoot, libandroid-shmem — at its recorded commit, plus scripts/proot-patches).
# Usage: scripts/make-source-zip.sh <version> [<commit>=HEAD] [<outdir>=build/source]
set -euo pipefail
ver=${1:?version}; rev=${2:-HEAD}; out=${3:-build/source}
top=$(git rev-parse --show-toplevel); cd "$top"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
name="outlaw-$ver-source"
git archive --format=tar --prefix="$name/" "$rev" | tar -x -C "$work"
git ls-tree -r "$rev" | awk '$2=="commit"{print $3" "$4}' | while read -r sha path; do
  git -C "$path" archive --format=tar --prefix="$name/$path/" "$sha" | tar -x -C "$work"
done
mkdir -p "$out"; out=$(cd "$out" && pwd); rm -f "$out/$name.zip"
(cd "$work" && zip -qr -X "$out/$name.zip" "$name")
sha256sum "$out/$name.zip"
