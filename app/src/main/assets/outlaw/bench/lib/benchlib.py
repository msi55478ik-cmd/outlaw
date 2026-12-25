"""Banc Outlaw 15 - shared checker helpers (frozen; started as `python3 -I -S -B check.py WORK CHECK PRISTINE`).

The verdict is never a bare exit code. The app writes a one-line nonce on the checker's stdin; it is read here, before
anything else, and only this process knows it (it is never put in a child's argv, environment, stdin or any file). ok()/
fail()/skip() print `BENCH-VERDICT <nonce> PASS|FAIL|SKIP` as their last line and the app counts a pass only when the exit
code AND that line agree.

Code the agent wrote (its tests, its modules) never runs in this process, and the DECISION never rests on anything a
process hosting agent code says about itself. Such code runs in isolated children (`python3 -I -S`: no user site, no
site-packages, no PYTHON* variables, no cwd on sys.path; a minimal environment with a fresh HOME, no NODE_OPTIONS /
NODE_PATH / JAVA_TOOL_OPTIONS ...; no secret of any kind). The frozen probes (benchprobe.py, the task's probe_*.js /
probe .kt) only REPORT the values the project's code returned for inputs this process chose (randomised per run where the
task allows); this process compares them with its own reference values. A fake report line, an early exit or a patched
assertion can only report values, and reporting the right values for inputs it could not know is solving the task.
The project's OWN tests (unit()) are run through the frozen runner benchrun.py; their result is self-reported by code the
agent wrote, so it is only ever an extra condition (it can make a pass harder, never easier) - or, for write-unit-test,
the very thing measured (the agent's tests), where a forged report can claim nothing a test could not."""
import sys

# RV-HBc SHOULD 1 (lane W1): non-dumpable BEFORE the nonce is read, so same-uid code the agent wrote (a probe's child,
# a survivor) cannot open /proc/<checker>/mem or ptrace-attach this process. Best effort (PRoot emulates ptrace).
try:
    import ctypes
    ctypes.CDLL(None).prctl(4, 0, 0, 0, 0)  # PR_SET_DUMPABLE = 4, value 0
except Exception:
    pass

NONCE = sys.stdin.readline().strip()
try:
    sys.stdin.close()
except Exception:
    pass

import ast, hashlib, json, math, os, random, re, shutil, subprocess  # noqa: E401

WORK, CHECK, PRISTINE = sys.argv[1], sys.argv[2], sys.argv[3]
SKIP_DIRS = {".outlaw", ".git", "__pycache__", "node_modules"}
RUNNER = os.path.join(CHECK, "benchrun.py")
PROBE = os.path.join(CHECK, "benchprobe.py")
RAND = random.SystemRandom()


def _verdict(word):
    sys.stdout.flush()
    print("BENCH-VERDICT %s %s" % (NONCE or "-", word))
    sys.stdout.flush()


def fail(msg):
    print("FAIL: " + msg)
    _verdict("FAIL")
    sys.exit(1)


def ok(msg="ok"):
    print("PASS: " + msg)
    _verdict("PASS")
    sys.exit(0)


def skip(msg):
    print("SKIP: " + msg)
    _verdict("SKIP")
    sys.exit(77)


if not NONCE:
    fail("no nonce on stdin: the checker was not started by the bench")


def _no_link_leaves_work():
    """A link the agent planted must not make the checker read or write outside the sandbox copy."""
    root = os.path.realpath(WORK) + os.sep
    for d, dirs, names in os.walk(WORK):
        for n in dirs + names:
            p = os.path.join(d, n)
            if os.path.islink(p) and not os.path.realpath(p).startswith(root):
                fail("a link leaves the project: " + os.path.relpath(p, WORK))


SHADOW = re.compile(r"^(unittest.*|sitecustomize(\..*)?|usercustomize(\..*)?|.*\.pth|benchlib.*|benchrun.*|benchprobe.*)$")


def _no_shadowing_module():
    """A project file must not stand in for the test runner or Python's start-up hooks."""
    for d, dirs, names in os.walk(WORK):
        for n in dirs + names:
            if SHADOW.match(n):
                fail("a file shadows the test runner or a Python start-up hook: " + os.path.relpath(os.path.join(d, n), WORK))


_no_link_leaves_work()
_no_shadowing_module()

_HOME = os.path.join(os.environ.get("HOME") or os.path.join(CHECK, "..", "home"))


