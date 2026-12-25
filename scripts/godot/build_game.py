#!/usr/bin/env python3
"""Builds a tiny 2D touch game THROUGH the bridge (what Outlaw's agent would send), then exports it."""
import json, os, socket, subprocess, sys, time, base64, shutil
G=os.environ["GODOT"]; BR=os.environ["BRIDGE"]; ROOT=os.environ["WORK"]; PROJ=os.path.join(ROOT,"game"); TOKEN="9f8e7d6c5b4a39281706f5e4d3c2b1a0"; PORT=9878
shutil.rmtree(PROJ, ignore_errors=True); os.makedirs(PROJ)
open(os.path.join(PROJ,"project.godot"),"w").write('config_version=5\n[application]\nconfig/name="Tap Dodge"\n[display]\nwindow/size/viewport_width=720\nwindow/size/viewport_height=1280\nwindow/handheld/orientation=1\nwindow/stretch/mode="canvas_items"\n[rendering]\nrenderer/rendering_method="gl_compatibility"\nrenderer/rendering_method.mobile="gl_compatibility"\ntextures/vram_compression/import_etc2_astc=true\n')
env=dict(os.environ, OUTLAW_GODOT_TOKEN=TOKEN)
p=subprocess.Popen([G,"--headless","--path",PROJ,"-s",BR,"--","--port=%d"%PORT,"--render=1"],env=env,stdout=open(os.path.join(ROOT,"game_bridge.log"),"w"),stderr=subprocess.STDOUT,start_new_session=True)
for _ in range(100):
    try: s=socket.create_connection(("127.0.0.1",PORT),timeout=1); break
    except OSError: time.sleep(0.2)
s.settimeout(900)
f=s.makefile("rb"); n=[0]
def req(cmd, **params):
    n[0]+=1; s.sendall((json.dumps({"id":n[0],"token":TOKEN,"cmd":cmd,"params":params})+"\n").encode()); r=json.loads(f.readline())
    print(cmd, "->", "ok" if r.get("ok") else r, flush=True); return r
req("create_scene", path="res://game.tscn", root_type="Node2D", root_name="Game")
req("add_node", type="ColorRect", name="Sky", properties={"color":"#1d2330","size":[720,1280]})
req("add_node", type="Polygon2D", name="Player", properties={"polygon":"PackedVector2Array(-40, 30, 40, 30, 0, -40)","color":"#f2b33d","position":[360,1100]})
req("add_node", type="Node2D", name="Rocks")
req("add_node", type="Label", name="Score", properties={"text":"0","position":[40,60],"theme_override_font_sizes/font_size":64})
game=open(os.path.join(os.path.dirname(os.path.abspath(__file__)),"tap_dodge.gd")).read()
req("write_file", path="res://game.gd", content=game, attach_to=".")
req("save_scene"); req("set_main_scene", path="res://game.tscn")
r=req("run_scene", seconds=3); print("  run output:", r.get("result",{}).get("output"), "errors:", r.get("result",{}).get("errors"))
r=req("screenshot", size=480, aspect="9:16", frames=90)
if r.get("ok"): open(os.path.join(ROOT,"game_shot.png"),"wb").write(base64.b64decode(r["result"]["png_base64"]))
t0=time.time(); r=req("export", platform=os.environ.get("PLAT","android"), wait=True, debug=os.environ.get("DBG","1")=="1"); print("  export secs %.1f"%(time.time()-t0)); print(json.dumps(r)[:3000])
req("shutdown"); p.wait(20)
