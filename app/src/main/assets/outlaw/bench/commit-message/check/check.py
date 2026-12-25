import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import re
unchanged_except([])
a = answer().strip()
# The message may be wrapped in a code fence: take the first fenced block if any.
m = re.search(r"```[a-z]*\n(.*?)```", a, re.S)
msg = (m.group(1) if m else a).strip()
lines = msg.splitlines()
if not lines:
    fail("no commit message in the answer")
subject = lines[0].strip()
if not re.match(r"^(fix|feat|perf|refactor)(\([a-z0-9_./-]+\))?!?: \S.{3,}$", subject):
    fail("subject is not a Conventional Commit: %r" % subject)
if len(subject) > 72:
    fail("subject longer than 72 characters")
if "timeout" not in msg.lower():
    fail("the message does not mention the timeout")
if len(lines) > 1 and lines[1].strip():
    fail("no blank line after the subject")
ok()
