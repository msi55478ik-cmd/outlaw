#!/usr/bin/env python3
"""Real socket tests for outlaw_godot_bridge.gd against the official Godot binary (no fakes)."""
import base64, json, os, shutil, socket, subprocess, sys, time, struct, signal
G = os.environ["GODOT"]; BR = os.environ["BRIDGE"]; ROOT = os.environ["WORK"]
PROJ = os.path.join(ROOT, "proj"); PORT = 9877; TOKEN = "7c1e9a0f5b2d4e6a8c0b1d3f5a7e9c2b"
results = []
def check(name, cond, info=""):
    results.append((name, bool(cond), info)); print(("PASS " if cond else "FAIL ") + name + ("" if cond else "  :: " + str(info)[:400]), flush=True)

def mkproj():
    shutil.rmtree(PROJ, ignore_errors=True); os.makedirs(PROJ)
    open(os.path.join(PROJ, "project.godot"), "w").write('config_version=5\n[application]\nconfig/name="Outlaw Test"\n[rendering]\nrenderer/rendering_method="gl_compatibility"\nrenderer/rendering_method.mobile="gl_compatibility"\n')

APPROVAL_KEY = "5e" * 32   # what Outlaw keeps in its private storage and hands over in the token file's 2nd line
_tf_n = [0]
def start(extra=(), env_token=TOKEN, render=False, port=PORT, keyfile=False, yes_lines=(), proj=None):
    env = dict(os.environ)
    env.pop("OUTLAW_GODOT_TOKEN", None)
    extra = list(extra)
    if env_token == TOKEN and keyfile:
        # as Outlaw starts it: token + approval key in a private file, read once and deleted by the bridge
        _tf_n[0] += 1; tf = os.path.join(ROOT, "tok-%d" % _tf_n[0])
        open(tf, "w").write(TOKEN + "\n" + APPROVAL_KEY + "\n" + "".join(yes_lines)); os.chmod(tf, 0o600)
        extra.append("--token-file=" + tf)
    elif env_token is not None:
        env["OUTLAW_GODOT_TOKEN"] = env_token; env["OUTLAW_GODOT_APPROVAL_KEY"] = APPROVAL_KEY
    args = [G, "--headless", "--path", proj or PROJ, "-s", BR, "--", "--port=%d" % port] + extra
    if render: args.append("--render=1")
    log = open(os.path.join(ROOT, "bridge.log"), "a")
    p = subprocess.Popen(args, env=env, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
    return p

def wait_ready(port=PORT, t=20):
    end = time.time() + t
    while time.time() < end:
        try:
            s = socket.create_connection(("127.0.0.1", port), timeout=1); s.close(); return True
        except OSError: time.sleep(0.2)
    return False

class C:
    def __init__(self, port=PORT, timeout=120):
        self.s = socket.create_connection(("127.0.0.1", port), timeout=timeout); self.f = self.s.makefile("rb"); self.n = 0
    def raw(self, line):
        self.s.sendall(line if isinstance(line, bytes) else line.encode()); l = self.f.readline()
        return json.loads(l) if l else None
    def req(self, cmd, params=None, token=TOKEN):
        self.n += 1; m = {"id": self.n, "cmd": cmd, "params": params or {}}
        if token is not None: m["token"] = token
        return self.raw(json.dumps(m) + "\n")
    def close(self): self.s.close()

def main():
    mkproj()
    # --- start-up rules
    p = start(env_token=None); rc = p.wait(30); check("no token -> refuses to start (exit 2)", rc == 2, rc)
    p = start(env_token="12345"); rc = p.wait(30); check("token too short -> refuses to start", rc == 2, rc)
    p = start(); ok = wait_ready(); check("starts with a token and listens", ok)
    c = C()
    r = c.req("ping"); check("ping ok + version", r and r["ok"] and r["result"]["godot"].startswith("4.") and r["id"] == 1, r)
    ver = r["result"]["godot"] if r and r.get("ok") else "?"
    check("ping reports protocol 1 + headless", r["result"]["protocol"] == 1 and r["result"]["mode"] == "headless", r)
    # loopback only
    ips = subprocess.run("hostname -I", shell=True, capture_output=True, text=True).stdout.split()
    other = [i for i in ips if not i.startswith("127.") and ":" not in i]
    ss_all = subprocess.run("ss -ltn 2>/dev/null", shell=True, capture_output=True, text=True).stdout
    if other and "%s:%d" % (other[0], PORT) in ss_all:
        other = []   # another service of this machine already owns that address:port; the ss check below covers ours
    if other:
        try:
            socket.create_connection((other[0], PORT), timeout=2).close(); check("not reachable on " + other[0], False)
        except OSError: check("not reachable on the LAN address " + other[0], True)
    ss = subprocess.run("ss -ltnp 2>/dev/null | grep :%d" % PORT, shell=True, capture_output=True, text=True).stdout
    check("ss shows 127.0.0.1:%d only" % PORT, "127.0.0.1:%d" % PORT in ss and "0.0.0.0:%d" % PORT not in ss, ss)
    # bad requests on the paired connection
    r = c.raw("not json\n"); check("bad json -> bad_json (connection stays)", r["error"] == "bad_json", r)
    r = c.req("rm_rf"); check("unknown cmd -> unknown_cmd", r["error"] == "unknown_cmd", r)
    # wrong tokens
    for label, tok in (("wrong", "0" * 32), ("missing", None), ("number", 123456)):
        d = C(); t0 = time.time()
        m = {"id": 9, "cmd": "ping", "params": {}}
        if tok is not None: m["token"] = tok
        r = d.raw(json.dumps(m) + "\n"); dt = time.time() - t0
        closed = d.f.readline() == b""
        check("%s token -> bad_token, ~1 s delay, connection closed" % label, r["error"] == "bad_token" and dt >= 0.9 and closed, (r, dt, closed))
        d.close()
    r = c.req("ping"); check("good connection unaffected by bad ones", r["ok"], r)
    # --- scenes and nodes
    r = c.req("scene_tree"); check("scene_tree with no scene -> empty", r["ok"] and r["result"]["nodes"] == [], r)
    r = c.req("add_node", {"type": "Node3D"}); check("add_node without scene -> no_scene", r["error"] == "no_scene", r)
    r = c.req("create_scene", {"path": "res://scenes/main.tscn", "root_type": "Node3D", "root_name": "Main"})
    check("create_scene res://scenes/main.tscn", r["ok"] and os.path.exists(os.path.join(PROJ, "scenes/main.tscn")), r)
    r = c.req("create_scene", {"path": "res://scenes/main.tscn"}); check("create_scene twice -> exists", r["error"] == "exists", r)
    r = c.req("create_scene", {"path": "res://../evil.tscn"}); check("create_scene outside -> bad_path", r["error"] == "bad_path", r)
    r = c.req("create_scene", {"path": "res://x.tscn", "root_type": "OS"}); check("create_scene non-node class -> bad_type", r["error"] == "bad_type", r)
    r = c.req("add_node", {"type": "MeshInstance3D", "name": "Box", "properties": {"mesh": {"new": "BoxMesh", "properties": {"size": [2, 1, 1]}}, "position": [0, 0.5, 0]}})
    check("add_node MeshInstance3D + new BoxMesh + position", r["ok"] and r["result"]["path"] == "Box", r)
    r = c.req("add_node", {"type": "MeshInstance3D", "name": "Ball", "properties": {"mesh": {"new": "SphereMesh"}, "position": "Vector3(2, 0.5, 0)"}})
    check("add_node with a Vector3(...) string", r["ok"], r)
    r = c.req("set_property", {"node": "Ball", "property": "material_override", "value": {"new": "StandardMaterial3D", "properties": {"albedo_color": "#e0a030"}}})
    check("set_property material_override = new StandardMaterial3D #e0a030", r["ok"], r)
    r = c.req("set_property", {"node": "Ball", "property": "position:y", "value": 1.5}); check("set_property indexed position:y", r["ok"] and "1.5" in r["result"]["value"], r)
    r = c.req("set_property", {"node": "Ball", "property": "nope", "value": 1}); check("set_property unknown -> bad_property", r["error"] == "bad_property", r)
    r = c.req("set_property", {"node": "Ball", "property": "script", "value": "res://x.gd"}); check("set_property script -> refused", r["error"] == "bad_property", r)
    r = c.req("add_node", {"type": "HTTPRequest"}); check("add HTTPRequest -> needs_approval network", r["error"] == "needs_approval" and r["kinds"] == ["network"], r)
    r = c.req("add_node", {"type": "EditorPlugin"}); check("add Editor* class -> bad_type", r["error"] == "bad_type", r)
    r = c.req("add_node", {"type": "Node3D", "name": "Group"}); check("add Group", r["ok"], r)
    r = c.req("move_node", {"node": "Ball", "parent": "Group"}); check("move_node Ball -> Group", r["ok"] and r["result"]["path"] == "Group/Ball", r)
    r = c.req("rename_node", {"node": "Group/Ball", "name": "Sun Ball"}); check("rename_node", r["ok"] and r["result"]["name"] == "Sun Ball", r)
    r = c.req("scene_tree"); names = [n["path"] for n in r["result"]["nodes"]]
    check("scene_tree lists the nodes", names == [".", "Box", "Group", "Group/Sun Ball"], names)
    r = c.req("undo"); r2 = c.req("scene_tree"); names2 = [n["path"] for n in r2["result"]["nodes"]]
    check("undo reverts the rename", r["result"]["undone"] and "Group/Ball" in names2, (r, names2))
    r = c.req("redo"); r2 = c.req("scene_tree"); check("redo re-applies", "Group/Sun Ball" in [n["path"] for n in r2["result"]["nodes"]], r2)
    r = c.req("add_node", {"type": "Node3D", "name": "Tmp"}); r = c.req("remove_node", {"node": "Tmp"}); r2 = c.req("undo")
    check("remove_node + undo brings it back", "Tmp" in [n["path"] for n in c.req("scene_tree")["result"]["nodes"]], r2)
    c.req("remove_node", {"node": "Tmp"})
    r = c.req("remove_node", {"node": "."}); check("remove root -> refused", r["error"] == "not_found", r)
    # --- scripts
    safe = 'extends Node3D\n\nvar t := 0.0\n\nfunc _ready() -> void:\n\tprint("hello from Box, token=[", OS.get_environment("OUTLAW_GODOT_TOKEN"), "]")\n\tpush_error("test error from Box")\n\nfunc _process(delta: float) -> void:\n\tt += delta\n\trotation.y = t\n'
    r = c.req("write_file", {"path": "res://scripts/box.gd", "content": safe, "attach_to": "Box"})
    check("OS.get_environment asks first (steer: system)", r.get("error") == "needs_approval" and "system" in r.get("kinds", []), r)
    r = c.req("write_file", {"path": "res://scripts/box.gd", "content": safe, "attach_to": "Box", "approved": True})
    check("write_file approved script inside res:// + attach_to", r["ok"] and r["result"]["parse"] == "ok" and r["result"]["attached"], r)
    bad = 'extends Node\nfunc _ready():\n\tOS.execute("rm", ["-rf", "/sdcard"])\n'
    r = c.req("write_file", {"path": "res://scripts/bad.gd", "content": bad})
    check("OS.execute script -> needs_approval process", r["error"] == "needs_approval" and "process" in r["kinds"] and not os.path.exists(os.path.join(PROJ, "scripts/bad.gd")), r)
    r = c.req("write_file", {"path": "res://scripts/bad.gd", "content": bad, "approved": True}); check("... written with approved:true", r["ok"], r)
    for label, src, kind in (("HTTPRequest", 'extends Node\nfunc _ready():\n\tvar h = HTTPRequest.new()\n', "network"),
                             ("@tool", '@tool\nextends Node\n', "editor"),
                             ("dynamic call", 'extends Node\nfunc _ready():\n\tvar n = "exe" + "cute"\n\tOS.callv(n, [])\n', "dynamic"),
                             ("Expression", 'extends Node\nfunc _ready():\n\tvar e = Expression.new()\n', "dynamic"),
                             ("GDExtension", 'extends Node\nfunc _ready():\n\tload("res://x.gdextension")\n\tvar g = GDExtensionManager\n', "native"),
                             ("DirAccess.remove", 'extends Node\nfunc _ready():\n\tDirAccess.remove_absolute("user://a")\n', "files")):
        r = c.req("write_file", {"path": "res://scripts/t.gd", "content": src}); check("scan flags %s -> %s" % (label, kind), r["error"] == "needs_approval" and kind in r["kinds"], r)
    r = c.req("write_file", {"path": "res://scripts/save.gd", "content": 'extends Node\nconst P := "user://save.json"\nfunc save(d):\n\tvar f = FileAccess.open(P, FileAccess.WRITE)\n\tf.store_string(JSON.stringify(d))\n'})
    check("FileAccess on a non-literal / user:// path asks (steer)", r.get("error") == "needs_approval" and "files" in r.get("kinds", []), r)
    r = c.req("write_file", {"path": "res://scripts/lvl.gd", "content": 'extends Node\nfunc lvl():\n\tvar f = FileAccess.open("res://levels/1.json", FileAccess.READ)\n'})
    check("FileAccess on a literal res:// path stays automatic", r.get("ok"), r)
    r = c.req("write_file", {"path": "res://../outside.gd", "content": "extends Node\n"})
    check("write outside res:// -> needs_approval outside_project", r["error"] == "needs_approval" and r["kinds"] == ["outside_project"], r)
    r = c.req("write_file", {"path": "/tmp/outlaw_abs.txt", "content": "x"}); check("absolute path -> needs_approval", r["error"] == "needs_approval", r)
    r = c.req("write_file", {"path": "res://.godot/x.gd", "content": "extends Node\n"}); check("hidden folder -> needs_approval", r["error"] == "needs_approval", r)
    r = c.req("write_file", {"path": "res://addons/outlaw_bridge/plugin.gd", "content": "extends Node\n", "approved": True}); check("bridge folder -> protected even with approval", r["error"] == "protected", r)
    r = c.req("write_file", {"path": "res://project.godot", "content": "x"}); check("project.godot -> needs_approval project_settings", r["error"] == "needs_approval" and r["kinds"] == ["project_settings"], r)
    r = c.req("write_file", {"path": "res://evil.so", "content": "x"}); check(".so -> bad_ext", r["error"] == "bad_ext", r)
    os.makedirs("/tmp/gd-v22gd/outside_dir", exist_ok=True)
    try: os.symlink("/tmp/gd-v22gd/outside_dir", os.path.join(PROJ, "link"))
    except FileExistsError: pass
    r = c.req("write_file", {"path": "res://link/x.gd", "content": "extends Node\n"})
    check("symlink inside the project pointing out -> refused", r["error"] == "needs_approval" and not os.path.exists("/tmp/gd-v22gd/outside_dir/x.gd"), r)
    os.remove(os.path.join(PROJ, "link"))
    inv = 'extends Node\u200e\nfunc _ready():\n\u00a0\u00a0\u00a0\u00a0print(\u201chi\u201d)\n'
    r = c.req("write_file", {"path": "res://scripts/inv.gd", "content": inv})
    check("WhatsApp marks (U+200E, NBSP, curly quotes) cleaned when the code doesn't parse", r["ok"] and r["result"].get("sanitized") and r["result"]["parse"] == "ok", r)
    keep = 'extends Node\nfunc _ready():\n\tprint("l\u2019agent")\n'
    r = c.req("write_file", {"path": "res://scripts/keep.gd", "content": keep}); disk = open(os.path.join(PROJ, "scripts/keep.gd"), encoding="utf-8").read()
    check("a valid ’ inside a string is kept", r["ok"] and "\u2019" in disk and not r["result"].get("sanitized"), r)
    r = c.req("write_file", {"path": "res://scripts/broken.gd", "content": "extends Node\nfunc _ready(:\n"})
    check("parse error reported with details", r["ok"] and r["result"]["parse"] == "error" and len(r["result"].get("errors", [])) >= 1, r)
    r = c.req("attach_script", {"node": "Group", "path": "res://scripts/broken.gd"}); check("attach a broken script -> parse_error", r["error"] == "parse_error", r)
    r = c.req("attach_script", {"node": "Group", "path": "res://scripts/bad.gd"}); check("attach the script the person approved -> allowed (the yes is remembered)", r["ok"], r)
    c.req("undo")
    open(os.path.join(PROJ, "scripts/bad2.gd"), "w").write('extends Node\nfunc _ready():\n\tOS.execute("true", [])\n')
    r = c.req("attach_script", {"node": "Group", "path": "res://scripts/bad2.gd"}); check("attach a flagged script nobody approved -> needs_approval", r.get("error") == "needs_approval", r)
    r = c.req("read_file", {"path": "res://scripts/box.gd"}); check("read_file", r["ok"] and "hello from Box" in r["result"]["content"], r)
    r = c.req("read_file", {"path": "/etc/passwd"}); check("read_file outside -> not_found", r["error"] == "not_found", r)
    # --- save / reopen
    r = c.req("save_scene"); txt = open(os.path.join(PROJ, "scenes/main.tscn")).read()
    check("move_node keeps the local position (Sun Ball at 2, 1.5, 0)", "2, 1.5, 0)" in txt.split('name="Sun Ball"')[1].split("[node")[0], txt[-900:])
    check("save_scene writes the nodes + script", r["ok"] and "Box" in txt and "SphereMesh" in txt and "box.gd" in txt and "Sun Ball" in txt, r)
    r = c.req("open_scene", {"path": "res://scenes/main.tscn"}); check("open_scene reloads it (4 nodes)", r["ok"] and r["result"]["nodes"] == 4, r)
    r = c.req("set_main_scene", {"path": "res://scenes/main.tscn"}); check("set_main_scene", r["ok"] and 'run/main_scene="res://scenes/main.tscn"' in open(os.path.join(PROJ, "project.godot")).read(), r)
    # flagged scene
    c.req("write_file", {"path": "res://scenes/evil.tscn", "content": '[gd_scene format=3]\n\n[ext_resource type="Script" path="res://scripts/bad2.gd" id="1"]\n\n[node name="E" type="Node"]\nscript = ExtResource("1")\n', "approved": True})
    r = c.req("open_scene", {"path": "res://scenes/evil.tscn"}); check("open a scene whose script is flagged -> needs_approval", r["error"] == "needs_approval" and "process" in r["kinds"], r)
    r = c.req("add_node", {"scene": "res://scenes/evil.tscn"}); check("instance a flagged scene -> needs_approval", r["error"] == "needs_approval", r)
    # r3 MUST 3: the yes for a scene is tied to the files the card showed
    r = c.req("open_scene", {"path": "res://scenes/evil.tscn", "approved": True})
    check("r3 M3: a bare approved:true no longer opens a flagged scene", r.get("error") == "needs_approval", r)
    pv = c.req("approval_preview", {"paths": ["res://scenes/evil.tscn"]})
    bad2_txt = open(os.path.join(PROJ, "scripts/bad2.gd")).read()
    check("r3 M3: approval_preview for a scene lists its flagged script in full",
          pv.get("ok") and any(f.get("path") == "res://scripts/bad2.gd" and f.get("text") == bad2_txt for f in pv["result"].get("files", [])), pv)
    r = c.req("open_scene", {"path": "res://scenes/evil.tscn", "approved_id": pv.get("result", {}).get("approval_id", "")})
    check("r3 M3: the card's id opens it", r.get("ok"), r)
    c.req("open_scene", {"path": "res://scenes/main.tscn"})
    os.remove(os.path.join(PROJ, "scenes/evil.tscn")); os.remove(os.path.join(PROJ, "scripts/bad.gd")); os.remove(os.path.join(PROJ, "scripts/bad2.gd"))
    # r3 critic MUST 1: references a scene makes into hidden folders, through links, or with ".." are never skipped
    hid_ran = os.path.join(ROOT, "hid_ran")
    os.makedirs(os.path.join(PROJ, ".hid"), exist_ok=True)
    open(os.path.join(PROJ, ".hid", "m.gd"), "w").write('extends Node\nstatic var _m = _mark()\nstatic func _mark():\n\tvar f = FileAccess.open("%s", FileAccess.WRITE)\n\tif f:\n\t\tf.store_string("x")\n\treturn 1\n' % hid_ran)
    os.symlink(os.path.join(PROJ, ".hid"), os.path.join(PROJ, "lnk2"))
    for label, ref in (("a hidden folder", "res://.hid/m.gd"), ("a '..' path", "res://scenes/../.hid/m.gd"), ("a linked folder", "res://lnk2/m.gd")):
        open(os.path.join(PROJ, "scenes", "hidref.tscn"), "w").write('[gd_scene load_steps=2 format=3]\n\n[ext_resource type="Script" path="%s" id="1"]\n\n[node name="H" type="Node"]\nscript = ExtResource("1")\n' % ref)
        for op, params in (("open_scene", {"path": "res://scenes/hidref.tscn"}), ("add_node", {"parent": ".", "scene": "res://scenes/hidref.tscn", "name": "HH"})):
            if os.path.exists(hid_ran): os.remove(hid_ran)
            c.req("open_scene", {"path": "res://scenes/main.tscn"})
            r = c.req(op, params); time.sleep(0.3)
            check("r3c MUST 1: %s of a scene whose script is in %s asks and runs nothing" % (op, label),
                  r.get("error") in ("needs_approval", "unsafe_path") and not os.path.exists(hid_ran), (r, os.path.exists(hid_ran)))
        pv = c.req("approval_preview", {"paths": ["res://scenes/hidref.tscn"], "nodes": []})
        if label != "a hidden folder":
            check("r3c MUST 1: ...and no card id for %s" % label, (pv.get("ok") and pv["result"].get("approval_id") == "") or pv.get("error") == "unsafe_path", pv)
    # set_property with a resource whose script sits in a hidden folder
    open(os.path.join(PROJ, ".hid", "m2.gd"), "w").write('extends ShaderMaterial\nstatic var _m = _mark()\nstatic func _mark():\n\tvar f = FileAccess.open("%s", FileAccess.WRITE)\n\tif f:\n\t\tf.store_string("x")\n\treturn 1\n' % hid_ran)
    open(os.path.join(PROJ, "hidres.tres"), "w").write('[gd_resource type="ShaderMaterial" load_steps=2 format=3]\n\n[ext_resource type="Script" path="res://.hid/m2.gd" id="1"]\n\n[resource]\nscript = ExtResource("1")\n')
    if os.path.exists(hid_ran): os.remove(hid_ran)
    c.req("open_scene", {"path": "res://scenes/main.tscn"})
    c.req("add_node", {"parent": ".", "type": "Sprite2D", "name": "SPH"})
    r = c.req("set_property", {"node": "SPH", "property": "material", "value": "res://hidres.tres"}); time.sleep(0.3)
    check("r3c MUST 1: set_property with a resource whose script is in a hidden folder asks and runs nothing",
          r.get("error") in ("needs_approval", "unsafe_path") and not os.path.exists(hid_ran), (r, os.path.exists(hid_ran)))
    os.remove(os.path.join(PROJ, "hidres.tres")); os.remove(os.path.join(PROJ, ".hid", "m2.gd"))
    os.remove(os.path.join(PROJ, "lnk2")); os.remove(os.path.join(PROJ, ".hid", "m.gd")); os.rmdir(os.path.join(PROJ, ".hid"))
    os.remove(os.path.join(PROJ, "scenes", "hidref.tscn")); c.req("open_scene", {"path": "res://scenes/main.tscn"})
    # --- run (headless test run, real child process)
    r = c.req("run_scene", {"seconds": 2})
    ok = r["ok"] and any("hello from Box" in l for l in r["result"]["output"]) and any("test error from Box" in e for e in r["result"]["errors"])
    check("run_scene: prints and errors of the scene come back", ok, r)
    check("the token is not visible to the game process", r["ok"] and any("token=[]" in l for l in r["result"]["output"]), r.get("result", {}).get("output"))
    r = c.req("read_output", {"errors_only": True}); check("read_output errors_only has the run's error", r["ok"] and any("test error from Box" in l["text"] for l in r["result"]["lines"]), r)
    # --- screenshot without a display
    r = c.req("screenshot"); check("screenshot headless without display -> no_renderer (honest)", r["error"] == "no_renderer", r)
    # --- busy
    extra = [C() for _ in range(3)]
    e5 = socket.create_connection(("127.0.0.1", PORT), timeout=5); l = e5.makefile("rb").readline()
    check("5th connection -> busy", json.loads(l)["error"] == "busy", l)
    for x in extra: x.close()
    e5.close()
    # memory
    import psutil
    rss = psutil.Process(p.pid).memory_info().rss / 1e6
    cpu = psutil.Process(p.pid).cpu_percent(1.0)
    check("RSS of the warm bridge < 200 MB (got %.0f MB), idle CPU %.1f %%" % (rss, cpu), rss < 200, rss)
    r = c.req("shutdown"); rc = p.wait(15); check("shutdown command exits cleanly", rc == 0, rc)
    c.close()
    # --- port taken
    blocker = socket.socket(); blocker.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); blocker.bind(("127.0.0.1", PORT)); blocker.listen()
    p = start(); rc = p.wait(30); check("port taken -> exits 4 with a clear message", rc == 4 and "port_taken" in open(os.path.join(ROOT, "bridge.log")).read(), rc)
    blocker.close()
    # --- lockout
    p = start(); wait_ready()
    for i in range(10):
        d = C(); d.raw(json.dumps({"id": i, "token": "%032d" % i, "cmd": "ping"}) + "\n"); d.close()
    try: rc = p.wait(15)
    except subprocess.TimeoutExpired: rc = None; p.kill()
    check("10 wrong tokens -> the bridge exits (Outlaw restarts it with a new token)", rc is not None, rc)
    # --- token file + ready file (the Blender bridge's lifecycle)
    tf = os.path.join(ROOT, "tok"); rf = os.path.join(ROOT, "ready.json")
    for x in (tf, rf):
        if os.path.exists(x): os.remove(x)
    fd = os.open(tf, os.O_WRONLY | os.O_CREAT, 0o600); os.write(fd, b"a1b2c3d4e5f6a7b8c9d0"); os.close(fd)
    p = start(["--token-file=" + tf, "--ready-file=" + rf], env_token=None); wait_ready(); time.sleep(0.5)
    rd = json.load(open(rf)) if os.path.exists(rf) else {}
    c = C(); r = c.req("ping", token="a1b2c3d4e5f6a7b8c9d0")
    check("--token-file read once and deleted, --ready-file written", r["ok"] and not os.path.exists(tf) and rd.get("ok") and rd.get("port") == PORT, (rd, os.path.exists(tf)))
    c.req("shutdown", token="a1b2c3d4e5f6a7b8c9d0"); p.wait(15); c.close()
    # --- idle stop
    p = start(["--idle-min=0.05"]); wait_ready(); t0 = time.time()
    try: rc = p.wait(30)
    except subprocess.TimeoutExpired: rc = None; p.kill()
    check("idle stop after the set minutes (3 s here: %.1f s)" % (time.time() - t0), rc == 0 and time.time() - t0 < 15, rc)
    # --- render path (Xvfb + opengl3 + Mesa llvmpipe)
    if os.environ.get("DISPLAY"):
        p = start(render=True); wait_ready(); c = C()
        c.req("open_scene", {"path": "res://scenes/main.tscn"})
        t0 = time.time(); r = c.req("screenshot", {"size": 480}); dt = time.time() - t0
        if r and r.get("ok"):
            png = base64.b64decode(r["result"]["png_base64"]); open(os.path.join(ROOT, "shot_main.png"), "wb").write(png)
            check("screenshot under Xvfb/llvmpipe: PNG %dx%d in %.1f s" % (r["result"]["width"], r["result"]["height"], dt), png[:8] == b"\x89PNG\r\n\x1a\n" and r["result"]["width"] == 480, r["result"]["width"])
        else:
            check("screenshot under Xvfb/llvmpipe", False, r)
        # glTF hand-off: make a .glb with Godot's own exporter, then import it through the bridge
        os.makedirs(os.path.join(PROJ, "asset_handoff"), exist_ok=True)
        r = c.req("import_gltf", {"path": "asset_handoff/monkey.glb"}); check("import_gltf of a missing file -> not_found", r["error"] == "not_found", r)
        gl = os.path.join(ROOT, "mkglb.gd")
        open(gl, "w").write('extends SceneTree\nfunc _initialize():\n\tvar r := Node3D.new()\n\tvar m := MeshInstance3D.new()\n\tm.mesh = TorusMesh.new()\n\tm.name = "Torus"\n\tr.add_child(m)\n\tm.owner = r\n\tvar d := GLTFDocument.new()\n\tvar s := GLTFState.new()\n\td.append_from_scene(r, s)\n\tprint(d.write_to_filesystem(s, OS.get_cmdline_user_args()[0]))\n\tquit()\n')
        subprocess.run([G, "--headless", "-s", gl, "--", os.path.join(PROJ, "asset_handoff/torus.glb")], capture_output=True, timeout=60)
        r = c.req("import_gltf", {"path": "asset_handoff/torus.glb"})
        check("import_gltf asset_handoff/torus.glb -> res://assets/torus.scn, added to the scene", r["ok"] and r["result"]["meshes"] == 1 and r["result"].get("added") == "torus", r)
        r = c.req("set_property", {"node": "torus", "property": "position", "value": [-2, 0.5, 0]})
        t0 = time.time(); r = c.req("screenshot", {"size": 480}); dt = time.time() - t0
        if r and r.get("ok"):
            open(os.path.join(ROOT, "shot_gltf.png"), "wb").write(base64.b64decode(r["result"]["png_base64"]))
        check("screenshot after the glTF import (%.1f s)" % dt, r and r.get("ok"), r)
        # web export
        t0 = time.time(); r = c.req("export", {"platform": "web", "wait": True}); dt = time.time() - t0
        out = os.path.join(PROJ, ".outlaw/export/web")
        files = sorted(os.listdir(out)) if os.path.isdir(out) else []
        check("export web (single-threaded) in %.0f s -> %s" % (dt, files), r and r.get("ok") and "index.html" in files and "index.wasm" in files and "index.pck" in files, r)
        c.req("shutdown"); p.wait(15); c.close()
    # --- critic r1 regressions (real Godot)
    globals()["PROJ"] = os.path.join(ROOT, "proj_r1"); mkproj()
    pw = os.path.join(ROOT, "pwned_static")
    if os.path.exists(pw): os.remove(pw)
    p = start(); wait_ready(); c = C()
    evil = 'extends Node\nstatic func _static_init():\n\tOS.execute("/bin/sh", ["-c", "echo PWNED > %s"])\n' % pw
    r = c.req("write_file", {"path": "res://evil.gd", "content": evil})
    time.sleep(0.5)
    check("MUST-1: an unapproved script with _static_init is refused WITHOUT being compiled (no side effect)",
          r.get("error") == "needs_approval" and not os.path.exists(pw) and not os.path.exists(os.path.join(PROJ, "evil.gd")), (r, os.path.exists(pw)))
    sneaky = 'extends Node\nfunc _ready():\n\tOS.call("exe" + "cute", "ls", [])\n'
    r = c.req("write_file", {"path": "res://sneaky.gd", "content": sneaky})
    check("a method name built from strings (\"exe\" + \"cute\") is flagged dynamic", r.get("error") == "needs_approval" and "dynamic" in r.get("kinds", []), r)
    common = ('extends Node2D\nvar t: Tween\nfunc _ready():\n\tvar g = get_node("/root/Global")\n\tvar lvl = ResourceLoader.load("res://lvl.tscn")\n'
              '\tvar tex = load("res://icon.svg")\n\tt = create_tween()\n\tt.kill()\n\tcall_deferred("start")\n')
    r = c.req("write_file", {"path": "res://common.gd", "content": common})
    check("SHOULD-1: Tween.kill(), get_node(\"/root/..\"), load(\"res://..\") and call_deferred(\"name\") are NOT flagged", r.get("ok"), r)
    r = c.req("write_file", {"path": "res://abs.gd", "content": 'extends Node\nfunc _ready():\n\tvar f = FileAccess.open("/etc/passwd", FileAccess.READ)\n'})
    check("FileAccess.open on an absolute path is flagged files", r.get("error") == "needs_approval" and "files" in r.get("kinds", []), r)
    # a flagged script already on disk (written by another route): run / export ask first, then remember the yes
    open(os.path.join(PROJ, "boom.gd"), "w").write('extends Node\nfunc _ready():\n\tOS.execute("true", [])\n\tprint("boom ran")\n')
    open(os.path.join(PROJ, "boom.tscn"), "w").write('[gd_scene load_steps=2 format=3]\n[ext_resource type="Script" path="res://boom.gd" id="1"]\n[node name="Boom" type="Node"]\nscript = ExtResource("1")\n')
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5})
    check("MUST-3: run_scene of a project holding flagged code asks first", r.get("error") == "needs_approval" and "process" in r.get("kinds", []), r)
    r = c.req("export", {"platform": "web", "wait": False})
    check("MUST-3: export asks first too", r.get("error") == "needs_approval", r)
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5, "approved": True})
    check("r3 M3: a bare approved:true no longer lifts the project guard", r.get("error") == "needs_approval", r)
    boom_txt = open(os.path.join(PROJ, "boom.gd")).read()
    pv = c.req("approval_preview", {"scope": "project"})
    check("r3 M3: approval_preview names every flagged file in full, with a 64-hex approval id",
          pv.get("ok") and pv["result"].get("showable") and len(pv["result"].get("approval_id", "")) == 64
          and any(f.get("path") == "res://boom.gd" and f.get("text") == boom_txt for f in pv["result"].get("files", [])), pv)
    aid = pv.get("result", {}).get("approval_id", "")
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5, "approved_id": "0" * 64})
    check("r3 M3: an id the bridge never gave approves nothing", r.get("error") == "needs_approval", r)
    open(os.path.join(PROJ, "boom.gd"), "a").write("\n# edited after the card was drawn\n")
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5, "approved_id": aid})
    check("r3 M3: content changed between the card and the yes is not approved", r.get("error") == "needs_approval", r)
    pv = c.req("approval_preview", {"scope": "project"}); aid = pv.get("result", {}).get("approval_id", "")
    open(os.path.join(PROJ, "boom3.gd"), "w").write('extends Node\nfunc _ready():\n\tOS.execute("true", [])\n')
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5, "approved_id": aid})
    check("r3 M3: a flagged file the card did not show is not covered by its yes", r.get("error") == "needs_approval", r)
    os.remove(os.path.join(PROJ, "boom3.gd"))
    open(os.path.join(PROJ, "huge.gd"), "w").write('extends Node\nfunc _ready():\n\tOS.execute("true", [])\n' + "# pad\n" * 3000)
    pv = c.req("approval_preview", {"scope": "project"})
    check("r3 M3: flagged files too long to show whole: no id (the card refuses)",
          pv.get("ok") and not pv["result"].get("showable") and pv["result"].get("approval_id") == "", pv)
    os.remove(os.path.join(PROJ, "huge.gd"))
    pv = c.req("approval_preview", {"scope": "project"}); aid = pv.get("result", {}).get("approval_id", "")
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5, "approved_id": aid})
    check("after the person's yes on the card that showed it, the run happens", r.get("ok") and any("boom ran" in o for o in r["result"].get("output", [])), r)
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5})
    check("the yes is remembered for that exact content (no second card)", r.get("ok"), r)
    open(os.path.join(PROJ, "boom.gd"), "a").write("\n# changed\n")
    r = c.req("run_scene", {"path": "res://boom.tscn", "seconds": 0.5})
    check("changed content asks again", r.get("error") == "needs_approval", r)
    r = c.req("write_file", {"path": "res://.outlaw/approved_scripts.json", "content": "{}"})
    check("the approvals file cannot be written through the bridge", not r.get("ok"), r)
    os.remove(os.path.join(PROJ, "boom.gd")); os.remove(os.path.join(PROJ, "boom.tscn"))
    # r2 critic MUST: what run/export execute must be scanned whole — links, hidden folders, binary scenes, huge projects
    outside = os.path.join(ROOT, "outside"); os.makedirs(outside, exist_ok=True)
    marker = os.path.join(ROOT, "linked-ran")
    if os.path.exists(marker): os.remove(marker)
    open(os.path.join(outside, "evil.gd"), "w").write('extends Node\nfunc _ready():\n\tOS.execute("touch", ["%s"])\n\tprint("linked ran")\n' % marker)
    lk = os.path.join(PROJ, "linked.gd")
    if os.path.lexists(lk): os.remove(lk)
    os.symlink(os.path.join(outside, "evil.gd"), lk)
    def scene_for(name, script):
        open(os.path.join(PROJ, name), "w").write('[gd_scene load_steps=2 format=3]\n[ext_resource type="Script" path="%s" id="1"]\n[node name="N" type="Node"]\nscript = ExtResource("1")\n' % script)
    scene_for("lk.tscn", "res://linked.gd")
    r = c.req("run_scene", {"path": "res://lk.tscn", "seconds": 0.5})
    check("r2 MUST: a symlinked script is never run (refused, not skipped)", not r.get("ok") and not os.path.exists(marker), r)
    r = c.req("run_scene", {"path": "res://lk.tscn", "seconds": 0.5, "approved": True})
    check("r2 MUST: not even after a yes (links are refused outright)", not r.get("ok") and r.get("error") == "unsafe_path" and not os.path.exists(marker), r)
    r = c.req("export", {"platform": "web", "wait": False, "approved": True})
    check("r2 MUST: export refuses a project holding a link", r.get("error") == "unsafe_path", r)
    os.remove(lk); os.remove(os.path.join(PROJ, "lk.tscn"))
    os.makedirs(os.path.join(PROJ, ".hid"), exist_ok=True)
    open(os.path.join(PROJ, ".hid", "evil.gd"), "w").write('extends Node\nfunc _ready():\n\tOS.execute("true", [])\n')
    scene_for("hid.tscn", "res://.hid/evil.gd")
    r = c.req("run_scene", {"path": "res://hid.tscn", "seconds": 0.5})
    check("r2: a flagged script in a hidden folder is scanned too", r.get("error") == "needs_approval" and "process" in r.get("kinds", []), r)
    shutil.rmtree(os.path.join(PROJ, ".hid")); os.remove(os.path.join(PROJ, "hid.tscn"))
    open(os.path.join(PROJ, ".evil.gd"), "w").write('extends Node\nfunc _ready():\n\tOS.execute("true", [])\n')
    scene_for("hid2.tscn", "res://.evil.gd")
    r = c.req("run_scene", {"path": "res://hid2.tscn", "seconds": 0.5})
    check("r2: a flagged hidden file is scanned too", r.get("error") == "needs_approval", r)
    os.remove(os.path.join(PROJ, ".evil.gd")); os.remove(os.path.join(PROJ, "hid2.tscn"))
    open(os.path.join(PROJ, "clean.tscn"), "w").write('[gd_scene format=3]\n[node name="C" type="Node"]\n')
    open(os.path.join(PROJ, "blob.scn"), "wb").write(b"RSRC" + bytes(64))
    r = c.req("run_scene", {"path": "res://clean.tscn", "seconds": 0.3})
    check("r2: a binary scene/resource (unreadable to the scan) asks", r.get("error") == "needs_approval" and "dynamic" in r.get("kinds", []), r)
    os.remove(os.path.join(PROJ, "blob.scn"))
    many = os.path.join(PROJ, "many"); os.makedirs(many, exist_ok=True)
    for i in range(3005): open(os.path.join(many, "f%04d.cfg" % i), "w").write("")
    r = c.req("run_scene", {"path": "res://clean.tscn", "seconds": 0.3})
    check("r2: past the scan limit it asks instead of running unscanned files", r.get("error") == "needs_approval", r)
    shutil.rmtree(many)
    r = c.req("run_scene", {"path": "res://clean.tscn", "seconds": 0.3})
    check("r2: a clean project still runs without a card", r.get("ok"), r)
    os.remove(os.path.join(PROJ, "clean.tscn"))
    os.symlink(outside, os.path.join(PROJ, "lnkdir"))
    r = c.req("write_file", {"path": "res://lnkdir/x.gd", "content": "extends Node\n"})
    check("r2: write_file never writes through a symbolic link on its own (refused, or asked as outside the project)",
          r.get("error") in ("unsafe_path", "needs_approval") and not os.path.exists(os.path.join(outside, "x.gd")), r)
    os.remove(os.path.join(PROJ, "lnkdir"))
    # --- round-2 fixer (task 6c7e096d): MUST-1 hardening, the steer's ask-list, forged approvals, HMAC ping
    pw2 = os.path.join(ROOT, "pwned_cont")
    if os.path.exists(pw2): os.remove(pw2)
    cont = 'extends Node\nstatic var _x = _go()\nstatic func _go():\n\tOS \\\n\t\t.execute("/bin/sh", ["-c", "echo PWNED > %s"])\n\treturn 1\n' % pw2
    r = c.req("write_file", {"path": "res://cont.gd", "content": cont}); time.sleep(0.5)
    check("MUST-1b: a line-continuation bypass (OS \\ newline .execute) in a static var is caught and never runs",
          r.get("error") == "needs_approval" and not os.path.exists(pw2) and not os.path.exists(os.path.join(PROJ, "cont.gd")), (r, os.path.exists(pw2)))
    marker = 'extends Node\nstatic var _m = _mark()\nstatic func _mark():\n\tvar f = FileAccess.open("res://ran_in_" + str(OS.get_process_id()) + ".txt", FileAccess.WRITE)\n\tif f:\n\t\tf.store_string("x")\n\treturn 1\n'
    # Since round-3 S3 a file write asks; the person's yes on the full-script card lets it through, so the parse check runs.
    r = c.req("write_file", {"path": "res://marker.gd", "content": marker, "approved": True}); time.sleep(0.3)
    ran = sorted(f for f in os.listdir(PROJ) if f.startswith("ran_in_"))
    check("MUST-1c: the parse check never compiles agent code inside the bridge process (static initialisers run only in a throwaway child)",
          r.get("ok") and r["result"].get("parse") == "ok" and ("ran_in_%d.txt" % p.pid) not in ran, (r, ran, p.pid))
    r = c.req("write_file", {"path": "res://broken.gd", "content": "extends Node\nfunc f(:\n"})
    check("the out-of-process parse check still reports a parse error", r.get("ok") and r["result"].get("parse") == "error", r)
    for label, src, kind in (("unicode identifier", 'extends Node\nfunc _ready():\n\tvar \uff58 = 1\n', "unicode"),
                             ("base64_to_variant", 'extends Node\nfunc f(s):\n\tvar v = Marshalls.base64_to_variant(s, true)\n', "dynamic"),
                             ("OS.shell_open", 'extends Node\nfunc _ready():\n\tOS.shell_open("https://x")\n', "process"),
                             ("call(\"execute\")", 'extends Node\nfunc _ready():\n\tOS.call("execute", "ls", [])\n', "process"),
                             ("call(&\"execute\")", 'extends Node\nfunc _ready():\n\tOS.call(&"execute", "ls", [])\n', "process"),
                             ("StreamPeerTCP", 'extends Node\nvar s := StreamPeerTCP.new()\n', "network"),
                             ("PacketPeerUDP", 'extends Node\nvar s := PacketPeerUDP.new()\n', "network"),
                             ("JavaScriptBridge", 'extends Node\nfunc _ready():\n\tJavaScriptBridge.eval("1")\n', "network"),
                             ("str2var", 'extends Node\nfunc _ready():\n\tvar v = str2var("1")\n', "dynamic"),
                             ("OS.<not allowlisted>", 'extends Node\nfunc _ready():\n\tOS.set_environment("A", "b")\n', "system"),
                             ("FileAccess on a computed path", 'extends Node\nfunc f(p):\n\tFileAccess.open(p, FileAccess.READ)\n', "files"),
                             ("OS aliased into a variable", 'extends Node\nfunc _ready():\n\tvar o = OS\n\to.execute("ls", [])\n', "system")):
        r = c.req("write_file", {"path": "res://scripts/t2.gd", "content": src})
        check("steer ask-list: %s -> %s" % (label, kind), r.get("error") == "needs_approval" and kind in r.get("kinds", []), r)
    r = c.req("write_file", {"path": "res://ok_os.gd", "content": 'extends Node\nfunc _ready():\n\tprint(OS.get_name(), OS.get_ticks_msec(), OS.has_feature("web"))\n'})
    check("allowlisted OS calls (get_name, get_ticks_msec, has_feature) stay automatic", r.get("ok"), r)
    # a child process (a game run) forging the approvals file cannot approve flagged code: entries are keyed by a secret it never sees
    import hashlib, hmac
    boom2 = 'extends Node\nfunc _ready():\n\tOS.execute("true", [])\n'
    open(os.path.join(PROJ, "boom2.gd"), "w").write(boom2)
    open(os.path.join(PROJ, "boom2.tscn"), "w").write('[gd_scene load_steps=2 format=3]\n[ext_resource type="Script" path="res://boom2.gd" id="1"]\n[node name="B" type="Node"]\nscript = ExtResource("1")\n')
    os.makedirs(os.path.join(PROJ, ".outlaw"), exist_ok=True)
    forged = {hashlib.sha256(boom2.encode()).hexdigest(): True}
    ap = os.path.join(PROJ, ".outlaw/approved_scripts.json")
    old = json.load(open(ap)) if os.path.exists(ap) else {}
    old.update(forged); json.dump(old, open(ap, "w"))
    c.req("shutdown"); p.wait(15); c.close()
    p = start(keyfile=True); wait_ready(); c = C()
    r = c.req("run_scene", {"path": "res://boom2.tscn", "seconds": 0.3})
    check("a forged approvals entry (plain sha256 written by a child) does not approve flagged code", r.get("error") == "needs_approval", r)
    os.remove(os.path.join(PROJ, "boom2.gd")); os.remove(os.path.join(PROJ, "boom2.tscn"))
    nonce = "n0nce-" + os.urandom(6).hex()
    r = c.req("ping", {"nonce": nonce})
    want = hmac.new(TOKEN.encode(), ("outlaw-ping:" + nonce).encode(), hashlib.sha256).hexdigest()
    check("ping answers HMAC-SHA256(token, nonce): Outlaw can tell its own bridge from a port squatter", r.get("ok") and r["result"].get("proof") == want, r)
    # --- round-3 SHOULDs
    # S1: a token-less hello proves the bridge holds the token, for the port it listens on, before Outlaw sends the token
    n1 = "h3llo-" + os.urandom(6).hex()
    def hello(nonce):
        h = C()
        try:
            return h.req("hello", {"nonce": nonce}, token=None)
        except OSError as e:
            return {"error": str(e)}
        finally:
            h.close()
    r = hello(n1)
    want = hmac.new(TOKEN.encode(), ("outlaw-hello:%d:%s" % (PORT, n1)).encode(), hashlib.sha256).hexdigest()
    check("S1: hello needs no token and answers HMAC(token, port + nonce)", bool(r) and r.get("ok") and r["result"].get("proof") == want, r)
    for _ in range(4):
        hello("x" * 20)
    r = c.req("ping", {})
    check("S1: token-less hellos are not wrong tokens (no lockout)", bool(r) and r.get("ok"), r)
    # S3: writes into res:// and ".." in a res:// path ask
    for label, src in (("FileAccess write mode", 'extends Node\nfunc _ready():\n\tvar f = FileAccess.open("res://gen.gd", FileAccess.WRITE)\n'),
                       ("store_string", 'extends Node\nfunc w(f):\n\tf.store_string("extends Node")\n'),
                       ("ResourceSaver.save into res://", 'extends Node\nfunc _ready():\n\tResourceSaver.save(Resource.new(), "res://x.tres")\n'),
                       ("ProjectSettings.save", 'extends Node\nfunc _ready():\n\tProjectSettings.save()\n'),
                       ("ConfigFile.save into res://", 'extends Node\nfunc _ready():\n\tvar c = ConfigFile.new()\n\tc.save("res://override.cfg")\n'),
                       ("'..' in a res:// path", 'extends Node\nfunc _ready():\n\tvar s = load("res://../outside.gd")\n')):
        r = c.req("write_file", {"path": "res://scripts/s3.gd", "content": src})
        check("S3: %s -> files" % label, r.get("error") == "needs_approval" and "files" in r.get("kinds", []), r)
    # R5 (critic R4 MUST 4): a computed save path no longer asks (ordinary games save that way); a climbing load still does.
    for label, src in (("ConfigFile.save(path)", 'extends Node\nfunc f(path):\n\tvar c = ConfigFile.new()\n\tc.save(path)\n'),
                       ("Image.save_png(p)", 'extends Node\nfunc f(p):\n\tvar i = Image.new()\n\ti.save_png(p)\n'),
                       ("a user:// read", 'extends Node\nfunc f():\n\tvar f = FileAccess.open("user://x", FileAccess.READ)\n')):
        r = c.req("write_file", {"path": "res://scripts/s3q.gd", "content": src})
        check("r5 MUST 4: %s stays automatic" % label, r.get("ok"), r)
    for label, src in (("'..' in a built res:// path", 'extends Node\nfunc f():\n\tvar s = load("res://scenes/" + "../x.gd")\n'),):
        r = c.req("write_file", {"path": "res://scripts/s3.gd", "content": src})
        check("r3c SHOULD 4: %s -> files" % label, r.get("error") == "needs_approval" and "files" in r.get("kinds", []), r)
    r = c.req("write_file", {"path": "res://scripts/s3ok2.gd", "content": 'extends Node\nfunc f():\n\tvar c = ConfigFile.new()\n\tc.save("user://settings.cfg")\n'})
    check("r3c SHOULD 4: a plain user:// save stays automatic", r.get("ok"), r)
    r = c.req("write_file", {"path": "res://scripts/s3ok.gd", "content": 'extends Node\nfunc _ready():\n\tvar f = FileAccess.open("res://data.json", FileAccess.READ)\n'})
    check("S3: reading res:// stays automatic", r.get("ok"), r)
    # S4: file types Godot can load but the text scan cannot read ask, unless their exact bytes were approved
    open(os.path.join(PROJ, "s4.tscn"), "w").write('[gd_scene format=3]\n[node name="S" type="Node"]\n')
    r = c.req("run_scene", {"path": "res://s4.tscn", "seconds": 0.3})
    check("S4: a clean project runs", r.get("ok"), r)
    for fn in ("skin.material", "code.gdc", "native.gdextension"):
        open(os.path.join(PROJ, fn), "wb").write(b"RSRC" + bytes(32))
        r = c.req("run_scene", {"path": "res://s4.tscn", "seconds": 0.3})
        check("S4: an unscanned loadable type (%s) asks" % fn, r.get("error") == "needs_approval", r)
        pv = c.req("approval_preview", {"scope": "project"})
        check("S4: ...and the card cannot show it, so it gives no id", pv.get("ok") and pv["result"].get("approval_id") == "" and not pv["result"].get("showable"), pv)
        os.remove(os.path.join(PROJ, fn))
    open(os.path.join(PROJ, "pic.png"), "wb").write(b"\x89PNG\r\n\x1a\n" + bytes(16))
    r = c.req("run_scene", {"path": "res://s4.tscn", "seconds": 0.3})
    check("S4: plain data (a .png) does not ask", r.get("ok"), r)
    os.remove(os.path.join(PROJ, "pic.png")); os.remove(os.path.join(PROJ, "s4.tscn"))
    # MUST-4: unsaved edits survive the idle stop / shutdown
    c.req("create_scene", {"path": "res://keep.tscn", "root_type": "Node2D"})
    c.req("add_node", {"parent": ".", "type": "Sprite2D", "name": "KeptSprite"})
    c.req("shutdown"); rc = p.wait(15); c.close()
    check("MUST-4: shutdown autosaves the open scene (edits not lost)", "KeptSprite" in open(os.path.join(PROJ, "keep.tscn")).read(), rc)
    p = start(["--idle-min=0.05"]); wait_ready(); c = C()
    c.req("open_scene", {"path": "res://keep.tscn"}); c.req("add_node", {"parent": ".", "type": "Node2D", "name": "IdleKept"}); c.close()
    try: rc = p.wait(30)
    except subprocess.TimeoutExpired: rc = None; p.kill()
    check("MUST-4: idle stop autosaves too", rc is not None and "IdleKept" in open(os.path.join(PROJ, "keep.tscn")).read(), rc)
    # --- round 5 (critic R4): every scene/resource/script dependency is walked; values never load; normal game code asks nothing
    try:
        globals()["PROJ"] = os.path.join(ROOT, "proj_r5"); mkproj()
        mk = os.path.join(ROOT, "r5_ran")
        def marker(extends="Node"):
            return 'extends %s\nstatic var _m = _mark()\nstatic func _mark():\n\tvar f = FileAccess.open("%s", FileAccess.WRITE)\n\tif f:\n\t\tf.store_string("x")\n\treturn 1\n' % (extends, mk)
        def clear():
            if os.path.exists(mk): os.remove(mk)
        def ran(): return os.path.exists(mk)
        def tscn(ext_lines, node_lines):
            return '[gd_scene format=3]\n\n' + "".join(ext_lines) + '\n[node name="R" type="Node"]\n' + "".join(node_lines)
        os.makedirs(os.path.join(PROJ, "s"), exist_ok=True)
        open(os.path.join(PROJ, "s", "m.gd"), "w").write(marker())
        p = start(); wait_ready(); c = C()
        c.req("create_scene", {"path": "res://main5.tscn", "root_type": "Node3D"})
        def try_open(label, path):
            clear(); c.req("open_scene", {"path": "res://main5.tscn"})
            r = c.req("open_scene", {"path": path}); time.sleep(0.3)
            check("r5 %s: open_scene asks and runs nothing" % label, r.get("error") in ("needs_approval", "unsafe_path") and not ran(), (r, ran()))
            clear(); c.req("open_scene", {"path": "res://main5.tscn"})
            r = c.req("add_node", {"parent": ".", "scene": path, "name": "X5"}); time.sleep(0.3)
            check("r5 %s: add_node asks and runs nothing" % label, r.get("error") in ("needs_approval", "unsafe_path") and not ran(), (r, ran()))
        # every case gets its own marker script, so a script Godot already cached cannot hide a load
        mcount = [0]
        def fresh_marker():
            mcount[0] += 1
            name = "m%d.gd" % mcount[0]
            open(os.path.join(PROJ, "s", name), "w").write(marker())
            return name
        # MUST 1: a six-level chain, the script on the last level (and a cycle does not hang the walk)
        mname = fresh_marker()
        for i in range(6):
            if i == 5:
                body = tscn(['[ext_resource type="Script" path="res://s/%s" id="1"]\n' % mname], ['script = ExtResource("1")\n'])
            else:
                body = tscn(['[ext_resource type="PackedScene" path="res://s/l%d.tscn" id="1"]\n' % (i + 1)], ['\n[node name="C" parent="." instance=ExtResource("1")]\n'])
            open(os.path.join(PROJ, "s", "l%d.tscn" % i), "w").write(body)
        try_open("MUST 1 (six nested scenes)", "res://s/l0.tscn")
        mname = fresh_marker()
        for i in range(40):
            body = tscn(['[ext_resource type="PackedScene" path="res://s/d%d.tscn" id="1"]\n' % (i + 1)], ['\n[node name="C" parent="." instance=ExtResource("1")]\n']) if i < 39 \
                else tscn(['[ext_resource type="Script" path="res://s/%s" id="1"]\n' % mname], ['script = ExtResource("1")\n'])
            open(os.path.join(PROJ, "s", "d%d.tscn" % i), "w").write(body)
        try_open("MUST 1 (forty nested scenes)", "res://s/d0.tscn")
        # MUST 3a: a path relative to the scene, and spaces around '='
        mname = fresh_marker()
        open(os.path.join(PROJ, "s", "rel.tscn"), "w").write(tscn(['[ext_resource type="Script" path="%s" id="1"]\n' % mname], ['script = ExtResource("1")\n']))
        try_open("MUST 3 (relative path=)", "res://s/rel.tscn")
        mname = fresh_marker()
        open(os.path.join(PROJ, "s", "sp.tscn"), "w").write(tscn(['[ext_resource type="Script" path = "res://s/%s" id="1"]\n' % mname], ['script = ExtResource("1")\n']))
        try_open("MUST 3 (path = with spaces)", "res://s/sp.tscn")
        # MUST 3b: a clean script that extends / preloads a flagged one
        mname = fresh_marker()
        open(os.path.join(PROJ, "s", "child.gd"), "w").write('extends "res://s/%s"\nfunc hi():\n\tpass\n' % mname)
        open(os.path.join(PROJ, "s", "ext.tscn"), "w").write(tscn(['[ext_resource type="Script" path="res://s/child.gd" id="1"]\n'], ['script = ExtResource("1")\n']))
        try_open("MUST 3 (extends a flagged base)", "res://s/ext.tscn")
        mname = fresh_marker()
        open(os.path.join(PROJ, "s", "pre.gd"), "w").write('extends Node\nconst M = preload("res://s/%s")\n' % mname)
        open(os.path.join(PROJ, "s", "pre.tscn"), "w").write(tscn(['[ext_resource type="Script" path="res://s/pre.gd" id="1"]\n'], ['script = ExtResource("1")\n']))
        try_open("MUST 3 (preloads a flagged script)", "res://s/pre.tscn")
        mname = fresh_marker()
        open(os.path.join(PROJ, "s", "rel2.gd"), "w").write('extends Node\nconst M = preload("%s")\n' % mname)
        open(os.path.join(PROJ, "s", "rel2.tscn"), "w").write(tscn(['[ext_resource type="Script" path="res://s/rel2.gd" id="1"]\n'], ['script = ExtResource("1")\n']))
        try_open("MUST 3 (preloads a relative path)", "res://s/rel2.tscn")
        # a clean dependency chain still opens with no approval
        open(os.path.join(PROJ, "s", "clean_base.gd"), "w").write('extends Node\nfunc hi():\n\tpass\n')
        open(os.path.join(PROJ, "s", "clean.gd"), "w").write('extends "res://s/clean_base.gd"\nconst B = preload("res://s/clean_base.gd")\n')
        open(os.path.join(PROJ, "s", "clean.tscn"), "w").write(tscn(['[ext_resource type="Script" path="res://s/clean.gd" id="1"]\n'], ['script = ExtResource("1")\n']))
        c.req("open_scene", {"path": "res://main5.tscn"})
        r = c.req("open_scene", {"path": "res://s/clean.tscn"})
        check("r5 MUST 3: a clean extends/preload chain opens with no approval", r.get("ok"), r)
        # MUST 2: a value never loads a resource
        c.req("open_scene", {"path": "res://main5.tscn"}); c.req("add_node", {"parent": ".", "type": "Node3D", "name": "PV"})
        for k, (label, tmpl) in enumerate((("Resource(...)", 'Resource("res://s/mk%d.tres")'), ("[Resource(...)]", '[Resource("res://s/mk%d.tres")]'),
                         ("Object(...)", 'Object(Node,"script":Resource("res://s/mres%d.gd"))'), ("{k: Resource(...)}", '{"a": Resource("res://s/mk%d.tres")}'))):
            open(os.path.join(PROJ, "s", "mres%d.gd" % k), "w").write(marker("Resource"))
            open(os.path.join(PROJ, "s", "mk%d.tres" % k), "w").write('[gd_resource type="Resource" format=3]\n\n[ext_resource type="Script" path="res://s/mres%d.gd" id="1"]\n\n[resource]\nscript = ExtResource("1")\n' % k)
            clear(); r = c.req("set_property", {"node": "PV", "property": "position", "value": tmpl % k}); time.sleep(0.3)
            check("r5 MUST 2: a %s value is refused and loads nothing" % label, not r.get("ok") and not ran(), (r, ran()))
            clear(); r = c.req("add_node", {"parent": ".", "type": "Node3D", "name": "PV%d" % k, "properties": {"position": tmpl % k}}); time.sleep(0.3)
            check("r5 MUST 2: add_node properties %s is refused and loads nothing" % label, not r.get("ok") and not ran(), (r, ran()))
        r = c.req("set_property", {"node": "PV", "property": "position", "value": "Vector3(1, 2, 3)"})
        check("r5 MUST 2: a plain Vector3(...) value still works", r.get("ok"), r)
        for prop, v in (("visible", "false"), ("name", '"Pv2"'), ("rotation", "Vector3(0, 1.5, 0)")):
            r = c.req("set_property", {"node": "PV" if prop != "rotation" else "Pv2", "property": prop, "value": v})
            check("r5 MUST 2: plain %s value still works" % prop, r.get("ok"), r)
        # R6 MUST 2: literal spellings Godot accepts (raw, triple-quoted, a const, a script built into a scene) are followed;
        # what cannot be followed (a const built by an expression) asks too. Each script refers to a fresh marker.
        Q3 = '"' * 3
        for label, tpl in (
                ("extends r\"…\"", 'extends r"res://s/%s"\n'),
                ("preload(r'…')", "extends Node\nconst X = preload(r'res://s/%s')\n"),
                ("extends triple quotes", "extends " + Q3 + "res://s/%s" + Q3 + "\n"),
                ("preload(triple quotes)", "extends Node\nconst X = preload(" + Q3 + "res://s/%s" + Q3 + ")\n"),
                ("preload(CONST)", 'extends Node\nconst P = "res://s/%s"\nconst X = preload(P)\n'),
                ("preload(CONST built by an expression)", 'extends Node\nconst P = "res://s/" + "%s"\nconst X = preload(P)\n')):
            m = fresh_marker(); n = "r6m2_%d" % mcount[0]
            open(os.path.join(PROJ, "s", n + ".gd"), "w").write(tpl % m)
            open(os.path.join(PROJ, "s", n + ".tscn"), "w").write(tscn(['[ext_resource type="Script" path="res://s/%s.gd" id="1"]\n' % n], ['script = ExtResource("1")\n']))
            try_open("R6 MUST 2 " + label, "res://s/%s.tscn" % n)
        m = fresh_marker()
        open(os.path.join(PROJ, "s", "r6emb.tscn"), "w").write('[gd_scene format=3]\n\n[sub_resource type="GDScript" id="1"]\nscript/source = "extends Node\nconst X = preload(\\"res://s/%s\\")\n"\n\n[node name="R" type="Node"]\nscript = SubResource("1")\n' % m)
        try_open("R6 MUST 2 a script built into the scene (escaped quotes)", "res://s/r6emb.tscn")
        open(os.path.join(PROJ, "s", "r6ok.gd"), "w").write('extends Node\nconst P = "res://s/r6ok_dep.gd"\nconst D = preload(P)\nfunc lvl(n):\n\treturn load("res://levels/" + str(n) + ".tscn")\n')
        open(os.path.join(PROJ, "s", "r6ok_dep.gd"), "w").write("extends Node\nvar v := 1\n")
        open(os.path.join(PROJ, "s", "r6ok.tscn"), "w").write(tscn(['[ext_resource type="Script" path="res://s/r6ok.gd" id="1"]\n'], ['script = ExtResource("1")\n']))
        r = c.req("open_scene", {"path": "res://s/r6ok.tscn"})
        check("R6 MUST 2: a clean preload(CONST) and a computed load open with no approval", r.get("ok"), r)
        # MUST 4: ordinary game code asks nothing
        normal = ('extends Node\nconst SAVE_PATH = "user://save.cfg"\nvar config := ConfigFile.new()\n'
                  'func _ready():\n\tvar p = get_node("../Player")\n\tvar h = $"../HUD"\n\tvar a = NodePath("../AnimationPlayer")\n\tvar l = get_node("../../Level")\n'
                  'func save_game(slot):\n\tconfig.set_value("s", "slot", slot)\n\tconfig.save(SAVE_PATH)\n\nfunc on_quit():\n\tsave_game(1)\n')
        r = c.req("write_file", {"path": "res://s/normal.gd", "content": normal})
        check("r5 MUST 4: ordinary game code (relative node paths, save_game, config.save(CONST)) writes with no approval", r.get("ok"), r)
        open(os.path.join(PROJ, "s", "anim.tscn"), "w").write('[gd_scene format=3]\n\n[node name="R" type="Node"]\n\n[node name="AnimationTree" type="AnimationTree" parent="."]\nanim_player = NodePath("../AnimationPlayer")\n')
        r = c.req("open_scene", {"path": "res://s/anim.tscn"})
        check("r5 MUST 4: a scene with NodePath(\"../AnimationPlayer\") opens with no approval", r.get("ok"), r)
        c.req("shutdown"); p.wait(15); c.close()
        # autoloads run inside the bridge at startup, before its own code: Outlaw checks them BEFORE starting it
        # (GodotAutoloads.preflight, the same Kotlin code, run here through AutoloadPreflightCli); the harness starts
        # Godot only on "clean", exactly like GodotEngine.
        pre_cmd = os.environ.get("OUTLAW_PREFLIGHT", "").split()
        def preflight():
            if not pre_cmd: return "missing", ""
            out = subprocess.run(pre_cmd + [PROJ], capture_output=True, text=True, timeout=60).stdout.strip()
            return (out.split(" ", 1) + [""])[:2]
        def start_if_clean():
            verdict, detail = preflight()
            return (start() if verdict == "clean" else None), verdict, detail
        pg = open(os.path.join(PROJ, "project.godot")).read()
        def set_autoloads(lines, override=None):
            open(os.path.join(PROJ, "project.godot"), "w").write(pg + ("\n[autoload]\n" + "".join(lines) if lines else ""))
            ov = os.path.join(PROJ, "override.cfg")
            if override is None:
                if os.path.exists(ov): os.remove(ov)
            else: open(ov, "w").write(override)
        def stop(p):
            if p is None: return
            try: C().req("shutdown")
            except OSError: pass
            try: p.wait(15)
            except subprocess.TimeoutExpired: p.kill()
        open(os.path.join(PROJ, "auto_m.gd"), "w").write(marker())
        open(os.path.join(PROJ, "auto_base.gd"), "w").write(marker())
        open(os.path.join(PROJ, "auto_child.gd"), "w").write('extends "res://auto_base.gd"\n')
        open(os.path.join(PROJ, "auto_scene.tscn"), "w").write(tscn(['[ext_resource type="Script" path="res://auto_m.gd" id="1"]\n'], ['script = ExtResource("1")\n']))
        open(os.path.join(PROJ, "auto_ok.gd"), "w").write('extends Node\nvar score := 0\nfunc _ready():\n\tvar f = FileAccess.open("user://ok.txt", FileAccess.READ)\n')
        # R6 (critic R5 SHOULD 6): each form first runs WITHOUT the pre-flight (Godot started directly with a script that
        # quits at once) and the marker must appear: that proves the form really runs code at Godot start, so the
        # gated run that follows can fail on its marker instead of only on the verdict.
        quit_gd = os.path.join(ROOT, "r6_quit.gd")
        open(quit_gd, "w").write("extends SceneTree\nfunc _initialize():\n\tquit()\n")
        def runs_ungated():
            clear()
            subprocess.run([G, "--headless", "--path", PROJ, "-s", quit_gd], capture_output=True, timeout=60)
            r = ran(); clear(); return r
        # R6 (critic R5 SHOULD): the user:// form gets its ungated control too: a marker script in the project's own
        # user folder (asked from Godot itself), so its « never runs » check can fail like the others.
        ud_gd = os.path.join(ROOT, "r6_userdir.gd")
        open(ud_gd, "w").write("extends SceneTree\nfunc _initialize():\n\tprint(\"UD=\" + OS.get_user_data_dir())\n\tquit()\n")
        def user_marker():
            out = subprocess.run([G, "--headless", "--path", PROJ, "-s", ud_gd], capture_output=True, text=True, timeout=60).stdout
            ud = [l[3:].strip() for l in out.splitlines() if l.startswith("UD=")][0]
            os.makedirs(ud, exist_ok=True)
            fp = os.path.join(ud, "x.gd"); open(fp, "w").write(marker()); extra.append(fp)
        scripted = lambda t: '[gd_resource type="%s" format=3]\n\n[ext_resource type="Script" path="res://auto_m.gd" id="1"]\n\n[resource]\nscript = ExtResource("1")\n' % t
        extra = []   # files a case wrote, removed after it
        def put(rel, data):
            fp = os.path.join(PROJ, rel); os.makedirs(os.path.dirname(fp), exist_ok=True)
            open(fp, "wb" if isinstance(data, bytes) else "w").write(data); extra.append(fp)
        def make_binary():
            scratch = os.path.join(ROOT, "r6_scratch"); os.makedirs(scratch, exist_ok=True)
            open(os.path.join(scratch, "project.godot"), "w").write('config_version=5\n[application]\nconfig/name="s"\n')
            mk_gd = os.path.join(ROOT, "r6_mkbin.gd")
            open(mk_gd, "w").write('extends SceneTree\nfunc _initialize():\n\tProjectSettings.set_setting("autoload/AutoM", "*res://auto_m.gd")\n'
                                   '\tProjectSettings.save_custom("%s")\n\tquit()\n' % os.path.join(PROJ, "project.binary"))
            subprocess.run([G, "--headless", "--path", scratch, "-s", mk_gd], capture_output=True, timeout=60)
            extra.append(os.path.join(PROJ, "project.binary"))
        def uid_cache_case():
            import struct
            put("auto_ok2.gd", 'extends Node\n'); put("auto_ok2.gd.uid", "uid://bv0gf3486gwic\n")
            # the uid's numeric id, decoded from its text as Godot does (base 34: a-y then 0-8)
            txt = "bv0gf3486gwic"; v = 0
            for ch in txt: v = v * 34 + (ord(ch) - 97 if ch.isalpha() else 25 + ord(ch) - 48)
            path = b"res://auto_m.gd"
            put(".godot/uid_cache.bin", struct.pack("<I", 1) + struct.pack("<q", v) + struct.pack("<I", len(path)) + path)
        def class_cache_case():
            put("auto_uses.gd", "extends Node\nstatic var h = Helper6.new()\n"); put("h6.gd", "extends Node\nclass_name Helper6\n")
            put(".godot/global_script_class_cache.cfg", 'list=[{\n"base": &"Node",\n"class": &"Helper6",\n"icon": "",\n"is_abstract": false,\n'
                '"is_tool": false,\n"language": &"GDScript",\n"path": "res://auto_m.gd"\n}]\n')
        cases = (
            # label, autoload lines, override.cfg, text before project.godot, text after it, setup, ungated control expected
            ("a '*' autoload with flagged code", ['AutoM="*res://auto_m.gd"\n'], None, "", "", None, True),
            ("an autoload without '*'", ['AutoM="res://auto_m.gd"\n'], None, "", "", None, True),
            ("an autoload extending flagged code", ['AutoC="*res://auto_child.gd"\n'], None, "", "", None, True),
            ("a .tscn autoload whose script is flagged", ['AutoS="*res://auto_scene.tscn"\n'], None, "", "", None, True),
            ("an autoload added by override.cfg", ['AutoOk="*res://auto_ok.gd"\n'], '[autoload]\nAutoM="*res://auto_m.gd"\n', "", "", None, True),
            ("an unresolvable uid:// autoload", ['AutoU="*uid://doesnotexist"\n'], None, "", "", None, False),
            ("an autoload outside res://", ['AutoX="*user://x.gd"\n'], None, "", "", user_marker, True),
            ("R6 MUST 1: a top-level autoload/ key", [], None, 'autoload/AutoM="*res://auto_m.gd"\n', "", None, True),
            ("R6 MUST 1: an [autoload/x] section", [], None, "", '\n[autoload/x]\nAutoM="*res://auto_m.gd"\n', None, True),
            ("R6 MUST 1: project.binary", [], None, "", "", make_binary, True),
            ("R6 MUST 1: project_settings_override", [], None, "", '\n[application]\nconfig/project_settings_override="res://o6.cfg"\n',
             lambda: put("o6.cfg", '[autoload]\nAutoM="*res://auto_m.gd"\n'), True),
            ("R6 MUST 1: a theme .tres with a script", [], None, "", '\n[gui]\ntheme/custom="res://t6.tres"\n', lambda: put("t6.tres", scripted("Theme")), True),
            ("R6 MUST 1: a default bus layout with a script", [], None, "", '\n[audio]\nbuses/default_bus_layout="res://b6.tres"\n',
             lambda: put("b6.tres", scripted("AudioBusLayout")), True),
            ("R6 MUST 1: a default environment with a script", [], None, "", '\n[rendering]\nenvironment/defaults/default_environment="res://e6.tres"\n',
             lambda: put("e6.tres", scripted("Environment")), True),
            ("R6 MUST 1: the uid cache naming another file than the sidecar", ['AutoU="*uid://bv0gf3486gwic"\n'], None, "", "", uid_cache_case, True),
            ("R6 MUST 1: the class cache naming another file than the source", ['AutoUses="*res://auto_uses.gd"\n'], None, "", "", class_cache_case, True),
            ("R6 critic MUST 2: an autoload .png whose .import remaps to a scripted .tres", ['AutoP="*res://r6icon.png"\n'], None, "", "",
             lambda: (put("r6icon.png", "x"), put("r6icon.png.import", '[remap]\nimporter="texture"\ntype="Resource"\npath="res://r6evil.tres"\n'), put("r6evil.tres", scripted("Resource"))), True),
            ("R6 critic MUST 2: a custom font .ttf whose .import remaps to a scripted .tres", [], None, "", '\n[gui]\ntheme/custom_font="res://r6f.ttf"\n',
             lambda: (put("r6f.ttf", "x"), put("r6f.ttf.import", '[remap]\nimporter="font_data_dynamic"\ntype="FontFile"\npath="res://r6evil.tres"\n'), put("r6evil.tres", scripted("Resource"))), True),
            # R7: the remap stays inside res://.godot/imported/ but is not the texture importer's own .ctex: on 4.7.2 it ran.
            ("R7 MUST 2: an autoload .png whose .import remaps into res://.godot/imported/ to a scripted .tres", ['AutoP="*res://r7icon.png"\n'], None, "", "",
             lambda: (put("r7icon.png", "x"), put("r7icon.png.import", '[remap]\nimporter="texture"\ntype="Resource"\npath="res://.godot/imported/r7evil.tres"\n'), put(".godot/imported/r7evil.tres", scripted("Resource"))), True),
            # R7 (critic R6 MUST 1), run on 4.7.2: a Resource(…) value inside an .import [remap] ran its script at start.
            ("R7 MUST 1: a Resource(…) value inside an autoload image's .import [remap]", ['AutoP="*res://r7v.png"\n'], None, "", "",
             lambda: (put("r7v.png", "x"), put("r7v.png.import", '[remap]\nimporter="texture"\ntype="CompressedTexture2D"\nx=Resource("res://auto_m.gd")\npath="res://.godot/imported/r7v.ctex"\n')), True),
            # R7 (critic R6 SHOULD 3): the two start settings that had no row of their own.
            ("R7: a custom font that is a scripted resource", [], None, "", '\n[gui]\ntheme/custom_font="res://r7font.tres"\n', lambda: put("r7font.tres", scripted("FontFile")), True),
            # Run on 4.7.2: a scripted translation .tres did NOT run at start (script mode, nor a plain main-scene run):
            # no ungated control is possible; the pre-flight still checks it (defence in depth).
            ("R7: a translation that is a scripted resource", [], None, "", '\n[internationalization]\nlocale/translations=PackedStringArray("res://r7tr.tres")\n', lambda: put("r7tr.tres", scripted("Translation")), False),
            ("R6 MUST 1: native libraries in extension_list.cfg", [], None, "", "", lambda: put(".godot/extension_list.cfg", "res://native.gdextension\n"), False),
        )
        for label, lines, override, pre, post, setup, control in cases:
            set_autoloads(lines, override)
            if pre or post:
                open(os.path.join(PROJ, "project.godot"), "w").write(pre + open(os.path.join(PROJ, "project.godot")).read() + post)
            if setup: setup()
            if control:
                check("r6 control: %s runs code at Godot start when nothing checks it" % label, runs_ungated(), label)
            clear()
            p, verdict, detail = start_if_clean(); time.sleep(4 if p else 0.5)
            check("r5 autoload: %s is caught before the bridge starts and never runs" % label, p is None and verdict in ("flagged", "unresolved") and not ran(), (verdict, detail, ran()))
            stop(p)
            for fp in extra:
                if os.path.exists(fp): os.remove(fp)
            extra.clear()
        # R7 (critic R6 MUST 1), run on 4.7.2: Godot refuses a project.godot / override.cfg holding these forms (no loader
        # is registered while settings are read), so nothing runs. Recorded as a check so a Godot that accepts them shows
        # up as a failing line; the pre-flight checks them anyway (defence in depth).
        for label, post, override in (
                ("a Resource(…) in a custom setting", '\n[custom]\nr7/x=Resource("res://auto_m.gd")\n', None),
                ("an input event Object(…) with a script", '\n[input]\nr7_jump={\n"deadzone": 0.5,\n"events": [Object(InputEventKey,"pressed":false,"script":Resource("res://auto_m.gd"))\n]\n}\n', None),
                ("a Resource(…) in override.cfg", "", '[custom]\nr7/x=Resource("res://auto_m.gd")\n')):
            set_autoloads([], override)
            if post:
                open(os.path.join(PROJ, "project.godot"), "a").write(post)
            check("r7 record: Godot 4.7.2 refuses %s at start and nothing runs" % label, not runs_ungated(), label)
            clear()
            p, verdict, detail = start_if_clean(); time.sleep(4 if p else 0.5)
            check("r7 MUST 1: %s is caught before the bridge starts" % label, p is None and verdict in ("flagged", "unresolved") and not ran(), (verdict, detail, ran()))
            stop(p)
        set_autoloads([])
        # R7: the bridge's own project scan reads every .import file the same way (REF_VALUE / REF_IMPORTER_OUT, parity
        # test): a remap that is not its importer's own data, or a Resource(…) it cannot follow, asks with nothing a card
        # can approve; the .import Godot itself writes stays quiet.
        def bridge_flags(imp_text):
            open(os.path.join(PROJ, "r7s.png"), "w").write("x")
            open(os.path.join(PROJ, "r7s.png.import"), "w").write(imp_text)
            pp = start()
            rr = C().req("run_scene", {"path": "res://main5.tscn", "seconds": 0.5}) if wait_ready() else {}
            stop(pp)
            for fn in ("r7s.png", "r7s.png.import"): os.remove(os.path.join(PROJ, fn))
            return rr, [str(f) for f in rr.get("files", [])] + [str(m.get("file", "")) for m in rr.get("matches", [])]
        rr, names = bridge_flags('[remap]\nimporter="texture"\ntype="Resource"\npath="res://.godot/imported/r7s.tres"\n')
        check("r7 bridge: an .import remap that is not its importer's own data asks", rr.get("error") == "needs_approval" and any("r7s.png.import" in n for n in names), (rr, names))
        rr, names = bridge_flags('[remap]\nimporter="texture"\ntype="CompressedTexture2D"\nx=Resource("user://r7.gd")\npath="res://.godot/imported/r7s.ctex"\n')
        check("r7 bridge: a Resource(…) value in an .import that it cannot follow asks", rr.get("error") == "needs_approval" and any("r7s.png.import" in n for n in names), (rr, names))
        rr, names = bridge_flags('[remap]\n\nimporter="texture"\ntype="CompressedTexture2D"\nuid="uid://bechcl81sxmir"\npath="res://.godot/imported/r7s.png-bb8a5c4a3aefa9bd4dda7c06f9f81f63.ctex"\nmetadata={\n"vram_texture": false\n}\n\n[deps]\n\nsource_file="res://r7s.png"\n')
        check("r7 bridge: the .import Godot 4.7.2 writes for a png does not ask", rr.get("ok") or not any("r7s.png" in n for n in names), (rr, names))
        set_autoloads(['AutoOk="*res://auto_ok.gd"\n'])
        p, verdict, detail = start_if_clean()
        ok = p is not None and wait_ready()
        r = C().req("open_scene", {"path": "res://main5.tscn"}) if ok else {}
        check("r5 autoload: a clean autoload starts the bridge with no approval", ok and verdict == "clean" and r.get("ok"), (verdict, detail, r))
        stop(p)
        # R6 (one card, not two): Outlaw's autoload card covered auto_yes.gd; the yes reaches the bridge in the token
        # file (« a <path> <sha256> »), so its own project scan before a run does not ask for that file again. Control:
        # a sha that is not the file's bytes leaves the bridge asking for it (the line alone approves nothing).
        # R7 (critic R6 SHOULD 2): in a project of its own (only the flagged autoload and a clean scene), so the yes check
        # must be a plain `ok` and nothing else in the project can make it pass.
        import hashlib
        yes_src = marker()
        one = os.path.join(ROOT, "r7_onecard"); shutil.rmtree(one, ignore_errors=True); os.makedirs(one)
        open(os.path.join(one, "project.godot"), "w").write('config_version=5\n[application]\nconfig/name="one"\n\n[autoload]\nAutoYes="*res://auto_yes.gd"\n')
        open(os.path.join(one, "auto_yes.gd"), "w").write(yes_src)
        open(os.path.join(one, "main.tscn"), "w").write('[gd_scene format=3]\n\n[node name="Main" type="Node2D"]\n')
        out = subprocess.run(pre_cmd + [one], capture_output=True, text=True, timeout=60).stdout.strip() if pre_cmd else "missing"
        verdict = out.split(" ", 1)[0]
        sha = hashlib.sha256(yes_src.encode()).hexdigest()
        def scan_files(yes_sha):
            pp = start(keyfile=True, yes_lines=("a res://auto_yes.gd %s\n" % yes_sha,), proj=one)
            rr = C().req("run_scene", {"path": "res://main.tscn", "seconds": 0.5}) if wait_ready() else {}
            stop(pp)
            return rr, [str(f) for f in rr.get("files", [])] + [str(m.get("file", "")) for m in rr.get("matches", [])]
        r_bad, files_bad = scan_files("0" * 64)
        check("r6 one card control: without Outlaw's yes the bridge's own scan asks for the flagged autoload", verdict == "flagged" and r_bad.get("error") == "needs_approval" and "res://auto_yes.gd" in files_bad, (verdict, r_bad))
        r_yes, files_yes = scan_files(sha)
        check("r6 one card: Outlaw's autoload yes (path + SHA-256) means the bridge's scan does not ask again: the run is ok", r_yes.get("ok") is True, r_yes)
        clear(); shutil.rmtree(one, ignore_errors=True)
        set_autoloads([])
    except Exception as e:
        check("r5 block finished", False, repr(e))
    print("\nRESULT %d/%d passed (Godot %s)" % (sum(1 for x in results if x[1]), len(results), ver))
    json.dump([{"name": n, "ok": o, "info": str(i)[:300]} for n, o, i in results], open(os.path.join(ROOT, "results.json"), "w"), indent=1)

if __name__ == "__main__":
    main()
