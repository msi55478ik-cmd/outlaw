# SPDX-License-Identifier: MIT
"""Probe for OPS_VETTED (BlenderPhone.kt BlenderScriptRisk.OPS_VETTED; the bridge's copy is outlaw_bridge._OPS_VETTED).

Each idname an unapproved script may call must be one of Blender's own C operators: it exists in this Blender, and no
Python class defines it (bpy.types has no <CAT>_OT_<name> class, so no add-on or script can register or replace it).

Run inside Blender, against the add-on folder:
    blender -b --factory-startup --python app/src/test/python/blender_operator_probe.py -- app/src/main/assets/blender
Prints the Blender version, one BAD line per idname that fails, and exits 1 if any did.

Last run: Blender 5.2.3 LTS (linux x64), 2026-10-26: 143/143 vetted, 0 BAD. Guest's phone runs Blender 5.3 alpha, where
this has not been run: re-run it on a new Blender before trusting the list there (a removed or renamed idname only
makes a script ask or fail; a Python re-definition is also refused at run time by the bridge).
"""
import sys

import bpy

sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[sys.argv.index("--") + 1] if "--" in sys.argv else "app/src/main/assets/blender")
import outlaw_bridge  # noqa: E402

bad = []
for idname in sorted(outlaw_bridge._OPS_VETTED):
    cat, name = idname.split(".")
    cls = getattr(bpy.types, cat.upper() + "_OT_" + name, None)
    try:
        getattr(getattr(bpy.ops, cat), name).get_rna_type()
        exists = True
    except Exception:
        exists = False
    if cls is not None or not exists:
        bad.append(idname)
        print("BAD", idname, "python class: %s" % getattr(cls, "__module__", None) if cls is not None else "missing in this Blender")
print("PROBE Blender %s: %d/%d vetted, %d BAD" % (bpy.app.version_string, len(outlaw_bridge._OPS_VETTED) - len(bad),
                                                   len(outlaw_bridge._OPS_VETTED), len(bad)))
sys.exit(1 if bad else 0)
