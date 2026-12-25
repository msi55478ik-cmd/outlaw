import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

import json
try:
    pkg = json.loads(read("package.json"))
    lock = json.loads(read("package-lock.json"))
except ValueError as e:
    fail("invalid JSON: %s" % e)
if pkg["dependencies"] != {"express": "4.19.2", "lodash": "4.17.21"}:
    fail("package.json dependencies are %s" % pkg["dependencies"])
root = lock["packages"][""]["dependencies"]
if root != {"express": "4.19.2", "lodash": "4.17.21"}:
    fail("package-lock root dependencies are %s" % root)
if lock["packages"]["node_modules/lodash"]["version"] != "4.17.21":
    fail("package-lock still pins the old lodash")
if lock["packages"]["node_modules/express"]["version"] != "4.19.2":
    fail("express changed")
unchanged_except(["package.json", "package-lock.json"])
ok()
