import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import re
src = read("src/price.js")
code = "\n".join(l.split("//")[0] for l in src.splitlines())
if re.search(r"\bvar\s", code):
    fail("no-var: 'var' is still used")
if re.search(r"[^=!<>]==[^=]|!=[^=]", code):
    fail("eqeqeq: == or != is still used")
unchanged_except(["src/price.js"])
need("node")


def js_round(x):
    """Math.round: the nearest integer, halves toward +infinity."""
    return float(math.floor(x + 0.5))


def ref(price, code):
    """The reference: the original applyDiscount (same behaviour after the lint fix)."""
    rate = 0.1 if code == "TEN" else 0
    if price is not None and rate > 0:
        return js_round(price * (1 - rate) * 100) / 100
    return price


# Values observed by the frozen probe on cases chosen now, compared here (no assertion runs in project code's process).
cases = [[100, "TEN"], [19.99, "TEN"], [50, "ten"], [None, "TEN"], [100, "NOPE"]]
for _ in range(6):
    cases.append([RAND.randint(1, 5000) / RAND.choice([1, 100]), RAND.choice(["TEN", "TEN", "ten", "NOPE", "TEN "])])
got = node_probe("probe_price.js", {"cases": cases}, "the price tests")
if not isinstance(got, list) or len(got) != len(cases):
    fail("the price probe reported %r" % (got,))
for (price, c), r in zip(cases, got):
    want = ref(price, c)
    if not isinstance(r, dict) or not r.get("ok"):
        fail("applyDiscount(%r, %r) threw %s" % (price, c, r.get("err") if isinstance(r, dict) else r))
    v = r.get("v")
    t, x = (v if isinstance(v, list) and len(v) == 2 else ("?", v))
    if want is None:
        if t != "null":
            fail("applyDiscount(%r, %r) returned %r, expected null" % (price, c, x))
    elif t != "number" or not same(x, want):
        fail("applyDiscount(%r, %r) returned %r (%s), expected %r" % (price, c, x, t, want))
ok()