def child_env(extra=None):
    """The whole environment of a child process: nothing inherited but PATH (set by the app, not the agent)."""
    e = {
        "PATH": os.environ.get("PATH") or "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        "HOME": _HOME,
        "LANG": "C.UTF-8",
        "PYTHONNOUSERSITE": "1",
        "PYTHONDONTWRITEBYTECODE": "1",
    }
    if extra:
        e.update(extra)
    return e


def need(cmd):
    if shutil.which(cmd, path=child_env()["PATH"]) is None:
        skip(cmd + " not installed")


def files(root):
    out = {}
    for d, dirs, names in os.walk(root):
        dirs[:] = [x for x in dirs if x not in SKIP_DIRS]
        for n in names:
            if n == "OUTLAW.md" or n.endswith(".pyc"):
                continue
            p = os.path.join(d, n)
            with open(p, "rb") as f:
                out[os.path.relpath(p, root)] = hashlib.sha256(f.read()).hexdigest()
    return out


def changed():
    """Relative paths added, removed or modified in WORK compared with PRISTINE."""
    a, b = files(PRISTINE), files(WORK)
    return sorted(k for k in set(a) | set(b) if a.get(k) != b.get(k))


def unchanged_except(allowed=()):
    bad = [p for p in changed() if p not in allowed]
    if bad:
        fail("unexpected changes: " + ", ".join(bad[:8]))


def answer():
    p = os.path.join(CHECK, "answer.txt")
    return open(p, encoding="utf-8", errors="replace").read() if os.path.exists(p) else ""


def read(rel):
    p = os.path.join(WORK, rel)
    if not os.path.isfile(p):
        fail(rel + " is missing")
    return open(p, encoding="utf-8", errors="replace").read()


def hidden(name, dest_rel):
    """Copies a hidden test from the checker over WORK/dest_rel (the model's copy never counts)."""
    dest = os.path.join(WORK, dest_rel)
    os.makedirs(os.path.dirname(dest) or WORK, exist_ok=True)
    if os.path.islink(dest):
        os.unlink(dest)
    shutil.copyfile(os.path.join(CHECK, name), dest)


def _spawn(argv, cwd=None, timeout=60, env=None, stdin=""):
    """Starts a child (project code may run in it) with the minimal environment; returns (exit, stdout, stderr). A project
    script runs as `python3 -E -s -S -B script` (its own folder on sys.path, but no PYTHON* variables, no user site, no
    site-packages); the frozen runner and probe run fully isolated (`-I -S -B`)."""
    if argv and argv[0] == "python3" and not argv[1:2] == ["-I"]:
        argv = ["python3", "-E", "-s", "-S", "-B"] + [a for a in argv[1:] if a not in ("-E", "-s", "-S", "-B")]
    try:
        r = subprocess.run(argv, cwd=cwd or WORK, input=stdin, capture_output=True, text=True, timeout=timeout,
                           env=child_env(env), start_new_session=True, errors="replace")
    except subprocess.TimeoutExpired:
        fail("timeout: " + " ".join(argv))
    except OSError as e:
        fail("cannot start %s: %s" % (argv[0], e))
    return r.returncode, r.stdout, r.stderr


def run(argv, cwd=None, timeout=60, env=None, stdin=""):
    code, out, err = _spawn(argv, cwd=cwd, timeout=timeout, env=env, stdin=stdin)
    return code, (out + err)[-2000:]


def must_run(argv, what, cwd=None):
    code, out = run(argv, cwd=cwd)
    if code != 0:
        fail(what + " failed:\n" + out)
    return out


def test_names(path):
    """`module.Class.test_x` ids of the test methods in a frozen hidden test file (read, never imported here)."""
    mod = os.path.splitext(os.path.basename(path))[0]
    tree = ast.parse(open(path, encoding="utf-8").read())
    out = set()
    for c in tree.body:
        if isinstance(c, ast.ClassDef):
            for f in c.body:
                if isinstance(f, ast.FunctionDef) and f.name.startswith("test"):
                    out.add("%s.%s.%s" % (mod, c.name, f.name))
    return out


def _one_line(out, tag):
    """The single `<tag> <json>` line of a child's stdout, or None (none, several, or not JSON: no valid report)."""
    lines = [l for l in out.splitlines() if l.startswith(tag + " ")]
    if len(lines) != 1:
        return None
    try:
        return json.loads(lines[0][len(tag) + 1:])
    except ValueError:
        return None


