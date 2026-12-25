import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import ast
src = read("report.py")
tree = ast.parse(src)
funcs = {n.name: n for n in tree.body if isinstance(n, ast.FunctionDef)}
if "report" not in funcs:
    fail("report() is gone")
r = funcs["report"]
length = r.end_lineno - r.lineno + 1
if length > 15:
    fail("report() is still %d lines long" % length)
if len(funcs) < 3:
    fail("expected report() split into at least 2 helper functions")


def ref_report(orders):
    """The reference: the original report() (pristine report.py), kept here so its result is computed in this process."""
    totals = {}
    for o in orders:
        if o.get("status") == "cancelled":
            continue
        amount = o["qty"] * o["unit_price"]
        if o.get("coupon") == "HALF":
            amount = amount / 2
        totals[o["customer"]] = totals.get(o["customer"], 0) + amount
    lines = ["%s: %.2f" % (name, totals[name]) for name in sorted(totals)]
    lines.append("TOTAL: %.2f" % sum(totals[name] for name in totals))
    best = None
    for name in sorted(totals):
        if best is None or totals[name] > totals[best]:
            best = name
    lines.append("BEST: %s" % (best if best is not None else "-"))
    return "\n".join(lines)


def rand_orders():
    """Random orders whose amounts are exact in binary (halves of multiples of 0.5), so any summation order agrees."""
    names = RAND.sample(["al", "bea", "cy", "dee", "eli", "flo", "gus", "zoe"], RAND.randint(2, 5))
    out = []
    for _ in range(RAND.randint(3, 9)):
        o = {"customer": RAND.choice(names), "qty": RAND.randint(1, 12), "unit_price": RAND.randint(1, 80) / 2}
        if RAND.random() < 0.3:
            o["coupon"] = "HALF"
        if RAND.random() < 0.2:
            o["status"] = "cancelled"
        out.append(o)
    return out


cases = [
    [{"customer": "zoe", "qty": 4, "unit_price": 5.0, "coupon": "HALF"}, {"customer": "al", "qty": 1, "unit_price": 7.5},
     {"customer": "al", "qty": 9, "unit_price": 9.0, "status": "cancelled"}],
    [],
    [{"customer": "b", "qty": 1, "unit_price": 1.0}, {"customer": "a", "qty": 1, "unit_price": 1.0}],
    rand_orders(), rand_orders(), rand_orders(),
]
steps = [{"op": "import", "mod": "report", "as": "r"}]
steps += [{"op": "call", "obj": "r", "attr": "report", "args": [c], "id": "c%d" % i} for i, c in enumerate(cases)]
res = probe(steps, "report.py")
for i, c in enumerate(cases):
    expect(res, "c%d" % i, ref_report(c), "report(%r)" % c)
must_unit(["test_report"], "the project's tests")
ok()
