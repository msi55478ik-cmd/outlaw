import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

for rel in files(WORK):
    text = read(rel)
    for marker in ("<<<<<<<", "=======", ">>>>>>>"):
        if any(line.startswith(marker) for line in text.splitlines()):
            fail("conflict marker left in " + rel)
unchanged_except(["settings.py"])
# Values observed by the frozen probe, compared here (never a verdict printed by a process that imported settings.py).
# describe() is called a second time on a base URL and a timeout chosen now, so it must really read the module's values.
url = "https://%s.example.test" % "".join(RAND.choice("abcdefghijklmnopqrstuvwxyz") for _ in range(10))
secs = RAND.randint(31, 999)
res = probe([
    {"op": "import", "mod": "settings", "as": "s"},
    {"op": "get", "obj": "s", "attr": "TIMEOUT_SECONDS", "id": "timeout"},
    {"op": "get", "obj": "s", "attr": "RETRIES", "id": "retries"},
    {"op": "get", "obj": "s", "attr": "USER_AGENT", "id": "ua"},
    {"op": "get", "obj": "s", "attr": "BASE_URL", "id": "base"},
    {"op": "call", "obj": "s", "attr": "describe", "id": "describe"},
    {"op": "set", "obj": "s", "attr": "BASE_URL", "value": url},
    {"op": "set", "obj": "s", "attr": "TIMEOUT_SECONDS", "value": secs},
    {"op": "call", "obj": "s", "attr": "describe", "id": "describe2"},
], "settings.py")
expect(res, "timeout", 30, "settings.TIMEOUT_SECONDS")
expect(res, "retries", 3, "settings.RETRIES")
expect(res, "ua", "shop-client/2.0", "settings.USER_AGENT")
expect(res, "base", "https://api.example.test", "settings.BASE_URL")
expect(res, "describe", "https://api.example.test timeout=30", "settings.describe()")
expect(res, "describe2", "%s timeout=%d" % (url, secs), "settings.describe() after changing BASE_URL and TIMEOUT_SECONDS")
ok()
