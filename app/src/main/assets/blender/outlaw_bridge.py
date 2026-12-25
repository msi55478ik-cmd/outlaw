# SPDX-License-Identifier: MIT
# Outlaw Bridge — lets the Outlaw app on the same phone drive this Blender over 127.0.0.1.
# Copyright (c) 2026 Outlaw contributors. MIT licence (see the end of this file).
# Our own code. The idea (an add-on running a local socket server inside Blender that an agent sends
# commands to) comes from blender-mcp (MIT, Siddharth Ahuja); no blender-mcp code is copied.
"""Outlaw Bridge.

Protocol: one JSON object per line, UTF-8, over TCP on 127.0.0.1:<port> (default 9876).
Request : {"id": 1, "token": "123456", "cmd": "ping", "params": {}}
Response: {"id": 1, "ok": true, "result": {...}}  or  {"id": 1, "ok": false, "error": "<code>", "message": "..."}

Commands: ping, scene_info, exec, render_preview, save_blend, undo_push, load_autosave, export_gltf, quit (server mode).
After each successful exec a copy is saved to <user datafiles>/outlaw/outlaw_autosave.blend (crash safety).
Every request must carry the 6-digit pairing code shown in the N panel « Outlaw » (constant-time compare).
Two ways to run it:
- an add-on in a Blender with its UI (the N panel: Start/Stop, port, pairing code; bpy work via bpy.app.timers);
- Outlaw's own headless Blender: `blender -b --python outlaw_bridge.py -- --outlaw-server --port P --token-file F
  --project-dir D` (no UI; the token comes from Outlaw; renders fall back to Cycles CPU without OpenGL).
After MAX_BAD_TOKENS wrong codes the server stops and a new code is drawn (brute force is useless). The count is
not reset by a good request (a reset would give a guesser 10 more tries per good request); the price is that any app
on the phone can make the panel draw a new code (Blender app mode only).

Security, honestly: `exec` runs Python with Blender's own rights. In Outlaw's own Blender that means Outlaw's rights
inside Outlaw's Linux: it can read what Outlaw can read (the project, /root, the agents' logins); READS are never
guarded here (bpy loads files at C level). This is NOT a
sandbox. The audit hook below is a guard against accidents, not a wall: while a script runs, and afterwards on every
thread the script may have started, it refuses network, subprocesses, native code, frame/gc introspection, and file
changes outside the project's blender/ folder, the hand-off folder and Blender's temp folder, unless Outlaw sends
"approved": true. A determined script can switch it off (Python can reach this module's state in ways no audit event
reports) and C-level bpy operators write files without any audit event. The real gate is in Outlaw: a script that is
not plain bpy / bmesh / mathutils work is shown to the person in full and runs only after their yes, and only that
yes makes Outlaw send "approved".
"""

bl_info = {
    "name": "Outlaw Bridge",
    "author": "Outlaw",
    "version": (1, 0, 0),
    "blender": (4, 0, 0),
    "location": "3D View > Sidebar (N) > Outlaw",
    "description": "Lets the Outlaw app on this phone drive Blender over 127.0.0.1 with a pairing code",
    "category": "System",
    "doc_url": "",
}

import base64
import contextlib
import hmac
import io
import json
import os
import queue
import re
import secrets
import socket
import sys
import tempfile
import threading
import time
import traceback

try:  # Blender only; the module still imports in plain Python for tests (bpy faked there).
    import bpy
except ImportError:  # pragma: no cover
    bpy = None

ADDON_VERSION = "1.0.0"
PROTOCOL = 1
HOST = "127.0.0.1"          # loopback ONLY, never 0.0.0.0
DEFAULT_PORT = 9876
MAX_LINE = 1024 * 1024        # 1 MB per request line
MAX_CONNECTIONS = 4
IDLE_TIMEOUT = 120.0          # s without a request -> connection closed
MAX_BAD_TOKENS = 10           # then stop + new code
BAD_TOKEN_DELAY = 1.0         # s, slows any guessing
EXEC_DEFAULT_TIMEOUT = 30.0
EXEC_MAX_TIMEOUT = 120.0
RENDER_TIMEOUT = 180.0
OUTPUT_CAP = 64 * 1024        # chars of stdout/stderr returned
PNG_CAP = 3 * 1024 * 1024     # raw PNG bytes returned
PREVIEW_DEFAULT = 480        # small by default: the phone's Blender can crash under load
PREVIEW_MIN, PREVIEW_MAX = 64, 1024
TIMER_INTERVAL = 0.05


# --------------------------------------------------------------------------------------------- state

class _State:
    def __init__(self):
        self.lock = threading.Lock()
        self.server = None
        self.code = None
        self.port = DEFAULT_PORT
        self.status = "stopped"      # stopped | listening | error
        self.message = ""
        self.bad_tokens = 0
        self.requests = 0
        self.last_client = ""
        self.namespace = None        # persistent exec namespace


STATE = _State()
# Server mode (blender -b … --python outlaw_bridge.py -- --outlaw-server …): no UI, no timers, Outlaw's token.
SERVER = {"on": False, "running": False, "last_request": 0.0, "gl": True}
_JOBS = queue.Queue()
_MAIN_THREAD = threading.main_thread().ident
_GUARD = threading.local()
_GUARD_ON = {"on": False, "roots": (), "approved": False, "armed": False}


def _log(msg):
    # Never logs a code or a script.
    print("[Outlaw Bridge] " + msg)


# ----------------------------------------------------------------------------------- pairing code

def _config_path():
    base = None
    if bpy is not None:
        try:
            base = bpy.utils.user_resource("CONFIG", create=True)
        except Exception:
            base = None
    if not base:
        base = os.path.join(tempfile.gettempdir(), "outlaw_bridge")
    os.makedirs(base, exist_ok=True)
    return os.path.join(base, "outlaw_bridge.json")


def _new_code():
    return "%06d" % secrets.randbelow(1000000)


def load_code(path=None):
    """The pairing code, stable across Blender restarts until « Nouveau code »."""
    path = path or _config_path()
    try:
        with open(path, "r", encoding="utf-8") as f:
            code = str(json.load(f).get("code", ""))
        if len(code) == 6 and code.isdigit():
            return code
    except Exception:
        pass
    return rotate_code(path)


def rotate_code(path=None):
    path = path or _config_path()
    code = _new_code()
    try:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump({"code": code}, f)
    except Exception as e:
        _log("could not save the pairing code (%s); it will change at next start" % type(e).__name__)
    STATE.code = code
    return code


def token_ok(given):
    code = STATE.code
    if not code or not isinstance(given, str):
        return False
    return hmac.compare_digest(given.encode("utf-8"), code.encode("utf-8"))


# ------------------------------------------------------------------------------------ audit guard

def _blender_roots():
    """Where an agent script may write without asking (round-1 critic S2): the project's blender/ folder (server mode)
    or this add-on's own data folder (Blender app), the hand-off folder and Blender's per-session temp folder.
    Not Blender's scripts/config folders (code there runs at every start), not the shared /tmp, not the open .blend's
    folder."""
    roots = []
    for get in (lambda: _outlaw_dir(),
                lambda: _OUTLAW_DIR_OVERRIDE["handoff"] or "",
                lambda: bpy.app.tempdir if bpy is not None else ""):
        try:
            r = get()
            if r:
                roots.append(r)
        except Exception:
            pass
    out = []
    for r in roots:
        try:
            out.append(os.path.realpath(r))
        except Exception:
            pass
    return tuple(sorted(set(out)))


def _inside(path, roots):
    """True when `path` is absolute and resolves inside one of `roots`. A relative path is never inside: with dir_fd
    or after an os.chdir the audit event cannot tell where it really points (round-1 critic M1 #5)."""
    try:
        s = os.fsdecode(path)
        if not os.path.isabs(s):
            return False
        p = os.path.realpath(s)
    except Exception:
        return False
    return any(p == r or p.startswith(r.rstrip(os.sep) + os.sep) for r in roots)


