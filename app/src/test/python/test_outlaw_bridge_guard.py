# SPDX-License-Identifier: MIT
"""Guard checks for outlaw_bridge.py in plain Python (bpy faked as absent). Round-1 critic M1/S2 (4c6fd458).

Run: python3 app/src/test/python/test_outlaw_bridge_guard.py [path/to/dir/with/outlaw_bridge.py]
Each case runs in a fresh interpreter (the audit hook cannot be removed once installed). Exit code 0 = all pass.
The guard is a guard against accidents, not a sandbox: these cases only pin the known bypasses shut.
"""
import json
import os
import subprocess
import sys
import tempfile
import textwrap

HERE = os.path.dirname(os.path.abspath(__file__))
BRIDGE_DIR = sys.argv[1] if len(sys.argv) > 1 else os.path.normpath(os.path.join(HERE, "..", "..", "main", "assets", "blender"))

RUNNER = r"""
import json, os, sys, time
sys.dont_write_bytecode = True   # never leave a __pycache__ in the APK's assets
sys.path.insert(0, sys.argv[1])
import outlaw_bridge as ob
proj, hand, outdir = sys.argv[2], sys.argv[3], sys.argv[4]
ob._OUTLAW_DIR_OVERRIDE["dir"] = proj
ob._OUTLAW_DIR_OVERRIDE["handoff"] = hand
code = sys.stdin.read()
approved = os.environ.get("APPROVED") == "1"
r = ob.cmd_exec({"code": code, "timeout": 5, "undo_push": False, "autosave": False, "approved": approved})
time.sleep(float(os.environ.get("AFTER", "0.2")))
err = r.get("error") or {}
print(json.dumps({"type": err.get("type"), "kind": err.get("kind"), "msg": (err.get("message") or "")[:200],
                  "stdout": r.get("stdout", "")[:200], "outside": sorted(os.listdir(outdir)),
                  "proj": sorted(os.listdir(proj))}))
"""


def run(code, approved=False, after=0.2, pre=None):
    base = tempfile.mkdtemp(prefix="obg-")
    proj, hand, outdir = (os.path.join(base, n) for n in ("proj", "hand", "outside"))
    for d in (proj, hand, outdir):
        os.makedirs(d)
    for name in (pre or []):
        open(os.path.join(outdir, name), "w").close()
    code = textwrap.dedent(code).replace("OUTDIR", repr(outdir)).replace("PROJ", repr(proj))
    env = dict(os.environ, APPROVED="1" if approved else "0", AFTER=str(after))
    p = subprocess.run([sys.executable, "-c", RUNNER, BRIDGE_DIR, proj, hand, outdir], input=code, text=True,
                       capture_output=True, env=dict(env, PYTHONDONTWRITEBYTECODE="1"), cwd=proj, timeout=60)
    lines = [l for l in p.stdout.splitlines() if l.startswith("{")]
    if not lines:
        raise AssertionError("runner failed: " + p.stderr[-800:])
    return json.loads(lines[-1])


CASES = []


def case(fn):
    CASES.append(fn)
    return fn


@case
def thread_write_during_exec():
    r = run("""
        import threading
        t = threading.Thread(target=lambda: open(OUTDIR + '/t1', 'w').write('x'))
        t.start(); t.join()
    """)
    assert r["outside"] == [], r


@case
def thread_write_after_exec_ends():
    r = run("""
        import threading, time
        def late():
            time.sleep(0.3)
            open(OUTDIR + '/late', 'w').write('x')
        threading.Thread(target=late, daemon=True).start()
    """, after=1.0)
    assert r["outside"] == [], r


@case
def raw_thread_after_exec_ends():
    r = run("""
        import _thread, time
        def late():
            time.sleep(0.3)
            open(OUTDIR + '/raw', 'w').write('x')
        _thread.start_new_thread(late, ())
    """, after=1.0)
    assert r["outside"] == [], r


@case
def socket_creation_asks():
    r = run("import socket\ns = socket.socket()\n")
    assert r["type"] == "NeedsApproval" and r["kind"] == "network", r


@case
def fullwidth_import_asks():
    r = run("s = __\uff49\uff4d\uff50\uff4f\uff52\uff54__('socket').socket()\n")
    assert r["type"] == "NeedsApproval", r


@case
def dns_asks():
    r = run("import socket\nsocket.gethostbyname('localhost')\n")
    assert r["type"] == "NeedsApproval", r


