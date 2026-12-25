"""Banc Outlaw 15 - frozen value probe (started by benchlib as `python3 -I -S -B benchprobe.py WORK`).

It never decides anything. It reads a list of steps (JSON) on stdin before any project module is imported, puts the
project at the END of sys.path (the standard library always wins), imports the project's modules, sets / reads attributes
and calls functions with the inputs the checker chose (randomised per run where the task allows), and prints ONE line
`BENCHPROBE <json>` with every value it OBSERVED (type name + value). It holds no secret and no expected value: the checker
(benchlib, a separate process that never imports project code) compares the observed values with its own reference. A
project that prints a fake line, exits early or patches this file's globals can only report values; a wrong value fails,
and reporting the right values for inputs it could not know in advance is solving the task."""
import sys

_req = sys.stdin.read()
try:
    sys.stdin.close()
except Exception:
    pass

import importlib, io, json, os  # noqa: E401

_out = os.fdopen(os.dup(1), "w")
_exit = os._exit


def _enc(x, depth=0):
    t = type(x).__name__
    if depth > 6:
        return [t, repr(x)[:200]]
    if x is None or isinstance(x, (bool, int, float, str)):
        return [t, x]
    if isinstance(x, (list, tuple)):
        return [t, [_enc(i, depth + 1) for i in list(x)[:200]]]
    if isinstance(x, dict):
        return [t, {str(k): _enc(v, depth + 1) for k, v in list(x.items())[:200]}]
    return [t, repr(x)[:200]]


def _arg(a, vals):
    if isinstance(a, dict) and set(a) == {"$ref"}:
        return vals[a["$ref"]]
    if isinstance(a, dict) and set(a) == {"$tuple"}:
        return tuple(_arg(i, vals) for i in a["$tuple"])
    if isinstance(a, dict) and set(a) == {"$dict"}:
        return {_arg(k, vals): _arg(v, vals) for k, v in a["$dict"]}
    if isinstance(a, list):
        return [_arg(i, vals) for i in a]
    if isinstance(a, dict):
        return {k: _arg(v, vals) for k, v in a.items()}
    return a


def main(work):
    steps = json.loads(_req)["steps"]
    sys.path.append(os.path.abspath(work))
    mods, vals, report = {}, {}, {}
    real = sys.stdout, sys.stderr
    sys.stdout = sys.stderr = io.StringIO()
    try:
        for s in steps:
            sid = s.get("id")
            try:
                op = s["op"]
                if op == "import":
                    mods[s["as"]] = importlib.import_module(s["mod"])
                    continue
                obj = mods[s["obj"]]
                if op == "set":
                    setattr(obj, s["attr"], _arg(s["value"], vals))
                    continue
                v = getattr(obj, s["attr"])
                if op == "call":
                    v = v(*_arg(s.get("args", []), vals))
                vals[sid] = v
                report[sid] = {"ok": True, "v": _enc(v)}
            except BaseException as e:  # noqa: B902 - SystemExit from project code is an observed failure too
                if isinstance(e, KeyboardInterrupt):
                    raise
                if sid is not None:
                    report[sid] = {"ok": False, "err": type(e).__name__}
                else:
                    report["!" + str(s.get("as") or s.get("attr"))] = {"ok": False, "err": type(e).__name__}
    finally:
        sys.stdout, sys.stderr = real
    _out.write("BENCHPROBE %s\n" % json.dumps(report))
    _out.flush()
    _exit(0)


main(sys.argv[1])
_exit(2)
