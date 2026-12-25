#!/usr/bin/env python3
"""Rename the product in one step: user-visible strings (all locales) + application id.

Usage: python3 scripts/rebrand.py "Outlaw" ci.outlaw.harness
Reads the current brand from brand.properties, replaces the old name in every
res/values*/strings*.xml, and rewrites brand.properties (Gradle reads the id there).
"""
import pathlib, re, sys

root = pathlib.Path(__file__).resolve().parent.parent
props = root / "brand.properties"
if len(sys.argv) != 3:
    sys.exit(__doc__)
new_name, new_id = sys.argv[1].strip(), sys.argv[2].strip()
if not re.fullmatch(r"[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+", new_id):
    sys.exit(f"invalid application id: {new_id}")
current = dict(
    line.split("=", 1) for line in props.read_text().splitlines()
    if "=" in line and not line.startswith("#")
)
old_name = current["name"].strip()
changed = 0
for f in sorted(root.glob("app/src/main/res/values*/strings*.xml")):
    text = f.read_text(encoding="utf-8")
    if old_name in text:
        changed += text.count(old_name)
        f.write_text(text.replace(old_name, new_name), encoding="utf-8")
header = "".join(l + "\n" for l in props.read_text().splitlines() if l.startswith("#"))
props.write_text(f"{header}name={new_name}\napplicationId={new_id}\n")
print(f"{old_name} -> {new_name}: {changed} string occurrences; applicationId={new_id}")
