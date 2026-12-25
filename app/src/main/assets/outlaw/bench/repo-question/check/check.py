import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import re
unchanged_except([])
a = answer()
if not re.search(r"net/retry\.py:(7|8|9)\b", a):
    fail("no citation of net/retry.py:7-9 (delay_for)")
if not re.search(r"net/retry\.py:4\b", a) and "MAX_DELAY" not in a:
    fail("the answer does not point at MAX_DELAY")
if not re.search(r"\b30(\.0)?\s*(s\b|sec|seconds|secondes)", a, re.I):
    fail("the answer does not give the 30 second cap")
ok()
