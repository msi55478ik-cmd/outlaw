import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import re
unchanged_except([])
a = answer()
if not re.search(r"pagination\.py", a):
    fail("the answer does not name shop/pagination.py")
if not re.search(r"(pagination\.py:13\b|(line|ligne|l\.)\s*13\b)", a, re.I):
    fail("the answer does not point at line 13")
if not re.search(r"range|count \+ 1|off.by.one|\+ ?1", a, re.I):
    fail("the answer does not explain the range bound")
ok()
