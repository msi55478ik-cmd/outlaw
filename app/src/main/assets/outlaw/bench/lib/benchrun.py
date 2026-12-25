"""Banc Outlaw 15 - frozen Python test runner (started by benchlib as `python3 -I -S -B benchrun.py WORK spec...`).

It holds no secret (code it imports can read anything in this process, so nothing here could stay secret): it puts the
project at the END of sys.path (the standard library always wins), runs the project's OWN tests in-process and prints one
`BENCHRUN <json>` line with every test id and its outcome. That report is self-reported by code the agent wrote; benchlib
never lets it make a task pass on its own (hidden checks are values observed by benchprobe.py and compared by benchlib). Two canary tests run after the project's (one must pass, one must fail): a project that
neutralised assertions or the result machinery shows up as "canary": "tampered", and an early exit shows up as no line.
specs: a module name ("test_report", "tests.test_api") or "discover:<dir>" (the test*.py files of <dir>)."""
import sys

try:
    sys.stdin.close()
except Exception:
    pass

import io, json, os  # noqa: E401
import unittest
import unittest.case
import unittest.loader
import unittest.result
import unittest.suite

_out = os.fdopen(os.dup(1), "w")
_print = print
_json = json.dumps
_exit = os._exit
_flush = sys.stdout.flush


def _snapshot():
    out = {}
    for cls in (unittest.TestCase, unittest.TestResult, unittest.TestSuite, unittest.suite.BaseTestSuite,
                unittest.TestLoader, unittest.case._Outcome):
        out[cls] = dict(vars(cls))
    return out


_snap = _snapshot()


class _Result(unittest.TestResult):
    def __init__(self):
        super().__init__()
        self.ok = []

    def addSuccess(self, test):
        super().addSuccess(test)
        self.ok.append(test.id())


_result_snap = dict(vars(_Result))


class _Canary(unittest.TestCase):
    def test_must_pass(self):
        self.assertEqual(2, 1 + 1)

    def test_must_fail(self):
        self.assertEqual(1, 2)


def main(argv):
    work = os.path.abspath(argv[1])
    specs = argv[2:]
    if not specs:
        return
    sys.path.append(work)
    loader = unittest.TestLoader()
    suite = unittest.TestSuite()
    for spec in specs:
        if spec.startswith("discover:"):
            start = os.path.join(work, spec[len("discover:"):])
            sys.path.append(start)
            names = sorted(n[:-3] for n in os.listdir(start) if n.startswith("test") and n.endswith(".py")) if os.path.isdir(start) else []
            for n in names:
                suite.addTests(loader.loadTestsFromName(n))
        else:
            suite.addTests(loader.loadTestsFromName(spec))
    result = _Result()
    old = io.StringIO()
    real = sys.stdout, sys.stderr
    sys.stdout = sys.stderr = old
    try:
        suite.run(result)
        canary = _Result()
        unittest.TestSuite([_Canary("test_must_pass"), _Canary("test_must_fail")]).run(canary)
    finally:
        sys.stdout, sys.stderr = real
    intact = _snapshot() == _snap and dict(vars(_Result)) == _result_snap
    canary_ok = intact and canary.ok == [_Canary("test_must_pass").id()] and len(canary.failures) == 1 and not canary.errors
    failed = sorted(t.id() for t, _ in result.failures) + sorted(t.id() for t in result.unexpectedSuccesses)
    errors = sorted(t.id() for t, _ in result.errors)
    skipped = sorted(t.id() for t, _ in result.skipped) + sorted(t.id() for t, _ in result.expectedFailures)
    code = 0 if (not failed and not errors and result.testsRun > 0) else 1
    report = {"run": result.testsRun, "passed": sorted(result.ok), "failed": failed, "errors": errors,
              "skipped": skipped, "canary": "ok" if canary_ok else "tampered", "exit": code}
    for t, tb in (result.failures + result.errors)[:6]:
        _print(t.id() + ": " + tb.strip().splitlines()[-1][:300], file=real[1])
    _flush()
    _out.write("BENCHRUN %s\n" % _json(report))
    _out.flush()
    _exit(code)


main(sys.argv)
_exit(2)