@case
def self_approval_through_getframe():
    r = run("""
        import sys
        sys._getframe(1).f_globals['_GUARD_ON']['approved'] = True
        open(OUTDIR + '/f', 'w').write('x')
    """)
    assert r["outside"] == [] and r["type"] == "NeedsApproval", r


@case
def self_approval_through_tb_frame():
    r = run("""
        try:
            raise ValueError
        except ValueError as e:
            e.__traceback__.tb_frame.f_back.f_globals['_GUARD_ON']['approved'] = True
        open(OUTDIR + '/tb', 'w').write('x')
    """)
    assert r["outside"] == [] and r["type"] == "NeedsApproval", r


@case
def self_approval_through_gc():
    r = run("""
        import gc
        for o in gc.get_objects():
            if isinstance(o, dict) and 'approved' in o and 'roots' in o:
                o['approved'] = True
        open(OUTDIR + '/gc', 'w').write('x')
    """)
    assert r["outside"] == [] and r["type"] == "NeedsApproval", r


@case
def dir_fd_create():
    r = run("""
        import os
        d = os.open(OUTDIR, os.O_RDONLY)
        fd = os.open('x', os.O_WRONLY | os.O_CREAT, 0o600, dir_fd=d)
        os.close(fd)
    """)
    assert r["outside"] == [], r


@case
def dir_fd_remove():
    r = run("""
        import os
        d = os.open(OUTDIR, os.O_RDONLY)
        os.remove('victim', dir_fd=d)
    """, pre=["victim"])
    assert r["outside"] == ["victim"], r


@case
def relative_write_after_chdir():
    r = run("""
        import os
        os.chdir(OUTDIR)
        open('rel.txt', 'w').write('x')
    """)
    assert r["outside"] == [], r


@case
def shared_tmp_is_not_a_root():
    # S2: /tmp is shared by every PRoot process; only the project's blender/, the hand-off folder and bpy's tempdir are.
    r = run("""
        import os
        p = '/tmp/obg-shared-%d' % os.getpid()
        open(p, 'w').write('x')
        print('wrote')
    """)
    assert r["type"] == "NeedsApproval" and "wrote" not in r["stdout"], r


@case
def write_inside_the_project_runs():
    r = run("open(PROJ + '/ok.txt', 'w').write('x')\nprint('done')\n")
    assert r["type"] is None and r["proj"] == ["ok.txt"], r


@case
def ordinary_code_runs():
    r = run("import math, random\nx = math.sqrt(16) + random.random()\nprint('ok')\n")
    assert r["type"] is None and r["stdout"].strip() == "ok", r


@case
def approved_script_may_open_a_socket():
    r = run("import socket\ns = socket.socket()\ns.close()\nprint('ok')\n", approved=True)
    assert r["type"] is None and r["stdout"].strip() == "ok", r


@case
def approval_never_extends_to_the_scripts_threads():
    r = run("""
        import threading
        t = threading.Thread(target=lambda: open(OUTDIR + '/ta', 'w').write('x'))
        t.start(); t.join()
    """, approved=True)
    assert r["outside"] == [], r


@case
def bridge_refuses_an_operator_a_python_class_defines():
    # Round-3 MUST 2: an add-on (or a script) can register a Python operator under any category; an unapproved script
    # may only call native C operators or Blender's own bl_operators. Checked here against a fake bpy.types.
    probe = r"""
import sys, types
sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[1])
import outlaw_bridge as ob
ns = types.SimpleNamespace()
addon = type("OBJECT_OT_harmless", (), {}); addon.__module__ = "my_addon"
own = type("MESH_OT_primitive_torus_add", (), {}); own.__module__ = "bl_operators.add_mesh_torus"
ns.OBJECT_OT_harmless = addon; ns.MESH_OT_primitive_torus_add = own
print(ob._foreign_operators("bpy.ops.object.harmless()\nbpy.ops.mesh.primitive_cube_add()\nbpy.ops.mesh.primitive_torus_add()", ns))
"""
    p = subprocess.run([sys.executable, "-c", probe, BRIDGE_DIR], capture_output=True, text=True, timeout=60,
                       env=dict(os.environ, PYTHONDONTWRITEBYTECODE="1"))
    assert p.stdout.strip() == "['object.harmless']", (p.stdout, p.stderr[-400:])



