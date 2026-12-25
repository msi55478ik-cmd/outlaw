package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-5: the autoload pre-flight GodotEngine runs before it starts the bridge (autoloads run before the bridge's code). */
class GodotAutoloadsTest {
    private val flagged = "extends Node\nfunc _init():\n\tOS.execute(\"ls\", [])\n"
    private val clean = "extends Node\nvar score := 0\nfunc _ready():\n\tvar f = FileAccess.open(\"user://ok.txt\", FileAccess.READ)\n"

    private fun project(autoloads: String, files: Map<String, String>, override: String? = null, body: (File) -> Unit) {
        val dir = Files.createTempDirectory("gdauto").toFile()
        try {
            File(dir, "project.godot").writeText("config_version=5\n[application]\nconfig/name=\"t\"\n" + (if (autoloads.isEmpty()) "" else "\n[autoload]\n$autoloads"))
            override?.let { File(dir, "override.cfg").writeText(it) }
            for ((p, t) in files) File(dir, p).apply { parentFile?.mkdirs() }.writeText(t)
            body(dir)
        } finally { dir.deleteRecursively() }
    }

    @Test fun noAutoloadsIsClean() = project("", emptyMap()) { assertEquals(GodotAutoloads.Verdict.Clean, GodotAutoloads.preflight(it)) }

    @Test fun aCleanAutoloadAsksNothing() = project("Ok=\"*res://ok.gd\"\n", mapOf("ok.gd" to clean)) {
        assertEquals(GodotAutoloads.Verdict.Clean, GodotAutoloads.preflight(it))
    }

    @Test fun flaggedAutoloadsInEveryFormAreCaught() {
        val files = mapOf(
            "m.gd" to flagged,
            "child.gd" to "extends \"res://m.gd\"\n",
            "pre.gd" to "extends Node\nconst M = preload(\"res://m.gd\")\n",
            "named.gd" to "extends Node\nclass_name Evil\nfunc _init():\n\tOS.execute(\"ls\", [])\n",
            "uses.gd" to "extends Node\nvar e = Evil.new()\n",
            "s.tscn" to "[gd_scene format=3]\n\n[ext_resource type=\"Script\" path = \"res://m.gd\" id=\"1\"]\n\n[node name=\"R\" type=\"Node\"]\nscript = ExtResource(\"1\")\n",
            "m.gd.uid" to "uid://bm1\n",
        )
        for (line in listOf("A=\"*res://m.gd\"", "A=\"res://m.gd\"", "A=\"*res://child.gd\"", "A=\"*res://pre.gd\"",
            "A=\"*res://uses.gd\"", "A=\"*res://s.tscn\"", "A=\"*uid://bm1\"", "A = \"*res://m.gd\"")) {
            project(line + "\n", files) {
                val v = GodotAutoloads.preflight(it)
                if (" = " in line) {
                    assertTrue("non-canonical key=value must fail closed: $v", v is GodotAutoloads.Verdict.Unresolved)
                } else {
                    assertTrue(line + " -> " + v, v is GodotAutoloads.Verdict.Flagged)
                    assertTrue(line, (v as GodotAutoloads.Verdict.Flagged).files.any { f -> f.path == "res://m.gd" || f.path == "res://named.gd" })
                }
            }
        }
        project("Ok=\"*res://ok.gd\"\n", files + ("ok.gd" to clean), override = "[autoload]\nM=\"*res://m.gd\"\n") {
            assertTrue(GodotAutoloads.preflight(it) is GodotAutoloads.Verdict.Flagged)
        }
    }

    @Test fun whatTheCheckCannotFollowIsUnresolved() {
        for (line in listOf("A=\"*uid://nope\"", "A=\"*user://x.gd\"", "A=\"*/tmp/x.gd\"", "A=\"*res://../x.gd\"", "A=\"*res://.godot/x.gd\"",
            "A=\"*rel.gd\"", "A=res://m.gd", "A=\"*res://pre_user.gd\"", "A=\"*res://b.scn\"")) {
            project(line + "\n", mapOf("pre_user.gd" to "extends Node\nconst X = preload(\"user://x.gd\")\n", "b.scn" to "RSRC")) {
                val v = GodotAutoloads.preflight(it)
                assertTrue(line + " -> " + v, v is GodotAutoloads.Verdict.Unresolved)
            }
        }
        // a uid claimed by two files is ambiguous: it asks rather than guess which one Godot loads
        project("A=\"*uid://dup\"\n", mapOf("a.gd" to clean, "a.gd.uid" to "uid://dup", "b.tscn" to "[gd_scene format=3 uid=\"uid://dup\"]\n")) {
            assertTrue(GodotAutoloads.preflight(it) is GodotAutoloads.Verdict.Unresolved)
        }
    }

    @Test fun theApprovalIsBoundToPathsAndBytes() = project("A=\"*res://m.gd\"\n", mapOf("m.gd" to flagged)) {
        val a = (GodotAutoloads.preflight(it) as GodotAutoloads.Verdict.Flagged).approvalId
        assertEquals(a, (GodotAutoloads.preflight(it) as GodotAutoloads.Verdict.Flagged).approvalId)
        File(it, "m.gd").appendText("# one more byte\n")
        assertNotEquals(a, (GodotAutoloads.preflight(it) as GodotAutoloads.Verdict.Flagged).approvalId)
    }

    @Test fun aCycleEnds() = project("A=\"*res://a.tscn\"\n", mapOf(
        "a.tscn" to "[gd_scene format=3]\n[ext_resource type=\"PackedScene\" path=\"res://b.tscn\" id=\"1\"]\n[node name=\"R\" type=\"Node\"]\n",
        "b.tscn" to "[gd_scene format=3]\n[ext_resource type=\"PackedScene\" path=\"res://a.tscn\" id=\"1\"]\n[node name=\"R\" type=\"Node\"]\n",
    )) { assertEquals(GodotAutoloads.Verdict.Clean, GodotAutoloads.preflight(it)) }
}
