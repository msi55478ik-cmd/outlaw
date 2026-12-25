package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-2 critic (16c2202b) M1, M2, S2, S3, N2: what the word scan still let through as plain EXEC. */
class BlenderScanR2Test {
    private val tool = BlenderExecTool(object : BlenderTarget {
        override val engine = true
        override suspend fun connect(context: com.jarves.mh.outlaw.tool.ToolContext): BlenderConnect = BlenderConnect.Unavailable("x", "x")
    })

    private fun access(code: String): ToolAccess =
        tool.accessFor(ToolCall("c1", BlenderPhone.EXEC, JSONObject().put("code", code).toString()))

    private fun asks(code: String) = assertEquals("must ask: $code", ToolAccess.NETWORK, access(code))
    private fun runs(code: String) = assertEquals("must run in Auto: $code", ToolAccess.EXEC, access(code))

    // M1: bpy.ops reached under another name, or an operator named inside a string
    @Test fun opsUnderAnAlias() = asks("o = bpy.ops\no.text.run_script()")
    @Test fun opsFromImport() = asks("from bpy import ops\nops.text.run_script()")
    @Test fun opsImportAs() = asks("import bpy.ops as o\no.text.run_script()")
    @Test fun privateOpCall() = asks("bpy.ops._op_call('TEXT_OT_run_script', {}, {})")
    @Test fun runScriptAsAWord() = asks("t = bpy.data.texts['a']\nctx = t\nrun_script = 1")
    @Test fun opsCategoryOutsideTheList() = asks("bpy.ops.render.render(animation=True)")
    @Test fun opsHandedOnAsAValue() = asks("f = bpy.ops.text\nf.run_script()")

    // M2: reads by a positional path, and C-level writes under other property names
    @Test fun textLoadPositional() = asks("t = bpy.data.texts.load('/root/.ssh/id_ed25519')\nprint(t.as_string())")
    @Test fun imageLoad() = asks("bpy.data.images.load('/etc/hosts')")
    @Test fun cacheDirectory() = asks("m = bpy.context.object.modifiers[0]\nm.domain_settings.cache_directory = '/sdcard/x'")
    @Test fun fileOutputBasePath() = asks("n = tree.nodes.new('CompositorNodeOutputFile')\nn.base_path = '/sdcard/x'")
    @Test fun slotPath() = asks("n.file_slots[0].path = 'x'")
    @Test fun diskCache() = asks("ps.point_cache.use_disk_cache = True")

    // S3: Python that Blender evaluates later
    @Test fun driverExpression() = asks("fc = obj.driver_add('location', 0)\nfc.driver.expression = 'frame'")

    // S2: invisible and bidi marks ask, and the card shows them as escapes
    @Test fun bidiMarkAsks() = asks("name = 'abc\u202Edef'\nbpy.ops.mesh.primitive_cube_add()")
    @Test fun cardShowsMarksAsEscapes() {
        val shown = BlenderScriptRisk.visible("a = 'x\u202Ey\u200Bz'")
        assertFalse(shown.contains('\u202E'))
        assertTrue(shown, shown.contains("\\u202E") && shown.contains("\\u200B"))
    }

    // N2: arguments that do not parse ask
    @Test fun unparsableArgumentsAsk() = assertEquals(ToolAccess.NETWORK, tool.accessFor(ToolCall("c1", BlenderPhone.EXEC, "{not json")))

    // Round-3 MUST 2: in the Blender app (person's own add-ons installed) any bpy.ops call may be an add-on's operator:
    // it asks. Outlaw's own Blender starts with --factory-startup (no other add-on), so its core operators run.
    private val appTool = BlenderExecTool(object : BlenderTarget {
        override val engine = false
        override suspend fun connect(context: com.jarves.mh.outlaw.tool.ToolContext): BlenderConnect = BlenderConnect.Unavailable("x", "x")
    })
    private fun appAccess(code: String) = appTool.accessFor(ToolCall("c1", BlenderPhone.EXEC, JSONObject().put("code", code).toString()))