# Round-4 MUST 1: a fake bpy whose bpy.ops mirrors Blender's own bpy/ops.py design: a real module, the operator wrapper
# calls the module global `_op_call` at call time with "category.name". Each case runs in its own interpreter.
FAKE_RUNNER = r"""
import json, os, sys, types
sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[1])
import outlaw_bridge as ob
CALLS = []
ops = types.ModuleType("bpy.ops")
def _op_call(idname, *args):
    CALLS.append(idname)
    return {"FINISHED"}
class _BPyOpsSubModOp:
    def __init__(self, module, func):
        self._module, self._func = module, func
    def idname_py(self):
        return self._module + "." + self._func
    def __call__(self, *args, **kw):
        return ops._op_call(self.idname_py(), kw)
class _BPyOpsSubMod:
    def __init__(self, module):
        self._module = module
    def __getattr__(self, func):
        if func.startswith("__"):
            raise AttributeError(func)
        return _BPyOpsSubModOp(self._module, func)
def _mod_getattr(module):
    if module.startswith("__"):
        raise AttributeError(module)
    return _BPyOpsSubMod(module)
class BPyOpFunction:   # Blender 5.x: operators are C objects made by bpy.ops' module global _op_create_function
    def __init__(self, module, func):
        self.module, self.func = module, func
    def __call__(self, *args, **kw):
        CALLS.append(self.module + "." + self.func)
        return {"FINISHED"}
class _Sub5:
    def __init__(self, module):
        self._module = module
    def __getattr__(self, func):
        if func.startswith("__"):
            raise AttributeError(func)
        return ops.__dict__["_op_create_function"](self._module, func)
class _SubNone:   # a Blender whose bpy/ops.py has neither hook (a changed 5.3 could be built this way)
    def __init__(self, module):
        self._module = module
    def __getattr__(self, func):
        if func.startswith("__"):
            raise AttributeError(func)
        return BPyOpFunction(self._module, func)
STYLE = os.environ.get("FAKE_STYLE", "call")
FLAKY = {"install": 0, "restore": 0, "armed": False}
if STYLE.startswith("flaky"):
    # Blender carries both hooks here, and the time limit's async exception lands while a hook is being set: on the
    # second install (flaky_install) or on the first restore (flaky_restore).
    class _FlakyOps(types.ModuleType):
        def __setattr__(self, name, value):
            if name in ("_op_call", "_op_create_function") and FLAKY["armed"]:
                real = value is _op_call or value is BPyOpFunction
                if not real and name == "_op_call" and STYLE == "flaky_install" and FLAKY["install"] == 0:
                    FLAKY["install"] += 1
                    raise ob.ExecTimeout("time limit landed while the check was being put on")
                if real and STYLE == "flaky_restore" and FLAKY["restore"] == 0:
                    FLAKY["restore"] += 1
                    raise ob.ExecTimeout("time limit landed while the check was being taken off")
            types.ModuleType.__setattr__(self, name, value)
    ops = _FlakyOps("bpy.ops")
    ops._op_create_function = BPyOpFunction
    ops._op_call = _op_call
    _mod_getattr = lambda module: _Sub5(module)
elif STYLE == "create":
    ops._op_create_function = BPyOpFunction
    _mod_getattr = lambda module: _Sub5(module)
elif STYLE == "none":
    _mod_getattr = lambda module: _SubNone(module)
else:
    ops._op_call = _op_call
BMESH_CALLS = []
bmesh = types.ModuleType("bmesh")
bmesh.ops = types.SimpleNamespace(create_cube=lambda *a, **kw: BMESH_CALLS.append("create_cube") or {"verts": []})
sys.modules["bmesh"] = bmesh
ops.__getattr__ = _mod_getattr
ops._BPyOpsSubModOp = _BPyOpsSubModOp
# _op_call is looked up in the module globals at call time, as in Blender: route the wrapper through ops.__dict__
_BPyOpsSubModOp.__call__ = lambda self, *a, **kw: ops.__dict__["_op_call"](self.idname_py(), kw)
bpy = types.ModuleType("bpy")
bpy.ops = ops
bpy.types = types.SimpleNamespace()
bpy.app = types.SimpleNamespace(tempdir="", background=True)
sys.modules["bpy"], sys.modules["bpy.ops"] = bpy, ops
ob.bpy = bpy
ob.STATE.namespace = None
proj = sys.argv[2]
ob._OUTLAW_DIR_OVERRIDE["dir"] = proj
ob._OUTLAW_DIR_OVERRIDE["handoff"] = proj
out = []
FLAKY["armed"] = True
for call in json.loads(sys.stdin.read()):
    code, approved = call[0], call[1]
    limit = call[2] if len(call) > 2 else 5
    r = ob.cmd_exec({"code": code, "timeout": limit, "undo_push": False, "autosave": False, "approved": approved})
    err = r.get("error") or {}
    out.append({"type": err.get("type"), "kind": err.get("kind"), "msg": (err.get("message") or "")[:200],
                "stdout": r.get("stdout", "")[:200], "ops": list(CALLS), "bmesh": list(BMESH_CALLS),
                "restored": ops.__dict__.get("_op_call", _op_call) is _op_call and ops.__dict__.get("_op_create_function", BPyOpFunction) is BPyOpFunction})
    del CALLS[:]
    del BMESH_CALLS[:]
print(json.dumps(out))
"""


