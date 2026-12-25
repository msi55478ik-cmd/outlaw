#!/usr/bin/env python3
"""Opens the bridge's Web export in headless Chromium (the engine behind Android WebView) and checks the game draws."""
import os, sys, threading, http.server, functools, time
from playwright.sync_api import sync_playwright
out = sys.argv[1]; shot = sys.argv[2]
h = functools.partial(http.server.SimpleHTTPRequestHandler, directory=out)
srv = http.server.ThreadingHTTPServer(("127.0.0.1", 8765), h); threading.Thread(target=srv.serve_forever, daemon=True).start()
logs = []
with sync_playwright() as p:
    b = p.chromium.launch(args=["--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--ignore-gpu-blocklist"])
    pg = b.new_page(viewport={"width": 480, "height": 270})
    pg.on("console", lambda m: logs.append(m.text))
    t0 = time.time(); pg.goto("http://127.0.0.1:8765/index.html")
    ok = False
    for _ in range(60):
        time.sleep(1)
        if any("Godot Engine" in l for l in logs) and time.time() - t0 > 6: ok = True; break
    pg.screenshot(path=shot)
    print("started:", ok, "secs:", round(time.time() - t0, 1)); print("\n".join(logs[:12]))
    b.close()
srv.shutdown()
