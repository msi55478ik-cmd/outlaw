package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Steer 5/6: Outlaw (the app, with the app's rights) only reads and writes Godot files at canonical paths inside the
 * project, never through a symlink the agent's code could plant (it runs in the same Linux and can `ln -s`).
 */
class GodotSafePathsTest {
    private val base: File = Files.createTempDirectory("gdsafe").toFile()
    private val root = File(base, "ws").apply { mkdirs() }
    private val outside = File(base, "app-private").apply { mkdirs(); File(this, "secret.txt").writeText("SECRET") }
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val bridge = FakeGodotBridge()
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = GodotConnect.Ready(bridge.client())
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
    }

    @After fun tearDown() { bridge.close(); base.deleteRecursively() }

    private fun link(at: File, to: File) { at.parentFile?.mkdirs(); Files.createSymbolicLink(at.toPath(), to.toPath()) }

    @Test fun insideRefusesSymlinksAndEscapesButAcceptsALinkedRoot() {
        val p = File(root, "godot/a/b.txt").apply { parentFile?.mkdirs(); writeText("x") }
        assertTrue(GodotSafePaths.inside(root, p))
        assertTrue("not yet existing is fine", GodotSafePaths.inside(root, File(root, "godot/new/c.txt")))
        link(File(root, "godot/ln"), outside)
        assertFalse(GodotSafePaths.inside(root, File(root, "godot/ln/secret.txt")))
        link(File(root, "godot/f.txt"), File(outside, "secret.txt"))
        assertFalse(GodotSafePaths.inside(root, File(root, "godot/f.txt")))
        assertFalse(GodotSafePaths.inside(root, File(root, "godot/../../app-private/secret.txt")))
        assertFalse(GodotSafePaths.inside(root, outside))
        // Android: /data/user/0 is itself a symlink to /data/data — a linked ROOT is not the agent's doing
        val linkedRoot = File(base, "user0").also { link(it, root) }
        assertTrue(GodotSafePaths.inside(linkedRoot, File(linkedRoot, "godot/a/b.txt")))
    }

    @Test fun anExportFolderLinkedOutsideIsNeverSignedOrWritten() = runBlocking<Unit> {
        val elsewhere = File(outside, "export").apply { mkdirs() }
        File(elsewhere, "game.apk").writeBytes(ByteArray(64) { 1 })
        link(File(root, "godot/.outlaw/export/android"), elsewhere)
        var signed = false
        val signer = object : GameApkSigner {
            override suspend fun sign(unsigned: File, out: File): Result<String> { signed = true; out.writeText("signed"); return Result.success("00") }
        }
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("seconds", 1.0)) }
        val r = LocalGodotExporter(target, signer).export(GodotPlatform.ANDROID, ctx, debug = false)
        assertTrue(r.toString(), r is GodotExportResult.Failed)
        assertFalse(signed)
        assertEquals(listOf("game.apk"), elsewhere.list()!!.toList())
        assertTrue(File(elsewhere, "game.apk").isFile)
    }

    @Test fun aHandoffFileLinkedToAppFilesIsNotCopiedIntoTheProject() = runBlocking<Unit> {
        link(File(root, "asset_handoff/model.glb"), File(outside, "secret.txt"))
        val c = ToolCall("c1", GodotTools.EDIT, JSONObject().put("op", "import_gltf").put("from_handoff", "model.glb").toString())
        val out = GodotEditTool(target).run(c, ctx)
        assertTrue(out.isError)
        assertFalse(File(root, "godot/asset_handoff/model.glb").exists())
    }

    @Test fun aHandoffTargetFolderLinkedOutsideIsNotWrittenThrough() = runBlocking<Unit> {
        File(root, "asset_handoff/model.glb").apply { parentFile?.mkdirs(); writeBytes(ByteArray(16) { 2 }) }
        link(File(root, "godot/asset_handoff"), outside)
        val c = ToolCall("c1", GodotTools.EDIT, JSONObject().put("op", "import_gltf").put("from_handoff", "model.glb").toString())
        val out = GodotEditTool(target).run(c, ctx)
        assertTrue(out.isError)
        assertFalse(File(outside, "model.glb").exists())
    }

    @Test fun aScreenshotFolderLinkedOutsideIsNotWrittenThrough() = runBlocking<Unit> {
        link(File(root, GodotTools.SHOT_DIR), outside)
        val png = Base64.getEncoder().encodeToString(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4))
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("width", 8).put("height", 8).put("png_base64", png)) }
        val out = GodotScreenshotTool(target).run(ToolCall("c1", GodotTools.SCREENSHOT, "{}"), ctx)
        assertTrue(out.isError)
        assertEquals(listOf("secret.txt"), outside.list()!!.toList())
    }

    @Test fun theGamesKeyIsMadeInsideTheAndroidKeystoreAndNeverExported() {
        // Source guard (the Android Keystore itself only exists on a phone): the key is generated BY the keystore
        // provider, so its private part never exists outside it, and nothing reads its bytes.
        val src = listOfNotNull(System.getenv("OUTLAW_SRC_MAIN"), "app/src/main/java", "src/main/java").map { File(it, "com/jarves/mh/outlaw/godot/GameApkSigner.kt") }.first { it.isFile }.readText()
        assertTrue(src.contains("KeyPairGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_RSA, \"AndroidKeyStore\")"))
        assertFalse(src.contains("pk.encoded") || src.contains("private.encoded") || src.contains("PKCS8") || src.contains("KeyStore.getInstance(\"PKCS12\")"))
    }
}
