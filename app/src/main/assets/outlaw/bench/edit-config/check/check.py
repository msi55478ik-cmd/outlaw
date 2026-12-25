import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import json, re
try:
    cfg = json.loads(read("config/app.json"))
except ValueError as e:
    fail("config/app.json is not valid JSON: %s" % e)
want = {"name": "shop", "port": 9090, "logLevel": "info", "features": {"search": True, "darkMode": True}}
if cfg != want:
    fail("config/app.json is %s" % json.dumps(cfg, sort_keys=True))
y = read("deploy/service.yaml")
lines = [l.rstrip() for l in y.strip().splitlines()]
want_y = ["service: shop", "replicas: 3", "image: registry.example.test/shop:1.4.0", "env:", "  LOG_LEVEL: info"]
if lines != want_y:
    fail("deploy/service.yaml lines are %r" % lines)
unchanged_except(["config/app.json", "deploy/service.yaml"])
ok()