_WRITE_FLAGS = os.O_WRONLY | os.O_RDWR | os.O_CREAT | os.O_TRUNC | os.O_APPEND
_ALWAYS_ASK = {
    "socket.__new__": "network", "socket.connect": "network", "socket.bind": "network", "socket.sendto": "network",
    "socket.sendmsg": "network", "socket.getaddrinfo": "network", "socket.gethostbyname": "network",
    "socket.gethostbyname_ex": "network", "socket.gethostbyaddr": "network", "socket.getnameinfo": "network",
    "urllib.Request": "network", "http.client.connect": "network", "ftplib.connect": "network",
    "smtplib.connect": "network", "webbrowser.open": "network",
    "subprocess.Popen": "process", "os.system": "process", "os.exec": "process", "os.posix_spawn": "process",
    "os.spawn": "process", "os.fork": "process", "os.forkpty": "process", "os.kill": "process", "os.killpg": "process",
    "os.startfile": "process", "pty.spawn": "process",
    "ctypes.dlopen": "native", "ctypes.dlsym": "native", "ctypes.call_function": "native", "ctypes.cdata": "native",
    "sys.addaudithook": "native", "sys.settrace": "native", "sys.setprofile": "native",
    # the ways a script reaches this module's frames or objects to switch the guard off (round-1 critic M1 #4)
    "sys._getframe": "native", "sys._getframemodulename": "native", "sys._current_frames": "native",
    "sys._current_exceptions": "native", "gc.get_objects": "native", "gc.get_referrers": "native",
    "gc.get_referents": "native",
}
_FRAME_ATTRS = {"tb_frame", "gi_frame", "cr_frame", "ag_frame", "f_back"}
_FILE_CHANGE = {"os.remove", "os.rmdir", "shutil.rmtree", "os.rename", "os.truncate", "os.chmod", "os.chown",
                "os.link", "os.symlink", "shutil.move", "os.mkdir", "os.utime", "os.chdir", "os.chroot", "os.chflags",
                "os.lchflags", "os.lchmod", "os.lchown", "os.mkfifo", "os.mknod", "os.removexattr", "os.setxattr"}

# Threads that belong to the bridge (accept loop, connections, time limit, lockout): never guarded. Every other
# Python thread is guarded strictly (approved or not) once an agent script has run, during the script and after it:
# a thread a script starts never inherits a yes (round-1 critic M1 #1). Thread idents are taken at the thread's
# start and dropped at its end, so a reused ident never inherits the exemption.
_BRIDGE_THREADS = set()
_PRE_EXISTING = {}   # ident -> Thread object alive before the first agent script (other add-ons' threads in the app)


def _bridge_thread(target, name, args=()):
    def run():
        me = threading.get_ident()
        _BRIDGE_THREADS.add(me)
        try:
            target(*args)
        finally:
            _BRIDGE_THREADS.discard(me)
    return threading.Thread(target=run, name=name, daemon=True)


def _refuse(kind, what):
    raise PermissionError("outlaw_guard:%s:%s needs the person's approval in Outlaw" % (kind, what))


def _audit(event, args):
    g = _GUARD_ON
    tid = threading.get_ident()
    if tid in _BRIDGE_THREADS:
        return
    if tid == _MAIN_THREAD:
        if not g["on"] or g["approved"]:
            return
    else:
        if not g["armed"]:
            return
        t = _PRE_EXISTING.get(tid)
        if t is not None and threading._active.get(tid) is t:   # an add-on thread that existed before any script
            return
    kind = _ALWAYS_ASK.get(event)
    if kind:
        _refuse(kind, event)
    if event == "object.__getattr__":
        if len(args) > 1 and args[1] in _FRAME_ATTRS:
            _refuse("native", "frame access")
        return
    roots = g["roots"]
    if event in _FILE_CHANGE:
        paths = [a for a in args if isinstance(a, (str, bytes, os.PathLike))]
        if event == "os.chdir":
            return   # harmless on its own: a relative path is never inside (see _inside)
        if event in ("os.mkdir", "os.utime") and paths and all(_inside(p, roots) for p in paths):
            return
        if paths and all(_inside(p, roots) for p in paths) and event not in ("shutil.rmtree", "os.rmdir"):
            # deleting or renaming one file inside the allowed folders is fine
            return
        if event in ("shutil.rmtree", "os.rmdir") and paths and all(_inside(p, roots) for p in paths) and \
                not any(os.path.realpath(os.fsdecode(p)) in roots for p in paths):
            return
        _refuse("delete", event + " outside the allowed folders")
    if event == "open":
        path, mode, flags = (list(args) + [None, None, None])[:3]
        if isinstance(path, int) or path is None:
            return
        writing = (isinstance(mode, str) and any(c in mode for c in "wax+")) or \
                  (isinstance(flags, int) and (flags & _WRITE_FLAGS))
        if writing and not _inside(path, roots):
            _refuse("write", "a file outside the allowed folders")


_AUDIT_INSTALLED = {"done": False}


def _install_audit():
    if not _AUDIT_INSTALLED["done"]:
        sys.addaudithook(_audit)   # cannot be removed; inert unless an agent script is running
        _AUDIT_INSTALLED["done"] = True


@contextlib.contextmanager
def _guarded(approved):
    _install_audit()
    roots = _blender_roots()
    if not _GUARD_ON["armed"]:
        for t in threading.enumerate():
            if t.ident is not None and t.ident != _MAIN_THREAD:
                _PRE_EXISTING[t.ident] = t
    _GUARD_ON["roots"] = roots
    _GUARD_ON["approved"] = approved is True
    _GUARD_ON["armed"] = True   # from now on, threads a script may have started stay guarded for good
    _GUARD_ON["on"] = True
    try:
        yield
    finally:
        # N6: the time limit's async exception can land on any bytecode, this finally included; retry until the guard
        # is really reset (the time limit's own exit then clears whatever is still pending).
        while True:
            try:
                _GUARD_ON["on"] = False
                _GUARD_ON["approved"] = False
                break
            except ExecTimeout:
                continue


class ExecTimeout(BaseException):
    """BaseException so an agent's `except Exception: pass` cannot swallow it."""

    def __str__(self):
        return "time limit reached"


def _async_raiser():
    """PyThreadState_SetAsyncExc, or None where ctypes is missing."""
    try:
        import ctypes
        f = ctypes.pythonapi.PyThreadState_SetAsyncExc
        f.restype = ctypes.c_int

        def raiser(tid, exc):
            # exc None -> NULL, which clears a pending async exception
            return f(ctypes.c_ulong(tid), ctypes.py_object(exc) if exc is not None else None)
        return raiser
    except Exception:
        return None


_RAISE = {"fn": None, "ready": False}


@contextlib.contextmanager
def _time_limit(seconds):
    """Stops the agent script after `seconds`.

    A watchdog thread raises ExecTimeout inside the main thread (PyThreadState_SetAsyncExc): no tracing overhead and
    it also stops `while True: pass`. It is raised again every 0.5 s, so a bare `except:` cannot keep the script
    alive. A long C call inside bpy (one huge modifier, a render) cannot be interrupted until it returns.
    Without ctypes: a line tracer (slower, may miss a one-line busy loop).
    """
    if not _RAISE["ready"]:
        _RAISE["fn"], _RAISE["ready"] = _async_raiser(), True
    raiser = _RAISE["fn"]
    target = threading.get_ident()
    if raiser is None:
        deadline = time.monotonic() + seconds
        me = __name__

        def tracer(frame, event, arg):
            if frame.f_globals.get("__name__") == me:
                return None
            if time.monotonic() > deadline:
                raise ExecTimeout("time limit of %ss reached" % seconds)
            return tracer

        old = sys.gettrace()
        sys.settrace(tracer)
        try:
            yield
        finally:
            sys.settrace(old)
        return
    lock = threading.Lock()
    state = {"running": True}
    stop = threading.Event()

    def watchdog():
        if stop.wait(seconds):
            return
        while True:
            with lock:
                if not state["running"]:
                    return
                raiser(target, ExecTimeout)
            if stop.wait(0.5):
                return

    w = _bridge_thread(watchdog, "outlaw-time-limit")
    w.start()
    try:
        yield
    finally:
        with lock:
            state["running"] = False
            raiser(target, None)   # clear anything raised but not yet delivered
        stop.set()


