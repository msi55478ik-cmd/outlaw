package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-2 critic NITs fixed in round 3. */
class GodotNitR3Test {
    @Test fun aLinkedExportFolderServesNothing() {
        val root = Files.createTempDirectory("gdnit").toFile()
        try {
            val outside = File(root, "elsewhere").apply { mkdirs() }
            File(outside, "index.html").writeText("x")
            val proj = File(root, "godot/.outlaw/export").apply { mkdirs() }
            val web = File(proj, "web")
            Files.createSymbolicLink(web.toPath(), outside.toPath())
            assertNull(GodotWebAssets.resolve(web, "https://" + GodotWebAssets.HOST + "/index.html"))
            val real = File(root, "p2/godot/.outlaw/export/web").apply { mkdirs() }
            File(real, "index.html").writeText("x")
            assertNotNull(GodotWebAssets.resolve(real, "https://" + GodotWebAssets.HOST + "/index.html"))
        } finally { root.deleteRecursively() }
    }

    @Test fun aCutMatchSaysItWasCut() {
        val long = "var v = JSON.to_native(" + "a".repeat(200) + ", true)"
        val hit = GodotScriptRisk.hits("extends Node\nfunc f():\n\t$long\n").first()
        assertTrue(hit.text, hit.text.endsWith("…"))
        assertEquals(80, hit.text.length)
    }

    @Test fun decodingVariantsWithObjectsAsks() {
        for (src in listOf("var v = Marshalls.base64_to_variant(s, true)", "var v = JSON.to_native(d, true)"))
            assertTrue(src, GodotScriptRisk.Kind.DYNAMIC in GodotScriptRisk.scan("extends Node\nfunc f(s, d):\n\t$src\n"))
        assertTrue(GodotScriptRisk.scan("extends Node\nfunc f(d):\n\tvar v = JSON.to_native(d)\n").isEmpty())
    }
}