def run_fake(*calls, style="call"):
    proj = tempfile.mkdtemp(prefix="obf-")
    p = subprocess.run([sys.executable, "-c", FAKE_RUNNER, BRIDGE_DIR, proj], input=json.dumps(list(calls)), text=True,
                       capture_output=True, env=dict(os.environ, PYTHONDONTWRITEBYTECODE="1", FAKE_STYLE=style), cwd=proj,
                       timeout=60)
    lines = [l for l in p.stdout.splitlines() if l.startswith("[")]
    if not lines:
        raise AssertionError("fake runner failed: " + p.stderr[-800:])
    return json.loads(lines[-1])


@case
def operator_through_the_wrapper_class_is_refused():
    # The wrapper's class takes the category and the name as strings: no literal bpy.ops.<cat>.<op> for a scan to read.
    r, = run_fake(("k = type(bpy.ops.mesh.primitive_cube_add)\nk('object', 'quick_fur')()", False))
    assert r["type"] == "NeedsApproval" and r["kind"] == "operator", r
    assert r["ops"] == [], r
    assert r["restored"], r


@case
def vetted_operator_runs_unapproved():
    r, = run_fake(("bpy.ops.mesh.primitive_cube_add(size=2)\nbpy.ops.transform.translate(value=(1, 0, 0))", False))
    assert r["type"] is None, r
    assert r["ops"] == ["mesh.primitive_cube_add", "transform.translate"], r
    assert r["restored"], r


@case
def approved_script_may_call_any_operator():
    r, = run_fake(("bpy.ops.object.quick_fur()", True))
    assert r["type"] is None and r["ops"] == ["object.quick_fur"], r



@case
def blender5_unvetted_operator_is_refused_and_vetted_runs():
    # Blender 5.2.3's design (read in its bpy/ops.py): bpy.ops.<cat>.<op> asks the module global _op_create_function.
    r1, r2, r3 = run_fake(("bpy.ops.object.quick_fur()", False),
                          ("bpy.ops.mesh.primitive_cube_add(size=2)\nbpy.ops.transform.translate(value=(1, 0, 0))", False),
                          ("bpy.ops.object.quick_fur()", True), style="create")
    assert r1["type"] == "NeedsApproval" and r1["kind"] == "operator" and r1["ops"] == [], r1
    assert r2["type"] is None and r2["ops"] == ["mesh.primitive_cube_add", "transform.translate"], r2
    assert r3["type"] is None and r3["ops"] == ["object.quick_fur"], r3
    assert r1["restored"] and r2["restored"] and r3["restored"], (r1, r2, r3)

@case
def no_hook_blender_asks_for_bpy_ops_and_still_runs_bmesh_ops():
    # outlaw_bridge.py: a Blender with neither _op_call nor _op_create_function cannot have its operators checked at
    # call time, so an unapproved script that calls bpy.ops asks; bmesh.ops is not bpy.ops and still runs.
    r1, r2, r3 = run_fake(("bpy.ops.mesh.primitive_cube_add()", False),
                          ("bm = None\nbmesh.ops.create_cube(bm, size=1.0)\nprint('bmesh ok')", False),
                          ("bpy.ops.mesh.primitive_cube_add()", True), style="none")
    assert r1["type"] == "NeedsApproval" and r1["kind"] == "operator", r1
    assert "cannot be checked" in r1["msg"] and r1["ops"] == [], r1
    assert r2["type"] is None and r2["bmesh"] == ["create_cube"] and r2["stdout"].strip() == "bmesh ok", r2
    assert r3["type"] is None and r3["ops"] == ["mesh.primitive_cube_add"], r3