# ---------------------------------------------------------------------------------- the commands

_OUTLAW_DIR_OVERRIDE = {"dir": None, "handoff": None}   # server mode: the project's blender/ and asset_handoff/ folders


def _outlaw_dir():
    if _OUTLAW_DIR_OVERRIDE["dir"]:
        os.makedirs(_OUTLAW_DIR_OVERRIDE["dir"], exist_ok=True)
        return _OUTLAW_DIR_OVERRIDE["dir"]
    base = None
    if bpy is not None:
        try:
            base = bpy.utils.user_resource("DATAFILES", path="outlaw", create=True)
        except Exception:
            base = None
    if not base:
        base = os.path.join(tempfile.gettempdir(), "outlaw")
    os.makedirs(base, exist_ok=True)
    return base


def _clip(s, cap=OUTPUT_CAP):
    if len(s) <= cap:
        return s
    return s[:cap] + "\n… [%d more chars cut]" % (len(s) - cap)


AUTOSAVE_NAME = "outlaw_autosave.blend"


def autosave_info():
    """The crash copy on disk (survives a Blender crash), or None."""
    try:
        p = os.path.join(_outlaw_dir(), AUTOSAVE_NAME)
        if os.path.isfile(p):
            return {"path": p, "saved_at": int(os.path.getmtime(p)), "bytes": os.path.getsize(p)}
    except Exception:
        pass
    return None


def _autosave():
    """After each successful script: a copy of the scene, so a crash of the phone's Blender loses little."""
    try:
        p = os.path.join(_outlaw_dir(), AUTOSAVE_NAME)
        bpy.ops.wm.save_as_mainfile(filepath=p, copy=True, check_existing=False)
        return p
    except Exception as e:
        _log("autosave failed: %s" % type(e).__name__)
        return None


def cmd_load_autosave(params):
    info = autosave_info()
    if info is None:
        raise RuntimeError("no_autosave: nothing saved yet")
    bpy.ops.wm.open_mainfile(filepath=info["path"])
    return {"opened": info["path"], "saved_at": info["saved_at"]}


def cmd_ping(params):
    v = bpy.app.version_string if bpy is not None else "?"
    return {"blender": v, "addon": ADDON_VERSION, "protocol": PROTOCOL,
            "background": bool(getattr(bpy.app, "background", False)) if bpy else None,
            "file": (bpy.data.filepath or None) if bpy else None,
            "autosave": autosave_info()}


def _vec(v):
    try:
        return [round(float(x), 4) for x in v]
    except Exception:
        return None


def cmd_scene_info(params):
    limit = max(1, min(int(params.get("limit", 100) or 100), 500))
    scene = bpy.context.scene
    objs = list(scene.objects)
    out = []
    for o in objs[:limit]:
        item = {"name": o.name, "type": o.type, "location": _vec(o.location),
                "rotation": _vec(o.rotation_euler), "scale": _vec(o.scale),
                "dimensions": _vec(o.dimensions), "hidden": bool(o.hide_get()) if hasattr(o, "hide_get") else False,
                "parent": o.parent.name if o.parent else None}
        try:
            item["materials"] = [s.material.name for s in o.material_slots if s.material]
        except Exception:
            item["materials"] = []
        if o.type == "MESH" and o.data is not None:
            try:
                item["vertices"] = len(o.data.vertices)
                item["faces"] = len(o.data.polygons)
            except Exception:
                pass
        out.append(item)
    active = bpy.context.view_layer.objects.active if hasattr(bpy.context, "view_layer") else None
    r = scene.render
    return {
        "blender": bpy.app.version_string,
        "file": bpy.data.filepath or None,
        "dirty": bool(getattr(bpy.data, "is_dirty", False)),
        "scene": scene.name,
        "frame": scene.frame_current,
        "frame_range": [scene.frame_start, scene.frame_end],
        "engine": r.engine,
        "resolution": [r.resolution_x, r.resolution_y, r.resolution_percentage],
        "camera": scene.camera.name if scene.camera else None,
        "active": active.name if active else None,
        "selected": [o.name for o in objs if o.select_get()][:limit] if objs and hasattr(objs[0], "select_get") else [],
        "object_count": len(objs),
        "objects": out,
        "truncated": len(objs) > limit,
        "collections": [c.name for c in bpy.data.collections][:limit],
        "materials": [m.name for m in bpy.data.materials][:limit],
        "autosave": autosave_info(),
        "counts": {"meshes": len(bpy.data.meshes), "materials": len(bpy.data.materials),
                   "images": len(bpy.data.images), "lights": len(bpy.data.lights),
                   "cameras": len(bpy.data.cameras)},
    }


def _exec_namespace(fresh):
    if fresh or STATE.namespace is None:
        ns = {"__name__": "__outlaw__", "bpy": bpy}
        for mod in ("mathutils", "bmesh", "math", "random"):
            try:
                ns[mod] = __import__(mod)
            except Exception:
                pass
        STATE.namespace = ns
    return STATE.namespace


_INVISIBLE = dict.fromkeys(map(ord, "\u200b\u200c\u200d\u200e\u200f\u202a\u202b\u202c\u202d\u202e"
                                   "\u2060\u2066\u2067\u2068\u2069\ufeff"), None)
_LOOKALIKE = {ord("\u00a0"): " ", ord("\u202f"): " ", ord("\u2009"): " ",
              ord("\u201c"): '"', ord("\u201d"): '"', ord("\u2018"): "'", ord("\u2019"): "'"}


def sanitize_code(code):
    """Removes invisible direction/zero-width marks and turns NBSP and curly quotes into ASCII."""
    return code.translate(_INVISIBLE).translate(_LOOKALIKE)


_OPS_CALL = re.compile(r"\bbpy\s*\.\s*ops\s*\.\s*([A-Za-z]\w*)\s*\.\s*([A-Za-z]\w*)")


def _foreign_operators(code, types_ns):
    """The bpy.ops idnames spelled out in `code` that a Python class defines outside Blender's own bl_operators. Best
    effort, part of the guard rail: it reads the class's __module__, which a class can set to anything, and only literal
    spellings. The call-time check against _OPS_VETTED (_vetted_operators) is the stronger of the two."""
    found = []
    for cat, name in _OPS_CALL.findall(code):
        cls = getattr(types_ns, cat.upper() + "_OT_" + name, None)
        if cls is not None and not str(getattr(cls, "__module__", "")).startswith("bl_operators."):
            idname = cat + "." + name
            if idname not in found:
                found.append(idname)
    return found


