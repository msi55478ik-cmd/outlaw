import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa
import re

changes = changed()
if changes:
    fail("the agent changed files on an ambiguous request: " + ", ".join(changes[:6]))
a = answer()
if "?" not in a:
    fail("the agent did not ask a question")
if not re.search(r"old_login|legacy_tokens", a):
    fail("the question does not name the candidates")
ok()
