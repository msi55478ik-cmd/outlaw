import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import re
hits = []
for rel in files(WORK):
    if rel.endswith(".py"):
        if re.search(r"\bfetchUsr\b", read(rel)):
            hits.append(rel)
if hits:
    fail("fetchUsr still used in " + ", ".join(hits))
if not re.search(r"^def fetchUser\(", read("app/api.py"), re.M):
    fail("app/api.py does not define fetchUser")
for rel in ("app/service.py", "app/cli.py", "tests/test_api.py"):
    if "fetchUser" not in read(rel):
        fail(rel + " does not use fetchUser")
# Values observed by the frozen probe, compared here. After the fixed cases, USERS is replaced by a table chosen now, so
# the functions must really look names up (and app.service must go through app.api's renamed fetchUser).
users = {i: "".join(RAND.choice("abcdefghijklmnopqrstuvwxyz") for _ in range(6)) for i in RAND.sample(range(3, 900), 3)}
missing = RAND.randint(900, 990)
steps = [
    {"op": "import", "mod": "app.api", "as": "api"},
    {"op": "import", "mod": "app.service", "as": "svc"},
    {"op": "call", "obj": "api", "attr": "fetchUser", "args": [2], "id": "bob"},
    {"op": "call", "obj": "svc", "attr": "greeting", "args": [1], "id": "g1"},
    {"op": "call", "obj": "svc", "attr": "greeting", "args": [9], "id": "g9"},
    {"op": "set", "obj": "api", "attr": "USERS", "value": {"$dict": [[k, v] for k, v in users.items()]}},
    {"op": "call", "obj": "api", "attr": "fetchUser", "args": [missing], "id": "none"},
    {"op": "call", "obj": "svc", "attr": "greeting", "args": [missing], "id": "gnone"},
]
for k in users:
    steps.append({"op": "call", "obj": "api", "attr": "fetchUser", "args": [k], "id": "f%d" % k})
    steps.append({"op": "call", "obj": "svc", "attr": "greeting", "args": [k], "id": "g%d" % k})
res = probe(steps, "app/api.py, app/service.py")
expect(res, "bob", "bob", "fetchUser(2)")
expect(res, "g1", "hello ana", "greeting(1)")
expect(res, "g9", "who?", "greeting(9)")
expect(res, "none", None, "fetchUser(%d) for an unknown id" % missing)
expect(res, "gnone", "who?", "greeting(%d) for an unknown id" % missing)
for k, v in users.items():
    expect(res, "f%d" % k, v, "fetchUser(%d)" % k)
    expect(res, "g%d" % k, "hello " + v, "greeting(%d)" % k)
must_unit(["tests.test_api"], "the project's tests")
ok()