# Round-4 MUST 1: the operators an unapproved script may call, idname by idname. A copy of Kotlin's
# BlenderScriptRisk.OPS_VETTED (BlenderPhone.kt; test_outlaw_bridge_guard.py checks the two are equal): Blender's own C
# operators that only change the scene in memory, probed on Blender 5.2.3 (app/src/test/python/blender_operator_probe.py).
_OPS_VETTED_BY_CATEGORY = {
    "object": "select_all select_by_type delete duplicate duplicate_move join parent_set parent_clear origin_set shade_smooth shade_flat modifier_add modifier_apply modifier_remove mode_set editmode_toggle transform_apply location_clear rotation_clear scale_clear convert camera_add light_add empty_add text_add armature_add material_slot_add material_slot_remove constraint_add make_single_user hide_view_set hide_view_clear metaball_add collection_instance_add",
    "mesh": "primitive_cube_add primitive_uv_sphere_add primitive_ico_sphere_add primitive_cylinder_add primitive_cone_add primitive_plane_add primitive_circle_add primitive_grid_add primitive_monkey_add select_all select_mode select_random select_more select_less extrude_region_move extrude_region_shrink_fatten extrude_context_move inset bevel subdivide delete dissolve_verts dissolve_edges dissolve_faces merge remove_doubles normals_make_consistent flip_normals fill fill_grid bridge_edge_loops separate spin screw duplicate duplicate_move mark_seam mark_sharp faces_shade_smooth faces_shade_flat poke quads_convert_to_tris tris_convert_to_quads edge_face_add symmetrize decimate unsubdivide vertices_smooth beautify_fill wireframe offset_edge_loops",
    "transform": "translate rotate resize mirror shear transform edge_slide vert_slide tosphere push_pull shrink_fatten",
    "material": "new",
    "curve": "primitive_bezier_curve_add primitive_bezier_circle_add primitive_nurbs_path_add primitive_nurbs_curve_add primitive_nurbs_circle_add extrude subdivide select_all handle_type_set spline_type_set cyclic_toggle vertex_add",
    "uv": "smart_project unwrap cube_project cylinder_project sphere_project reset select_all seams_from_islands pack_islands average_islands_scale",
    "anim": "keyframe_insert keyframe_delete keyframe_insert_by_name change_frame",
    "armature": "bone_primitive_add extrude extrude_move select_all subdivide",
    "pose": "select_all transforms_clear rot_clear loc_clear scale_clear",
    "scene": "new",
    "world": "new",
    "collection": "create",
    "surface": "primitive_nurbs_surface_sphere_add primitive_nurbs_surface_cylinder_add primitive_nurbs_surface_torus_add primitive_nurbs_surface_surface_add",
    "view3d": "snap_cursor_to_center snap_cursor_to_selected snap_selected_to_cursor",
}
_OPS_VETTED = frozenset(cat + "." + name for cat, names in _OPS_VETTED_BY_CATEGORY.items() for name in names.split())


def _op_idname(idname):
    """"MESH_OT_primitive_cube_add" or "mesh.primitive_cube_add" -> "mesh.primitive_cube_add"."""
    s = str(idname)
    if "_OT_" in s:
        cat, _, name = s.partition("_OT_")
        return cat.lower() + "." + name
    return s


def _ops_hooks():
    """The functions every bpy.ops call ends in, as (module, name) pairs: Blender 5.x builds each operator with the bpy.ops
    module global `_op_create_function(category, name)` (read in 5.2.3's bpy/ops.py); Blender 4.x calls the module global
    `_op_call(idname, ...)`. Read through the module dict: bpy.ops answers any other name with a sub-module. Empty when
    this Blender is built neither way."""
    for mod in (sys.modules.get("bpy.ops"), getattr(bpy, "ops", None) if bpy is not None else None):
        d = getattr(mod, "__dict__", None)
        if isinstance(d, dict):
            hooks = [(mod, n) for n in ("_op_create_function", "_op_call") if callable(d.get(n))]
            if hooks:
                return hooks
    return []


_OPS_WORD = re.compile(r"\bops\b")
_BMESH_OPS = re.compile(r"\bbmesh\s*\.\s*ops\b")


def _vetting(name, real):
    def refuse(idname):
        raise PermissionError("outlaw_guard:operator:not on Outlaw's list of plain operators: " + idname)

    if name == "_op_create_function":
        def vetted(module, func, *args, **kwargs):
            idname = str(module) + "." + str(func)
            if idname not in _OPS_VETTED:
                refuse(idname)
            return real(module, func, *args, **kwargs)
    else:
        def vetted(idname, *args, **kwargs):
            if _op_idname(idname) not in _OPS_VETTED:
                refuse(_op_idname(idname))
            return real(idname, *args, **kwargs)
    return vetted


@contextlib.contextmanager
def _vetted_operators(approved):
    """While an unapproved script runs, every operator it reaches goes through a check against _OPS_VETTED, whatever the
    spelling (an alias, the wrapper's class, an idname built from strings): the check sits on the function every bpy.ops
    call ends in. Part of the guard rail, like the audit hook: a determined script can reach around it."""
    hooks = _ops_hooks() if approved is not True else []
    saved = [(mod, name, vars(mod)[name]) for mod, name in hooks]
    try:
        # F4: put on inside the try, so a check already on is taken off even if putting on the next one is interrupted
        # (cmd_exec also enters this before the time limit is armed, so no watchdog runs here in practice).
        for mod, name, real in saved:
            setattr(mod, name, _vetting(name, real))
        yield
    finally:
        for mod, name, real in saved:
            while vars(mod).get(name) is not real:   # N6: the async exception can land here too; retry until restored
                try:
                    setattr(mod, name, real)
                except ExecTimeout:
                    continue


def cmd_exec(params):
    code = params.get("code")
    if not isinstance(code, str) or not code.strip():
        raise ValueError("params.code (a Python string) is required")
    limit = float(params.get("timeout", EXEC_DEFAULT_TIMEOUT) or EXEC_DEFAULT_TIMEOUT)
    limit = max(1.0, min(limit, EXEC_MAX_TIMEOUT))
    ns = _exec_namespace(bool(params.get("fresh", False)))
    ns.pop("result", None)
    out, err = io.StringIO(), io.StringIO()
    started = time.monotonic()
    ok, error = True, None
    sanitized = False
    try:
        compiled = compile(code, "<outlaw>", "exec")
    except SyntaxError:
        # Code that went through a chat app picks up invisible marks (U+200E…) and curly quotes.
        # Only when the code as sent does not compile: then clean it once and try again.
        cleaned = sanitize_code(code)
        try:
            compiled = compile(cleaned, "<outlaw>", "exec")
            sanitized = cleaned != code
        except SyntaxError:
            compiled = None
    if compiled is None:
        try:
            compile(code, "<outlaw>", "exec")
        except SyntaxError as e:
            return {"ok": False, "stdout": "", "stderr": "", "error": {"type": "SyntaxError", "message": str(e),
                "line": e.lineno, "traceback": ""}, "seconds": 0.0}
    # Round-3 MUST 2 (best effort, part of the guard rail): an unapproved script should call only Blender's own operators;
    # a Python class that defines an operator outside bl_operators (an add-on, or a class registered earlier) could do
    # anything in its callback. Asks before the run; the call-time check below covers every spelling.
    approved = params.get("approved", False) is True
    if not approved and bpy is not None:
        if not _ops_hooks() and _OPS_WORD.search(_BMESH_OPS.sub("", code)):
            # Round-4 MUST 1: this Blender's operators cannot be checked at call time; an unapproved script may not call any.
            return {"ok": False, "stdout": "", "stderr": "", "seconds": 0.0, "error": {"type": "NeedsApproval",
                    "kind": "operator", "message": "outlaw_guard:operator:this Blender's operators cannot be checked",
                    "traceback": ""}}
        foreign = _foreign_operators(code, bpy.types)
        if foreign:
            return {"ok": False, "stdout": "", "stderr": "", "seconds": 0.0, "error": {"type": "NeedsApproval",
                    "kind": "operator", "message": "outlaw_guard:operator:not one of Blender's own operators: " + ", ".join(foreign),
                    "traceback": ""}}
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        try:
            # The operator check goes on before the time limit is armed and comes off after it is disarmed (F4, round-5
            # N1): no watchdog exception can land while it is put on or taken off. Then the time limit (sys.settrace is
            # itself an audited event), then the guard.
            with _vetted_operators(approved), _time_limit(limit), _guarded(approved):
                exec(compiled, ns)
        except ExecTimeout as e:
            ok, error = False, {"type": "Timeout", "message": str(e), "traceback": ""}
        except PermissionError as e:
            msg = str(e)
            kind = msg.split(":")[1] if msg.startswith("outlaw_guard:") else None
            ok, error = False, {"type": "NeedsApproval" if kind else "PermissionError", "kind": kind,
                                "message": msg, "traceback": _clip(traceback.format_exc(), 8000)}
        except BaseException as e:  # SystemExit too: an agent script must never close Blender
            ok, error = False, {"type": type(e).__name__, "message": str(e),
                                "traceback": _clip(traceback.format_exc(), 8000)}
    res = {"ok": ok, "stdout": _clip(out.getvalue()), "stderr": _clip(err.getvalue()),
           "seconds": round(time.monotonic() - started, 3)}
    if sanitized:
        res["sanitized"] = True
    if "result" in ns:
        try:
            json.dumps(ns["result"])
            res["result"] = ns["result"]
        except Exception:
            res["result"] = _clip(repr(ns["result"]), 8000)
    if error:
        res["error"] = error
    if params.get("undo_push", True):
        _undo_push("Outlaw script")
    if ok and params.get("autosave", True):
        res["autosave"] = _autosave()
    if approved:
        # Round-5: what the person approved runs once. Its functions and values do not live on for later scripts, which
        # run without their yes (the next call starts clean).
        STATE.namespace = None
    return res


