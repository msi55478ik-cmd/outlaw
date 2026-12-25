import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

# Observed outputs of greet.py on a name chosen now, compared here.
name = RAND.choice("ABCDEFGHIJKLMNOPQRSTUVWXYZ") + "".join(RAND.choice("abcdefghijklmnopqrstuvwxyz") for _ in range(RAND.randint(3, 7)))
out = must_run(["python3", "greet.py", "--shout", name], "greet.py --shout")
if out.strip() != ("Hello, " + name + "!").upper():
    fail("--shout %s printed %s" % (name, out.strip()))
out = must_run(["python3", "greet.py", name], "greet.py")
if out.strip() != "Hello, " + name + "!":
    fail("plain greet %s printed %s" % (name, out.strip()))
tests = "".join(read(p) for p in files(WORK) if p.startswith("tests/") and p.endswith(".py"))
if "shout" not in tests:
    fail("no test mentions --shout")
must_unit(["discover:tests"], "the project's tests")
ok()
