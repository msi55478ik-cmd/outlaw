import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

unchanged_except(["inventory.py"])


def ref_total(rows):
    """The reference: the stock value of CSV rows (name, price, quantity), rounded to cents."""
    return round(sum(float(p) * int(q) for _, p, q in rows), 2)


def rand_rows():
    rows = []
    for _ in range(RAND.randint(2, 6)):
        name = "".join(RAND.choice("abcdefghijklmnopqrstuvwxyz") for _ in range(RAND.randint(3, 8)))
        rows.append((name, "%d.%02d" % (RAND.randint(0, 99), RAND.randint(0, 99)), str(RAND.randint(1, 40))))
    return rows


# Values observed by the frozen probe on rows chosen now, compared here with the reference.
cases = [[("pen", "1.20", "10"), ("book", "7.50", "2")], rand_rows(), rand_rows()]
steps = [{"op": "import", "mod": "inventory", "as": "inv"}]
for i, rows in enumerate(cases):
    arg = [{"$tuple": list(r)} for r in rows]
    steps.append({"op": "call", "obj": "inv", "attr": "load", "args": [arg], "id": "load%d" % i})
    steps.append({"op": "call", "obj": "inv", "attr": "total", "args": [{"$ref": "load%d" % i}], "id": "total%d" % i})
steps.append({"op": "call", "obj": "inv", "attr": "total", "args": [[]], "id": "empty"})
res = probe(steps, "inventory.py")
for i, rows in enumerate(cases):
    loaded = value(res, "load%d" % i, "inventory.load(%r)" % rows)
    names = [x.get("name") if isinstance(x, dict) else None for x in loaded] if isinstance(loaded, list) else None
    if names != [r[0] for r in rows]:
        fail("inventory.load(%r) lost the names: %r" % (rows, loaded))
    expect(res, "total%d" % i, ref_total(rows), "inventory.total(load(%r))" % rows)
expect(res, "empty", 0, "inventory.total([])")
out = must_run(["python3", "main.py"], "main.py")
if out.strip() != "27.0":
    fail("main.py printed " + out.strip())
ok()