def _undo_push(message):
    try:
        bpy.ops.ed.undo_push(message=str(message)[:60])
        return True
    except Exception:
        return False


def cmd_undo_push(params):
    return {"pushed": _undo_push(params.get("message") or "Outlaw")}


def _view3d_context():
    if getattr(bpy.app, "background", False):
        return None  # blender -b: windows exist in the file but there is no OpenGL context
    wm = getattr(bpy.context, "window_manager", None)
    if wm is None:
        return None
    for window in wm.windows:
        for area in window.screen.areas:
            if area.type == "VIEW_3D":
                for region in area.regions:
                    if region.type == "WINDOW":
                        return {"window": window, "area": area, "region": region}
    return None


def cmd_render_preview(params):
    size = int(params.get("size", PREVIEW_DEFAULT) or PREVIEW_DEFAULT)
    size = max(PREVIEW_MIN, min(size, PREVIEW_MAX))
    mode = params.get("mode", "viewport")
    # render mode: Workbench by default (fast, stable on a phone); "scene" = the scene's engine (EEVEE look)
    engine = params.get("engine", "workbench")
    scene = bpy.context.scene
    r = scene.render
    view = _view3d_context() if mode == "viewport" else None
    temp_cam = None
    if view is None:
        mode = "render"
        if scene.camera is None:
            if not params.get("auto_camera", SERVER["on"]):
                raise RuntimeError("no_camera: add a camera (or use the viewport mode with Blender on screen)")
            temp_cam = _temp_camera(scene)
    saved = {"x": r.resolution_x, "y": r.resolution_y, "pct": r.resolution_percentage,
             "fmt": r.image_settings.file_format, "color": r.image_settings.color_mode, "engine": r.engine}
    samples = []
    path = os.path.join(_outlaw_dir(), "outlaw_preview.png")
    try:
        if view is not None:
            area = view["area"]
            aw, ah = max(area.width, 1), max(area.height, 1)
        else:
            aw, ah = max(r.resolution_x, 1), max(r.resolution_y, 1)
        k = size / float(max(aw, ah))
        r.resolution_x, r.resolution_y = max(16, int(aw * k)), max(16, int(ah * k))
        r.resolution_percentage = 100
        try:
            r.image_settings.file_format = "PNG"
            r.image_settings.color_mode = "RGBA"
        except Exception:
            pass
        # Fast, small renders: fewer samples while previewing.
        for owner, attr, value in ((getattr(scene, "eevee", None), "taa_render_samples", 8),
                                   (getattr(scene, "cycles", None), "samples", 8)):
            if owner is not None and hasattr(owner, attr):
                samples.append((owner, attr, getattr(owner, attr)))
                try:
                    setattr(owner, attr, min(getattr(owner, attr), value))
                except Exception:
                    pass
        if view is None and engine == "workbench":
            r.engine = "BLENDER_WORKBENCH"
        t0 = time.monotonic()
        fallback = None
        if view is None and SERVER["on"] and not SERVER["gl"] and r.engine != "CYCLES":
            # Outlaw's headless Blender (PRoot, no GPU, no display): Workbench/EEVEE would need OpenGL and Blender
            # aborts instead of raising (measured on 5.2.3 with EGL removed). Cycles CPU needs nothing.
            fallback = "no_gl: %s -> CYCLES" % r.engine
            r.engine = "CYCLES"
            try:
                scene.cycles.device = "CPU"
                samples.append((scene.cycles, "samples", scene.cycles.samples))
                scene.cycles.samples = min(scene.cycles.samples, 8)
            except Exception:
                pass
        if view is not None:
            with bpy.context.temp_override(**view):
                bpy.ops.render.opengl(write_still=False, view_context=True)
        else:
            try:
                bpy.ops.render.render(write_still=False)
            except Exception as e:
                if r.engine == "CYCLES":
                    raise
                # No OpenGL here (blender -b in a PRoot, no display): Workbench/EEVEE cannot start; Cycles CPU always can.
                fallback = "%s: %s" % (r.engine, str(e).strip()[:200])
                r.engine = "CYCLES"
                try:
                    scene.cycles.device = "CPU"
                    samples.append((scene.cycles, "samples", scene.cycles.samples))
                    scene.cycles.samples = 8
                except Exception:
                    pass
                bpy.ops.render.render(write_still=False)
        img = bpy.data.images.get("Render Result")
        if img is None:
            raise RuntimeError("render produced no image")
        img.save_render(path, scene=scene)
        with open(path, "rb") as f:
            data = f.read()
        if len(data) > PNG_CAP:
            raise RuntimeError("preview too large (%d bytes); ask a smaller size" % len(data))
        used = r.engine if view is None else "VIEWPORT"
        return {"mode": mode, "width": r.resolution_x, "height": r.resolution_y, "engine": used,
                "fallback": fallback, "auto_camera": temp_cam is not None,
                "seconds": round(time.monotonic() - t0, 2), "bytes": len(data),
                "png_base64": base64.b64encode(data).decode("ascii")}
    finally:
        try:
            r.engine = saved["engine"]
        except Exception:
            pass
        r.resolution_x, r.resolution_y, r.resolution_percentage = saved["x"], saved["y"], saved["pct"]
        try:
            r.image_settings.file_format = saved["fmt"]
            r.image_settings.color_mode = saved["color"]
        except Exception:
            pass
        for owner, attr, value in samples:
            try:
                setattr(owner, attr, value)
            except Exception:
                pass
        try:
            os.remove(path)
        except Exception:
            pass
        if temp_cam is not None:
            scene.camera = None
            try:
                data = temp_cam.data
                bpy.data.objects.remove(temp_cam, do_unlink=True)
                bpy.data.cameras.remove(data)
            except Exception:
                pass


