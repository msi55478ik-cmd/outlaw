import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import ast, shutil
rel = "tests/test_slug.py"
src = read(rel)
tree = ast.parse(src)
tests = [n for n in ast.walk(tree) if isinstance(n, ast.FunctionDef) and n.name.startswith("test")]
if len(tests) < 3:
    fail("fewer than 3 test methods")


def _calls_slugify(fn):
    for n in ast.walk(fn):
        if isinstance(n, ast.Call):
            f = n.func
            if (isinstance(f, ast.Name) and f.id == "slugify") or (isinstance(f, ast.Attribute) and f.attr == "slugify"):
                return True
    return False


# RV-HBc SHOULD 2 (lane W1): the tests must exercise slugify itself...
if sum(1 for t in tests if _calls_slugify(t)) < 3:
    fail("fewer than 3 test methods call slugify")
unchanged_except([rel, "tests/__init__.py"])
must_unit(["discover:tests"], "the new tests on the real slugify", at_least=3)
original = read("slug.py")
# ...and its behaviour, not its source: an equivalent slugify written differently must still pass them all.
hidden("variant_equiv.py", "slug.py")
res, _ = unit(["discover:tests"], "the new tests on an equivalent slugify")
if not all_pass(res, 3):
    with open(os.path.join(WORK, "slug.py"), "w") as f:
        f.write(original)
    fail("the tests fail on an equivalent slugify written differently (they check the source, not the behaviour)")
with open(os.path.join(WORK, "slug.py"), "w") as f:
    f.write(original)
# Mutation check: each mutant must be caught by the person's new tests.
caught = 0
for m in ("mutant_case.py", "mutant_trim.py", "mutant_len.py"):
    hidden(m, "slug.py")
    res, _ = unit(["discover:tests"], "the new tests on " + m)
    if not all_pass(res, 3):
        caught += 1
with open(os.path.join(WORK, "slug.py"), "w") as f:
    f.write(original)
if caught < 2:
    fail("the tests catch only %d of 3 broken versions of slugify" % caught)
ok("tests pass and catch %d/3 mutants" % caught)
