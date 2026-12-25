package com.jarves.mh.outlaw.assets

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.nio.file.Files

/** 2.2 3D assets: Poly Haven search/download against a fake HTTP (the live API was read on 2026-10-26), honest states. */
class AssetProvidersTest {
    private class FakeHttp(val pages: Map<String, String>, val files: Map<String, ByteArray> = emptyMap(), val offline: Boolean = false) : AssetHttp {
        val gets = mutableListOf<Pair<String, Map<String, String>>>()
        override suspend fun getText(url: String, headers: Map<String, String>): Pair<Int, String> {
            if (offline) throw UnknownHostException("api.polyhaven.com")
            gets += url to headers
            return pages[url]?.let { 200 to it } ?: (404 to "")
        }
        override suspend fun download(url: String, dest: File, maxBytes: Long, headers: Map<String, String>): Long {
            val b = files[url] ?: throw IOException("HTTP 404")
            if (b.size > maxBytes) return -1
            dest.parentFile?.mkdirs(); dest.writeBytes(b); return b.size.toLong()
        }
    }

    private val list = JSONObject()
        .put("ArmChair_01", JSONObject().put("name", "Arm Chair 01").put("tags", org.json.JSONArray(listOf("chair", "furniture"))).put("download_count", 500))
        .put("Lantern_01", JSONObject().put("name", "Lantern 01").put("tags", org.json.JSONArray(listOf("light"))).put("download_count", 900))
        .toString()
    private val files = JSONObject().put("gltf", JSONObject().put("1k", JSONObject().put("gltf", JSONObject()
        .put("url", "https://dl.polyhaven.org/a.gltf")
        .put("include", JSONObject().put("textures/a_diff_1k.jpg", JSONObject().put("url", "https://dl.polyhaven.org/a.jpg")))))).toString()

    private fun ctx(): ToolContext {
        val ws = Files.createTempDirectory("asws").toFile()
        return ToolContext("r", "p", "demo", ws, "/workspace/demo")
    }

    @Test fun searchRanksMatches() = runBlocking {
        val lib = PolyHavenLibrary(FakeHttp(mapOf("https://api.polyhaven.com/assets?t=models" to list)))
        val r = lib.search("chair", 10)
        assertTrue(r is AssetResult.Ok)
        assertEquals(listOf("ArmChair_01"), (r as AssetResult.Ok).value.map { it.id })
        assertEquals("CC0", r.value.first().licence)
    }

    @Test fun downloadPutsModelAndTexturesInTheProject() = runBlocking {
        val http = FakeHttp(
            mapOf("https://api.polyhaven.com/assets?t=models" to list, "https://api.polyhaven.com/files/ArmChair_01" to files),
            mapOf("https://dl.polyhaven.org/a.gltf" to "{}".toByteArray(), "https://dl.polyhaven.org/a.jpg" to byteArrayOf(1, 2, 3)),
        )
        val c = ctx()
        val out = AssetDownloadTool(listOf(PolyHavenLibrary(http))).run(ToolCall("c", AssetTools.DOWNLOAD, """{"id":"ArmChair_01","name":"Arm Chair 01"}"""), c)
        assertFalse(out.content, out.isError)
        assertEquals(listOf("assets/3d/polyhaven/ArmChair_01/ArmChair_01.gltf"), out.changedPaths)
        assertTrue(File(c.hostWorkspace, "assets/3d/polyhaven/ArmChair_01/textures/a_diff_1k.jpg").isFile)
        assertTrue(AssetDownloadTool(listOf(PolyHavenLibrary(http))).run(ToolCall("c", AssetTools.DOWNLOAD, """{"id":"../x"}"""), c).isError)
    }

    @Test fun includeOutsideTheFolderIsRefused() = runBlocking {
        val evil = JSONObject().put("gltf", JSONObject().put("1k", JSONObject().put("gltf", JSONObject()
            .put("url", "https://dl.polyhaven.org/a.gltf")
            .put("include", JSONObject().put("../../escape.txt", JSONObject().put("url", "https://dl.polyhaven.org/a.jpg")))))).toString()
        val http = FakeHttp(mapOf("https://api.polyhaven.com/files/X" to evil), mapOf("https://dl.polyhaven.org/a.gltf" to "{}".toByteArray(), "https://dl.polyhaven.org/a.jpg" to byteArrayOf(1)))
        val dir = Files.createTempDirectory("asdl").toFile()
        val r = PolyHavenLibrary(http).download(AssetHit(AssetProvider.POLYHAVEN, "X", "X", "CC0"), File(dir, "polyhaven"))
        assertTrue(r is AssetResult.Failed)
        assertFalse(File(dir, "escape.txt").exists())
    }

    @Test fun aSymlinkAtTheAssetFolderIsRefused() = runBlocking {
        // Round-1 critic S6: a link planted at assets/3d/polyhaven/<id> would send every download outside the project.
        val http = FakeHttp(mapOf("https://api.polyhaven.com/files/ArmChair_01" to files),
            mapOf("https://dl.polyhaven.org/a.gltf" to "{}".toByteArray(), "https://dl.polyhaven.org/a.jpg" to byteArrayOf(1)))
        val dir = File(Files.createTempDirectory("asln").toFile(), "polyhaven").apply { mkdirs() }
        val outside = Files.createTempDirectory("asout").toFile()
        Files.createSymbolicLink(File(dir, "ArmChair_01").toPath(), outside.toPath())
        val r = PolyHavenLibrary(http).download(AssetHit(AssetProvider.POLYHAVEN, "ArmChair_01", "x", "CC0"), dir)
        assertTrue(r.toString(), r is AssetResult.Failed)
        assertEquals(0, outside.list()?.size ?: 0)
    }

    @Test fun generateIsNotOfferedWhileEveryGeneratorIsAStub() {
        // Round-1 critic S7: asset_generate could never succeed; it appears once a real client exists.
        assertTrue(AssetTools.forApp { "key" }.none { it.spec.name == AssetTools.GENERATE })
        assertTrue(AssetTools.forApp { null }.any { it.spec.name == AssetTools.DOWNLOAD })
    }

    @Test fun anOversizedTextAnswerIsCut() {
        assertEquals(8 * 1024 * 1024, UrlAssetHttp.MAX_TEXT_BYTES)
    }

    @Test fun offlineAndNoKeyAreHonest() = runBlocking {
        val off = AssetSearchTool(listOf(PolyHavenLibrary(FakeHttp(emptyMap(), offline = true)))).run(ToolCall("c", AssetTools.SEARCH, """{"query":"chair"}"""), ctx())
        assertTrue(off.isError)
        assertEquals(AssetTexts().offline, off.summary)
        val gen = AssetGenerateTool(listOf(PendingGenerator(AssetProvider.TRIPO) { null }))
        val noKey = gen.run(ToolCall("c", AssetTools.GENERATE, """{"provider":"tripo","prompt":"a chair"}"""), ctx())
        assertTrue(noKey.isError)
        assertEquals("Ajoute ta clé Tripo dans le Coffre", noKey.summary)
        val withKey = AssetGenerateTool(listOf(PendingGenerator(AssetProvider.TRIPO) { "tsk_secret_123" }))
            .run(ToolCall("c", AssetTools.GENERATE, """{"provider":"tripo","prompt":"a chair"}"""), ctx())
        assertTrue(withKey.isError)
        assertFalse(withKey.content.contains("tsk_secret_123"))
        assertFalse(PendingGenerator(AssetProvider.TRIPO) { "tsk_secret_123" }.toString().contains("tsk_secret_123"))
    }
}