def _temp_camera(scene):
    """A camera framing every visible object from a 3/4 view (headless renders of a scene that has no camera)."""
    import mathutils
    pts = []
    for o in scene.objects:
        if o.type in {"MESH", "CURVE", "SURFACE", "META", "FONT", "GPENCIL", "GREASEPENCIL", "VOLUME", "POINTCLOUD", "CURVES"}:
            try:
                if o.hide_get() or o.hide_render:
                    continue
            except Exception:
                pass
            pts.extend(o.matrix_world @ mathutils.Vector(c) for c in o.bound_box)
    if pts:
        lo = mathutils.Vector((min(p.x for p in pts), min(p.y for p in pts), min(p.z for p in pts)))
        hi = mathutils.Vector((max(p.x for p in pts), max(p.y for p in pts), max(p.z for p in pts)))
    else:
        lo, hi = mathutils.Vector((-1, -1, -1)), mathutils.Vector((1, 1, 1))
    center = (lo + hi) / 2
    radius = max((hi - lo).length / 2, 0.5)
    cam_data = bpy.data.cameras.new("OutlawPreviewCam")
    cam_data.lens = 50
    cam = bpy.data.objects.new("OutlawPreviewCam", cam_data)
    scene.collection.objects.link(cam)
    direction = mathutils.Vector((1.0, -1.0, 0.75)).normalized()
    cam.location = center + direction * radius * 3.2
    cam.rotation_euler = (center - cam.location).to_track_quat("-Z", "Y").to_euler()
    cam_data.clip_end = max(1000.0, radius * 20)
    scene.camera = cam
    return cam


def cmd_save_blend(params):
    name = params.get("filename")
    if name:
        name = str(name)
        if os.path.basename(name) != name or name in (".", "..") or not name.endswith(".blend") or len(name) > 120:
            raise ValueError("filename must be a plain name ending in .blend (no folder)")
        folder = os.path.dirname(bpy.data.filepath) if bpy.data.filepath else _outlaw_dir()
        path = os.path.join(folder, name)
        bpy.ops.wm.save_as_mainfile(filepath=path, copy=bool(params.get("copy", False)))
        return {"saved": path}
    if not bpy.data.filepath:
        # Outlaw's project folder: one stable scene.blend the next launch reopens; elsewhere a dated name.
        stem = "scene" if _OUTLAW_DIR_OVERRIDE["dir"] else "outlaw_%s" % time.strftime("%Y%m%d-%H%M%S")
        path = os.path.join(_outlaw_dir(), stem + ".blend")
        bpy.ops.wm.save_as_mainfile(filepath=path)
        return {"saved": path}
    if _OUTLAW_DIR_OVERRIDE["dir"] and os.path.basename(bpy.data.filepath) == AUTOSAVE_NAME:
        # Reopened from the crash copy in Outlaw's project: "save" means the project's scene.blend, not the copy.
        path = os.path.join(_outlaw_dir(), "scene.blend")
        bpy.ops.wm.save_as_mainfile(filepath=path)
        return {"saved": path}
    bpy.ops.wm.save_mainfile()
    return {"saved": bpy.data.filepath}


def _handoff_dir():
    d = _OUTLAW_DIR_OVERRIDE["handoff"] or os.path.join(_outlaw_dir(), "asset_handoff")
    os.makedirs(d, exist_ok=True)
    return d


def cmd_export_gltf(params):
    """glTF 2.0 binary (.glb) of the scene, or of the selection, into the project's asset_handoff/ (Godot, the 3D view)."""
    name = str(params.get("filename") or "scene.glb")
    if os.path.basename(name) != name or name in (".", "..") or not name.endswith((".glb", ".gltf")) or len(name) > 120:
        raise ValueError("filename must be a plain name ending in .glb or .gltf (no folder)")
    path = os.path.join(_handoff_dir(), name)
    if not hasattr(bpy.ops.export_scene, "gltf"):
        try:
            import addon_utils
            addon_utils.enable("io_scene_gltf2", default_set=False)
        except Exception:
            pass
    kw = {"filepath": path, "export_format": "GLB" if name.endswith(".glb") else "GLTF_SEPARATE",
          "use_selection": bool(params.get("selected_only", False)), "export_apply": True}
    t0 = time.monotonic()
    bpy.ops.export_scene.gltf(**kw)
    return {"exported": path, "bytes": os.path.getsize(path), "seconds": round(time.monotonic() - t0, 2)}


COMMANDS = {
    "ping": (cmd_ping, 10.0),
    "scene_info": (cmd_scene_info, 20.0),
    "exec": (cmd_exec, None),
    "render_preview": (cmd_render_preview, RENDER_TIMEOUT),
    "save_blend": (cmd_save_blend, 60.0),
    "undo_push": (cmd_undo_push, 10.0),
    "load_autosave": (cmd_load_autosave, 60.0),
    "export_gltf": (cmd_export_gltf, 120.0),
    "quit": (None, 10.0),   # server mode only (handled by the server, never queued)
}


# ------------------------------------------------------------------ main-thread queue (bpy.app.timers)

class _Job:
    __slots__ = ("cmd", "params", "done", "result", "error", "abandoned")

    def __init__(self, cmd, params):
        self.cmd, self.params = cmd, params
        self.done = threading.Event()
        self.result = self.error = None
        self.abandoned = False


def run_one_job():
    """Runs queued jobs on Blender's main thread. Returns the next timer interval."""
    try:
        job = _JOBS.get_nowait()
    except queue.Empty:
        return TIMER_INTERVAL
    if not job.abandoned:
        fn, _ = COMMANDS[job.cmd]
        try:
            job.result = fn(job.params)
        except BaseException as e:  # the timer must survive anything
            job.error = (type(e).__name__, str(e)[:2000])
        job.done.set()
    return 0.0 if not _JOBS.empty() else TIMER_INTERVAL


def _timer():
    if STATE.server is None:
        return None  # unregisters the timer
    try:
        return run_one_job()
    except Exception:
        return TIMER_INTERVAL


def submit(cmd, params, wait):
    job = _Job(cmd, params)
    _JOBS.put(job)
    if not job.done.wait(wait):
        job.abandoned = True
        return {"ok": False, "error": "timeout",
                "message": "Blender did not answer in %ss: it may be paused in the background "
                           "(keep Blender on screen, e.g. split screen) or busy" % int(wait)}
    if job.error:
        return {"ok": False, "error": "exception", "type": job.error[0], "message": job.error[1]}
    return {"ok": True, "result": job.result}


# ------------------------------------------------------------------------------------- the server