    @Test fun appModeOpsAsk() {
        // Round-4: vetted native operators run in the app too (an add-on cannot replace a C operator, and the bridge
        // refuses at run time any operator a Python class defines outside Blender's own bl_operators); anything else asks.
        assertEquals(ToolAccess.EXEC, appAccess("bpy.ops.mesh.primitive_cube_add(size=2)"))
        assertEquals(ToolAccess.NETWORK, appAccess("bpy.ops.object.my_addon_op()"))
        assertEquals(ToolAccess.EXEC, appAccess("mesh = bpy.data.meshes.new('m')\nbm = bmesh.new()\nbmesh.ops.create_cube(bm, size=1.0)\nbm.to_mesh(mesh)"))
    }

    // Round-3 MUST 2: only vetted native operator idnames, not whole categories
    @Test fun aRegisteredOperatorInAnAllowedCategoryAsks() = asks("bpy.ops.object.harmless()")
    @Test fun aPythonDefinedOperatorAsks() = asks("bpy.ops.mesh.primitive_torus_add()")
    @Test fun anUnvettedOperatorAsks() = asks("bpy.ops.object.quick_fur()")

    // Round-4 MUST 1: the operator wrapper's own class, reached through a bare `type(...)`, takes the category and the
    // name as strings, so the literal-spelling checks never see them. A bare `type` (call or value) is DYNAMIC.
    @Test fun bareTypeCallAsks() = asks("k = type(bpy.ops.mesh.primitive_cube_add)")
    @Test fun bareTypeAsAValueAsks() = asks("t = type\nk = t(bpy.ops.mesh.primitive_cube_add)")
    @Test fun bareTypeWithSpacesAsks() = asks("k = type (bpy.ops.mesh.primitive_cube_add)")
    @Test fun bareTypeAfterAnOperatorAsks() = asks("x = 1+type(bpy.ops.object.delete)")
    @Test fun bareTypeIsDynamic() = assertTrue(BlenderScriptRisk.Kind.DYNAMIC in BlenderScriptRisk.scan("k = type(bpy.ops.mesh.primitive_cube_add)"))
    @Test fun typeAsAnAttributeOrAKeywordStillRuns() {
        runs("obj = bpy.context.object\nif obj.type == 'MESH':\n    obj.name = 'Box'")
        runs("bpy.ops.object.light_add(type='SUN')")
        runs("bpy.ops.object.light_add(type = 'POINT', location=(0, 0, 3))")
        runs("bpy.ops.object.modifier_add(type='SUBSURF')\nkinds = [o.type for o in bpy.data.objects]")
        runs("# the light type is set below\nlight = bpy.data.lights.new('L', type='AREA')\nprint('type ok')")
    }

    @Test fun moreOrdinaryWorkRunsInOutlawsBlender() {
        runs("obj = bpy.context.object\nmod = obj.modifiers.new('Bevel', 'BEVEL')\nmod.width = 0.02\nmod.segments = 3")
        runs("mat = bpy.data.materials.new('M')\nmat.use_nodes = True\nbsdf = mat.node_tree.nodes['Principled BSDF']\nbsdf.inputs['Base Color'].default_value = (1, 0, 0, 1)")
        runs("bpy.ops.object.shade_smooth()\nbpy.ops.transform.rotate(value=0.5, orient_axis='Z')\nbpy.ops.transform.resize(value=(2, 2, 2))")
        runs("bm = bmesh.new()\nbmesh.ops.create_uvsphere(bm, u_segments=16, v_segments=8, radius=1.0)\nbmesh.ops.translate(bm, vec=(0, 0, 1), verts=bm.verts)")
        runs("cam = bpy.data.objects.new('Cam', bpy.data.cameras.new('Cam'))\nbpy.context.scene.collection.objects.link(cam)\nbpy.context.scene.camera = cam")
    }

    // Plain modelling still runs in Auto (no false alarms on ordinary words)
    @Test fun plainWorkStillRuns() {
        runs("import bpy\nbpy.ops.mesh.primitive_cube_add(size=2)\nbpy.ops.object.select_all(action='DESELECT')")
        runs("bpy.ops.mesh.bevel(offset=0.1, profile=0.5, segments=3)")
        runs("import mathutils\nv = mathutils.Vector((1, 0, 0))\ndirection = v.normalized()\nprint(direction)")
        runs("bpy.ops.transform.translate(value=(1, 0, 0))\nbpy.ops.object.modifier_add(type='SUBSURF')")
        runs("mat = bpy.data.materials.new('Red')\nmat.use_nodes = True\nobj = bpy.context.object\nobj.data.materials.append(mat)")
    }
}
