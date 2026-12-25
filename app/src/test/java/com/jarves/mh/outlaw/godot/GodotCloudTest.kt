package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ClearedPerCall
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Steer 7: the cloud export goes through v22-ag's shared « Cloud » target, shaped like CloudOffload.run — plan, the
 * person's tap on THAT plan, run with the approved plan, CHANGED = nothing sent. The APK is still signed on the phone.
 */
class GodotCloudTest {
    private val root: File = Files.createTempDirectory("gdcloud").toFile()
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val project = File(root, GodotEngine.PROJECT_DIR).apply { mkdirs(); File(this, "project.godot").writeText("x") }
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = error("the cloud route never starts the phone's Godot")
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
    }

    private class FakeCloud(val project: File) : GodotCloud {
        var plans = 0
        val runs = mutableListOf<GodotCloud.Plan>()
        var answer: (GodotCloud.Plan) -> GodotCloud.Result = { _ ->
            val f = File(project, "cloud/game.apk").apply { parentFile?.mkdirs(); writeBytes(ByteArray(200) { 7 }) }
            GodotCloud.Result(true, f, "done")
        }
        override fun plan(projectDir: File) = GodotCloud.Plan(12, 3_400_000, listOf(".godot/"), handle = "plan-${++plans}")
        override fun run(projectKey: String, platform: GodotPlatform, projectDir: File, artifact: String, cancelled: () -> Boolean,
                         progress: (String) -> Unit, approved: GodotCloud.Plan): GodotCloud.Result { runs += approved; return answer(approved) }
    }

    private var signedFrom: File? = null
    private val signer = object : GameApkSigner {
        override suspend fun sign(unsigned: File, out: File): Result<String> { signedFrom = unsigned; out.writeBytes(unsigned.readBytes()); return Result.success("ab".repeat(32)) }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun call(args: JSONObject = JSONObject().put("platform", "android").put("target", "cloud")) =
        ToolCall("c9", GodotTools.EXPORT, args.toString())

    private fun tool(cloud: GodotCloud?) =
        GodotExportTool(mapOf("local" to LocalGodotExporter(target, signer), "cloud" to CloudGodotExporter(cloud, signer)))

    @Test fun sendingTheProjectToTheCloudAlwaysAsksAndShowsWhatLeaves() = runBlocking<Unit> {
        val cloud = FakeCloud(project)
        val t = tool(cloud)
        assertEquals("an upload leaves the phone: never Auto", ToolAccess.NETWORK, t.accessFor(call()))
        val p = t.preview(call(), ctx)
        assertFalse(p.canAlwaysAllow)
        assertTrue(p.summary, p.summary.contains("12") && p.summary.contains("3.4"))
        assertEquals(ToolAccess.EXEC, t.accessFor(call(JSONObject().put("platform", "android"))))
    }

    @Test fun withoutThePersonsYesNothingIsSent() = runBlocking<Unit> {
        val cloud = FakeCloud(project)
        val t = tool(cloud)
        t.preview(call(), ctx)
        val out = t.run(call(), ctx)
        assertTrue(out.isError)
        assertTrue(cloud.runs.isEmpty())
    }

    @Test fun theYesSendsExactlyThePlanThatWasShownAndTheApkIsSignedOnThePhone() = runBlocking<Unit> {
        val cloud = FakeCloud(project)
        val t = tool(cloud)
        t.preview(call(), ctx)
        val out = withContext(ClearedPerCall(call(), personSaidYes = true)) { t.run(call(), ctx) }
        assertFalse(out.content, out.isError)
        assertEquals("plan-1", cloud.runs.single().handle)
        assertEquals(File(project, "cloud/game.apk").canonicalFile, signedFrom?.canonicalFile)
        assertTrue(out.summary.endsWith("jeu.apk"))
    }

    @Test fun aYesWithNoCardShownSendsNothing() = runBlocking<Unit> {
        val cloud = FakeCloud(project)
        val out = withContext(ClearedPerCall(call(), personSaidYes = true)) { tool(cloud).run(call(), ctx) }
        assertTrue(out.isError)
        assertTrue(cloud.runs.isEmpty())
    }

    @Test fun aProjectThatChangedAfterTheCardIsAskedAgain() = runBlocking<Unit> {
        val cloud = FakeCloud(project).apply { answer = { GodotCloud.Result(false, null, GodotCloud.CHANGED, GodotCloud.Plan(13, 3_500_000, emptyList(), "plan-new")) } }
        val t = tool(cloud)
        t.preview(call(), ctx)
        val out = withContext(ClearedPerCall(call(), personSaidYes = true)) { t.run(call(), ctx) }
        assertTrue(out.isError)
        assertEquals(GodotTexts.current.cloudChanged, out.summary)
        assertTrue(out.content.contains("nothing was sent"))
        assertSame(null, signedFrom)
    }

    @Test fun anArtifactOutsideTheProjectIsRefused() = runBlocking<Unit> {
        val elsewhere = Files.createTempDirectory("gdcloud-out").toFile()
        try {
            val cloud = FakeCloud(project).apply {
                answer = { GodotCloud.Result(true, File(elsewhere, "game.apk").apply { writeBytes(ByteArray(10)) }, "done") }
            }
            val t = tool(cloud)
            t.preview(call(), ctx)
            val out = withContext(ClearedPerCall(call(), personSaidYes = true)) { t.run(call(), ctx) }
            assertTrue(out.isError)
            assertSame(null, signedFrom)
        } finally { elsewhere.deleteRecursively() }
    }

    @Test fun noCloudConnectedSaysSo() = runBlocking<Unit> {
        val t = tool(null)
        assertEquals(ToolAccess.EXEC, t.accessFor(call()))
        val out = t.run(call(), ctx)
        assertTrue(out.isError)
        assertEquals(GodotTexts.current.cloudNotConnected, out.summary)
    }
}