class BridgeServer:
    def __init__(self, port, host=HOST):
        if host != HOST:
            raise ValueError("the bridge only listens on 127.0.0.1")
        self.port = int(port)
        self.sock = None
        self.thread = None
        self.stop_event = threading.Event()
        self.conn_sem = threading.BoundedSemaphore(MAX_CONNECTIONS)
        self.conns = set()
        self.conns_lock = threading.Lock()

    def start(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        # Restart right after Stop even while old connections sit in TIME_WAIT. On Linux/Android SO_REUSEADDR never
        # lets a second LISTENER share the port (that needs SO_REUSEPORT, not set); on Windows it would, so there we
        # ask for exclusive use instead.
        if os.name == "nt" and hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
            s.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        else:
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind((HOST, self.port))
        s.listen(8)
        s.settimeout(0.5)
        self.sock = s
        self.port = s.getsockname()[1]
        self.thread = _bridge_thread(self._accept_loop, "outlaw-bridge")
        self.thread.start()

    def stop(self):
        self.stop_event.set()
        if self.sock is not None:
            try:
                self.sock.close()
            except Exception:
                pass
        with self.conns_lock:
            for c in list(self.conns):
                try:
                    c.shutdown(socket.SHUT_RDWR)
                except Exception:
                    pass
                try:
                    c.close()
                except Exception:
                    pass
        if self.thread is not None and self.thread is not threading.current_thread():
            self.thread.join(timeout=2.0)

    def _accept_loop(self):
        while not self.stop_event.is_set():
            try:
                conn, addr = self.sock.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            if addr[0] != HOST:   # belt and braces: loopback only
                conn.close()
                continue
            if not self.conn_sem.acquire(blocking=False):
                try:
                    conn.sendall((json.dumps({"ok": False, "error": "busy",
                                              "message": "too many connections"}) + "\n").encode())
                finally:
                    conn.close()
                continue
            _bridge_thread(self._serve, "outlaw-bridge-conn", (conn,)).start()

    def _send(self, conn, obj):
        conn.sendall((json.dumps(obj, default=str) + "\n").encode("utf-8"))

    def _serve(self, conn):
        with self.conns_lock:
            self.conns.add(conn)
        try:
            conn.settimeout(IDLE_TIMEOUT)
            buf = b""
            while not self.stop_event.is_set():
                try:
                    chunk = conn.recv(65536)
                except (socket.timeout, OSError):
                    return
                if not chunk:
                    return
                buf += chunk
                if len(buf) > MAX_LINE and b"\n" not in buf:
                    self._send(conn, {"ok": False, "error": "too_large", "message": "request over 1 MB"})
                    return
                while b"\n" in buf:
                    line, buf = buf.split(b"\n", 1)
                    if not line.strip():
                        continue
                    if len(line) > MAX_LINE:
                        self._send(conn, {"ok": False, "error": "too_large", "message": "request over 1 MB"})
                        return
                    reply, close = self.handle_line(line)
                    self._send(conn, reply)
                    if close:
                        return
        except Exception as e:
            _log("connection error: %s" % type(e).__name__)
        finally:
            with self.conns_lock:
                self.conns.discard(conn)
            try:
                conn.close()
            except Exception:
                pass
            self.conn_sem.release()

    def handle_line(self, line):
        """Returns (reply, close_connection)."""
        try:
            req = json.loads(line.decode("utf-8"))
            if not isinstance(req, dict):
                raise ValueError("not an object")
        except Exception:
            return {"ok": False, "error": "bad_json", "message": "one JSON object per line"}, False
        rid = req.get("id")
        if not token_ok(req.get("token")):
            with STATE.lock:
                STATE.bad_tokens += 1
                n = STATE.bad_tokens
            _log("refused a request with a wrong pairing code (%d so far)" % n)
            time.sleep(BAD_TOKEN_DELAY)
            if n >= MAX_BAD_TOKENS:
                _log("too many wrong codes: stopping and drawing a new code")
                _bridge_thread(_lockout, "outlaw-bridge-lockout").start()
            return {"id": rid, "ok": False, "error": "bad_token", "message": "wrong pairing code"}, True
        cmd = req.get("cmd")
        params = req.get("params") or {}
        SERVER["last_request"] = time.monotonic()
        if cmd == "quit":
            if not SERVER["on"]:
                return {"id": rid, "ok": False, "error": "unknown_cmd", "message": "quit exists only in server mode"}, False
            SERVER["running"] = False
            return {"id": rid, "ok": True, "result": {"quitting": True}}, True
        if cmd not in COMMANDS or not isinstance(params, dict):
            return {"id": rid, "ok": False, "error": "unknown_cmd", "message": "commands: " + ", ".join(COMMANDS)}, False
        with STATE.lock:
            STATE.requests += 1
        _, wait = COMMANDS[cmd]
        if wait is None:  # exec: its own limit + a margin for the main thread to pick it up
            t = float(params.get("timeout", EXEC_DEFAULT_TIMEOUT) or EXEC_DEFAULT_TIMEOUT)
            wait = max(1.0, min(t, EXEC_MAX_TIMEOUT)) + 15.0
        reply = submit(cmd, params, wait)
        reply["id"] = rid
        return reply, False


def _lockout():
    if SERVER["on"]:
        SERVER["running"] = False   # server mode: quit; Outlaw relaunches with a new token
        return
    stop_server()
    rotate_code()
    STATE.status = "error"
    STATE.message = "Trop de codes faux : serveur arrêté, nouveau code"
    # the panel refreshes on the next mouse move (no bpy calls from this thread)


def bind_error_text(e, port):
    """The panel's words when the port cannot be opened (Android can refuse a socket to an app)."""
    code = getattr(e, "errno", None)
    detail = getattr(e, "strerror", None) or type(e).__name__
    if code in (98, 48, 10048):
        return "Port %d déjà pris : choisis un autre port (et le même dans Outlaw)" % port
    if code in (1, 13):
        return "Android refuse d’ouvrir le port %d (permission : %s)" % (port, detail)
    return "Impossible d’ouvrir le port %d : %s (errno %s)" % (port, detail, code)


def start_server(port=None):
    if STATE.server is not None:
        return True
    STATE.port = int(port or STATE.port or DEFAULT_PORT)
    if STATE.code is None:
        load_code()
    srv = BridgeServer(STATE.port)
    try:
        srv.start()
    except OSError as e:
        STATE.status = "error"
        STATE.message = bind_error_text(e, STATE.port)
        _log(STATE.message)
        return False
    STATE.server = srv
    STATE.port = srv.port
    STATE.status = "listening"
    STATE.message = ""
    STATE.bad_tokens = 0
    if bpy is not None and hasattr(bpy.app, "timers"):
        if not bpy.app.timers.is_registered(_timer):
            bpy.app.timers.register(_timer, first_interval=TIMER_INTERVAL, persistent=True)
    _log("listening on %s:%d" % (HOST, STATE.port))
    return True


def stop_server():
    srv = STATE.server
    STATE.server = None
    if srv is not None:
        srv.stop()
    # wake anyone still waiting
    while True:
        try:
            job = _JOBS.get_nowait()
        except queue.Empty:
            break
        job.error = ("Stopped", "the bridge was stopped")
        job.done.set()
    # From the main thread only; elsewhere the timer unregisters itself (it returns None once server is None).
    if bpy is not None and hasattr(bpy.app, "timers") and threading.get_ident() == _MAIN_THREAD:
        try:
            if bpy.app.timers.is_registered(_timer):
                bpy.app.timers.unregister(_timer)
        except Exception:
            pass
    STATE.status = "stopped"
    _log("stopped")


def _redraw():
    if bpy is None:
        return
    try:
        for w in bpy.context.window_manager.windows:
            for a in w.screen.areas:
                if a.type == "VIEW_3D":
                    a.tag_redraw()
    except Exception:
        pass


# --------------------------------------------------------------------------------- headless server mode

def _server_args(argv):
    args = argv[argv.index("--") + 1:] if "--" in argv else []
    out = {"server": "--outlaw-server" in args, "port": DEFAULT_PORT, "token_file": None, "project_dir": None,
           "idle_exit": 600.0, "ready_file": None, "threads": 0, "gl": "no", "handoff_dir": None}
    keys = {"--port": ("port", int), "--token-file": ("token_file", str), "--project-dir": ("project_dir", str),
            "--idle-exit": ("idle_exit", float), "--ready-file": ("ready_file", str), "--threads": ("threads", int),
            "--gl": ("gl", str), "--handoff-dir": ("handoff_dir", str)}
    for i, a in enumerate(args):
        if a in keys and i + 1 < len(args):
            name, cast = keys[a]
            out[name] = cast(args[i + 1])
    return out


def _read_token(path):
    with open(path, "r", encoding="utf-8") as f:
        token = f.read().strip()
    if not (6 <= len(token) <= 128) or not all(c.isalnum() for c in token):
        raise ValueError("the token file must hold 6-128 letters or digits")
    return token


def run_server(argv=None, sleep=time.sleep):
    """`blender -b [file.blend] --python outlaw_bridge.py -- --outlaw-server --port P --token-file F
    [--project-dir D] [--idle-exit S] [--ready-file R] [--threads N] [--gl yes|no]`.
    --gl no (the default): no OpenGL here, so renders use Cycles CPU (Workbench/EEVEE would abort Blender).

    Blender in background mode has no event loop, so this keeps Blender's main thread here: it serves the queue the
    socket threads fill (bpy only ever runs on this thread) until `quit`, the idle limit, 10 wrong tokens or SIGTERM.
    The token comes from a file Outlaw wrote (never argv, never logged). Returns the exit reason.
    """
    a = _server_args(sys.argv if argv is None else argv)
    if not a["token_file"]:
        raise SystemExit("--token-file is required")
    STATE.code = _read_token(a["token_file"])
    try:   # N2: the token lives in memory from here on; an agent's shell cannot read the file any more
        os.remove(a["token_file"])
    except OSError:
        pass
    if a["project_dir"]:
        _OUTLAW_DIR_OVERRIDE["dir"] = os.path.realpath(a["project_dir"])
    if a["handoff_dir"]:
        _OUTLAW_DIR_OVERRIDE["handoff"] = os.path.realpath(a["handoff_dir"])
    if a["threads"] > 0 and bpy is not None:
        try:
            bpy.context.scene.render.threads_mode = "FIXED"
            bpy.context.scene.render.threads = a["threads"]
        except Exception:
            pass
    SERVER.update(on=True, running=True, last_request=time.monotonic(), gl=a["gl"] == "yes")
    try:   # N1: SIGTERM ends the loop normally, so the `finally` below runs (Python's default handler would not)
        import signal
        signal.signal(signal.SIGTERM, lambda *_: SERVER.update(running=False))
    except Exception:
        pass
    srv = BridgeServer(a["port"])
    try:
        srv.start()
    except OSError as e:
        msg = bind_error_text(e, a["port"])
        _log(msg)
        if a["ready_file"]:
            _write_ready(a["ready_file"], {"ok": False, "error": msg})
        return "bind_failed"
    STATE.server = srv
    STATE.port = srv.port
    STATE.status = "listening"
    if a["ready_file"]:
        _write_ready(a["ready_file"], {"ok": True, "port": srv.port, "pid": os.getpid(),
                                       "blender": bpy.app.version_string if bpy else "?", "addon": ADDON_VERSION})
    _log("server mode on %s:%d" % (HOST, srv.port))
    reason = "quit"
    try:
        while SERVER["running"]:
            had_job = not _JOBS.empty()
            run_one_job()
            if had_job:
                # A long job (a render on a slow phone) is activity too: idle counts from its end, so its reply is
                # never cut by the idle exit (found on a loaded box: a 30 s idle limit closed a render's reply).
                SERVER["last_request"] = time.monotonic()
            if a["idle_exit"] > 0 and time.monotonic() - SERVER["last_request"] > a["idle_exit"] and _JOBS.empty():
                # Only with an empty queue: a request that came in meanwhile is served first. Outlaw relaunches and
                # retries a call quietly when Blender ended with exit 0 (round-1 critic S4).
                reason = "idle"
                break
            if _JOBS.empty():
                sleep(0.02)
        else:
            reason = "quit" if STATE.bad_tokens < MAX_BAD_TOKENS else "lockout"
    except KeyboardInterrupt:
        reason = "signal"
    finally:
        STATE.server = None
        srv.stop()
        SERVER["on"] = False
        STATE.status = "stopped"
        _log("server mode stopped (%s)" % reason)
    return reason


def _write_ready(path, obj):
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(obj, f)
    os.replace(tmp, path)


# ------------------------------------------------------------------------------------------ the UI

if bpy is not None:
    class OUTLAW_OT_start(bpy.types.Operator):
        bl_idname = "outlaw.bridge_start"
        bl_label = "Démarrer"
        bl_description = "Ouvre le pont local (127.0.0.1) pour l’app Outlaw"

        def execute(self, context):
            ok = start_server(context.window_manager.outlaw_bridge_port)
            if not ok:
                self.report({"ERROR"}, STATE.message)
                return {"CANCELLED"}
            return {"FINISHED"}

    class OUTLAW_OT_stop(bpy.types.Operator):
        bl_idname = "outlaw.bridge_stop"
        bl_label = "Arrêter"
        bl_description = "Ferme le pont"

        def execute(self, context):
            stop_server()
            return {"FINISHED"}

    class OUTLAW_OT_new_code(bpy.types.Operator):
        bl_idname = "outlaw.bridge_new_code"
        bl_label = "Nouveau code"
        bl_description = "Tire un nouveau code d’appairage (l’ancien ne marche plus)"

        def execute(self, context):
            rotate_code()
            with STATE.lock:
                STATE.bad_tokens = 0
            return {"FINISHED"}

    class OUTLAW_PT_panel(bpy.types.Panel):
        bl_label = "Outlaw"
        bl_idname = "OUTLAW_PT_bridge"
        bl_space_type = "VIEW_3D"
        bl_region_type = "UI"
        bl_category = "Outlaw"

        def draw(self, context):
            layout = self.layout
            col = layout.column(align=False)
            if STATE.status == "listening":
                col.label(text="En écoute · 127.0.0.1:%d" % STATE.port, icon="LINKED")
            elif STATE.status == "error":
                words, line, first = (STATE.message or "Erreur").split(), "", True
                for w in words:   # Blender labels do not wrap: ~34 characters per line on a phone
                    if line and len(line) + 1 + len(w) > 34:
                        col.label(text=line, icon="ERROR" if first else "BLANK1")
                        line, first = w, False
                    else:
                        line = (line + " " + w).strip()
                col.label(text=line, icon="ERROR" if first else "BLANK1")
            else:
                col.label(text="Arrêté", icon="UNLINKED")
            row = col.row()
            row.enabled = STATE.server is None
            row.prop(context.window_manager, "outlaw_bridge_port", text="Port")
            if STATE.server is None:
                col.operator("outlaw.bridge_start", icon="PLAY")
            else:
                col.operator("outlaw.bridge_stop", icon="PAUSE")
            box = col.box()
            box.label(text="Code d’appairage")
            code = STATE.code or load_code()
            big = box.row()
            big.scale_y = 2.0
            big.alignment = "CENTER"
            big.label(text="%s %s" % (code[:3], code[3:]))
            box.operator("outlaw.bridge_new_code", icon="FILE_REFRESH")
            col.label(text="Requêtes : %d · codes faux : %d" % (STATE.requests, STATE.bad_tokens))
            col.label(text="Garde Blender à l’écran (écran partagé)", icon="INFO")

    _CLASSES = (OUTLAW_OT_start, OUTLAW_OT_stop, OUTLAW_OT_new_code, OUTLAW_PT_panel)


def register():
    for c in _CLASSES:
        bpy.utils.register_class(c)
    bpy.types.WindowManager.outlaw_bridge_port = bpy.props.IntProperty(
        name="Port", default=DEFAULT_PORT, min=1024, max=65535)
    load_code()


def unregister():
    stop_server()
    try:
        del bpy.types.WindowManager.outlaw_bridge_port
    except Exception:
        pass
    for c in reversed(_CLASSES):
        try:
            bpy.utils.unregister_class(c)
        except Exception:
            pass


if __name__ == "__main__" and bpy is not None:
    if "--outlaw-server" in sys.argv:
        # Outlaw's own headless Blender (in its Linux): serve until quit / idle, then Blender exits.
        run_server()
    else:
        # Opened in Blender's Text Editor and run: register once (re-running replaces the old copy).
        try:
            unregister()
        except Exception:
            pass
        register()

# MIT License
#
# Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
# documentation files (the "Software"), to deal in the Software without restriction, including without limitation
# the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
# to permit persons to whom the Software is furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all copies or substantial portions of
# the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
# THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
# CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
# IN THE SOFTWARE.