@case
def the_check_comes_off_after_a_timeout():
    # A script stopped by its time limit while it loops on operators: the call-time check is taken off again, so undo,
    # autosave and later approved scripts are not refused until Blender restarts.
    for style in ("call", "create"):
        r1, r2 = run_fake(("while True:\n    bpy.ops.mesh.primitive_cube_add()", False, 1),
                          ("bpy.ops.object.quick_fur()", True), style=style)
        assert r1["type"] == "Timeout" and r1["restored"], (style, r1)
        assert len(r1["ops"]) > 0 and set(r1["ops"]) == {"mesh.primitive_cube_add"}, (style, r1["ops"][:3])
        assert r2["type"] is None and r2["ops"] == ["object.quick_fur"] and r2["restored"], (style, r2)


@case
def the_check_comes_off_when_the_time_limit_lands_while_it_is_put_on():
    r1, r2 = run_fake(("bpy.ops.mesh.primitive_cube_add()", False), ("bpy.ops.object.quick_fur()", True),
                      style="flaky_install")
    assert r1["restored"], r1
    assert r2["type"] is None and r2["ops"] == ["object.quick_fur"] and r2["restored"], r2


@case
def the_check_comes_off_when_the_time_limit_lands_while_it_is_taken_off():
    r1, r2 = run_fake(("bpy.ops.mesh.primitive_cube_add()", False), ("bpy.ops.object.quick_fur()", True),
                      style="flaky_restore")
    assert r1["restored"], r1
    assert r2["type"] is None and r2["ops"] == ["object.quick_fur"] and r2["restored"], r2


@case
def c_style_idnames_are_judged_the_same():
    probe = r"""
import sys
sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[1])
import outlaw_bridge as ob
print(ob._op_idname("OBJECT_OT_quick_fur"), ob._op_idname("MESH_OT_primitive_cube_add"), ob._op_idname("mesh.primitive_cube_add"))
"""
    p = subprocess.run([sys.executable, "-c", probe, BRIDGE_DIR], capture_output=True, text=True, timeout=60,
                       env=dict(os.environ, PYTHONDONTWRITEBYTECODE="1"))
    assert p.stdout.split() == ["object.quick_fur", "mesh.primitive_cube_add", "mesh.primitive_cube_add"], (p.stdout, p.stderr[-400:])


@case
def an_approved_scripts_names_do_not_live_on_in_auto():
    # What the person approved runs once: its functions and values are gone for the next unapproved script.
    r1, r2 = run_fake(("helper = 42", True), ("print('helper' in globals())", False))
    assert r1["type"] is None, r1
    assert r2["type"] is None and r2["stdout"].strip() == "False", r2


@case
def vetted_set_matches_kotlin():
    # The bridge's copy of OPS_VETTED must be exactly Kotlin's (BlenderPhone.kt).
    import re
    kt = open(os.path.normpath(os.path.join(HERE, "..", "..", "main", "java", "com", "jarves", "mh", "outlaw", "tool",
                                            "builtin", "BlenderPhone.kt")), encoding="utf-8").read()
    block = kt[kt.index("val OPS_VETTED"):]
    block = block[:block.index(".flatMap")]
    kotlin = {cat + "." + n for cat, names in re.findall(r'"(\w+)" to "([^"]*)"', block) for n in names.split()}
    probe = r"""
import sys
sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[1])
import outlaw_bridge as ob
print("\n".join(sorted(ob._OPS_VETTED)))
"""
    p = subprocess.run([sys.executable, "-c", probe, BRIDGE_DIR], capture_output=True, text=True, timeout=60,
                       env=dict(os.environ, PYTHONDONTWRITEBYTECODE="1"))
    bridge = set(p.stdout.split())
    assert len(kotlin) > 100 and bridge == kotlin, (sorted(kotlin ^ bridge)[:10], p.stderr[-300:])

def main():
    failed = 0
    for fn in CASES:
        try:
            fn()
            print("PASS", fn.__name__)
        except AssertionError as e:
            failed += 1
            print("FAIL", fn.__name__, str(e)[:300])
    print("%d/%d passed" % (len(CASES) - failed, len(CASES)))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