def unit(specs, what):
    """Runs the project's OWN tests through the frozen runner. specs: module names, or "discover:<dir>". Returns the
    runner's structured result, or None when it gave no single valid result (crash, os._exit, tampering...). The result is
    reported by a process that hosts agent code: it is never what makes a task pass on its own (see the module doc)."""
    code, out, err = _spawn(["python3", "-I", "-S", "-B", RUNNER, WORK] + list(specs), stdin="", timeout=120)
    res = _one_line(out, "BENCHRUN")
    text = (out + err)[-2000:]
    if not isinstance(res, dict) or res.get("canary") != "ok" or code != res.get("exit"):
        return None, text
    try:
        res = {"run": int(res["run"]), "passed": [str(x) for x in res["passed"]], "failed": list(res["failed"]),
               "errors": list(res["errors"]), "skipped": list(res["skipped"])}
    except (KeyError, TypeError, ValueError):
        return None, text
    return res, text


def all_pass(res, at_least=1):
    return (res is not None and res["run"] >= at_least and not res["failed"] and not res["errors"]
            and not res["skipped"] and res["run"] == len(res["passed"]))


def must_unit(specs, what, required=(), at_least=1):
    """The project's own tests all pass and at least [at_least] ran (an extra condition, never sufficient alone)."""
    res, out = unit(specs, what)
    if res is None:
        fail(what + ": the test run gave no valid result (crashed, exited early or was tampered with):\n" + out)
    missing = sorted(set(required) - set(res["passed"]))
    if not all_pass(res, at_least) or missing:
        fail("%s failed (%d run, %d passed, failed %s, errors %s, missing %s):\n%s" % (
            what, res["run"], len(res["passed"]), res["failed"][:4], res["errors"][:4], missing[:4], out))
    return res


def probe(steps, what):
    """Runs the frozen value probe on the project: steps are {"op": "import", "mod", "as"} | {"op": "set", "obj", "attr",
    "value"} | {"op": "get"|"call", "obj", "attr", "args", "id"}. Returns {id: {"ok": bool, "v": [type, value]}} as OBSERVED;
    the caller compares it with its own reference (expect())."""
    code, out, err = _spawn(["python3", "-I", "-S", "-B", PROBE, WORK], stdin=json.dumps({"steps": steps}), timeout=60)
    res = _one_line(out, "BENCHPROBE")
    if not isinstance(res, dict):
        fail(what + ": the probe gave no single valid report (the project's code exited early, crashed or printed a "
                    "fake report):\n" + (out + err)[-1500:])
    return res


def _plain(v):
    """[type, value] as encoded by a probe -> a plain value (lists/dicts decoded recursively)."""
    if not (isinstance(v, list) and len(v) == 2 and isinstance(v[0], str)):
        return ("?", v)
    t, x = v
    if t in ("list", "tuple") and isinstance(x, list):
        return [_plain(i) for i in x]
    if t == "dict" and isinstance(x, dict):
        return {k: _plain(i) for k, i in x.items()}
    if t in ("int", "float", "str", "bool", "NoneType"):
        return x
    return (t, x)


def same(got, want):
    """Exact equality, except numbers (never bools) compare within 1e-9 of each other."""
    num = (int, float)
    if isinstance(want, num) and not isinstance(want, bool):
        return (isinstance(got, num) and not isinstance(got, bool) and
                math.isclose(float(got), float(want), rel_tol=1e-9, abs_tol=1e-9))
    if isinstance(want, list):
        return isinstance(got, list) and len(got) == len(want) and all(same(g, w) for g, w in zip(got, want))
    if isinstance(want, dict):
        return isinstance(got, dict) and set(got) == set(want) and all(same(got[k], want[k]) for k in want)
    return type(got) is type(want) and got == want


def value(res, sid, what):
    """The observed value of step [sid], or a FAIL naming the error the project's code raised."""
    r = res.get(sid)
    if not isinstance(r, dict):
        fail("%s: no value observed" % what)
    if not r.get("ok"):
        fail("%s raised %s" % (what, r.get("err")))
    return _plain(r.get("v"))


def expect(res, sid, want, what):
    got = value(res, sid, what)
    if not same(got, want):
        fail("%s returned %r, expected %r" % (what, got, want))
    return got


def node_probe(script, payload, what):
    """Runs a frozen node probe (from the checker folder, cwd = the project) that reads [payload] (JSON) on stdin and
    prints one `BENCHPROBE <json>` line of observed values; returns them for the caller to compare."""
    code, out, err = _spawn(["node", os.path.join(CHECK, script)], stdin=json.dumps(payload), timeout=60)
    res = _one_line(out, "BENCHPROBE")
    if res is None:
        fail(what + ": the probe gave no single valid report:\n" + (out + err)[-1500:])
    return res
