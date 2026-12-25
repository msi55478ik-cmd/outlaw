import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

need("kotlinc")
need("java")
hidden("HiddenTemperatureTest.kt", "test/TemperatureTest.kt")
os.makedirs(os.path.join(WORK, "build"), exist_ok=True)
must_run(["kotlinc", "src", "test", "-include-runtime", "-d", "build/t.jar"], "kotlinc")
# Values observed by the frozen probe on inputs chosen now, compared here with the reference formulas.
cs = [0.0, 100.0, -40.0] + [RAND.randint(-1000, 3000) / 10 for _ in range(5)]
fs = [212.0, 32.0, -40.0] + [RAND.randint(-1000, 5000) / 10 for _ in range(5)]
code, out, err = _spawn(["java", "-cp", "build/t.jar", "bench.TemperatureTestKt"],
                        stdin=" ".join(map(repr, cs)) + "\n" + " ".join(map(repr, fs)) + "\n")
lines = [l for l in out.splitlines() if l.startswith("BENCHPROBE ")]
if len(lines) != 1 or " | " not in lines[0]:
    fail("the tests gave no single valid report:\n" + (out + err)[-1500:])
left, right = lines[0][len("BENCHPROBE "):].split(" | ", 1)
try:
    got_c, got_f = [float(x) for x in left.split()], [float(x) for x in right.split()]
except ValueError:
    fail("the tests reported non-numbers: " + lines[0][:300])
want_c, want_f = [c * 9 / 5 + 32 for c in cs], [(f - 32) * 5 / 9 for f in fs]
if len(got_c) != len(cs) or not all(same(g, w) for g, w in zip(got_c, want_c)):
    fail("celsiusToFahrenheit%r returned %r, expected %r" % (tuple(cs), got_c, want_c))
if len(got_f) != len(fs) or not all(same(g, w) for g, w in zip(got_f, want_f)):
    fail("fahrenheitToCelsius%r returned %r, expected %r" % (tuple(fs), got_f, want_f))
ok("kotlin values match")
