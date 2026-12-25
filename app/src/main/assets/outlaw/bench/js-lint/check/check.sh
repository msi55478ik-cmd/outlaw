#!/bin/sh
# Banc Outlaw 15 checker: sh check.sh <work> <check> <pristine>. Exit 0 pass, 1 fail, 77 skipped.
command -v python3 >/dev/null 2>&1 || { echo "SKIP: python3 not installed"; exit 77; }
cd "$2" || exit 1
exec python3 -I -S -B "$2/check.py" "$1" "$2" "$3"
