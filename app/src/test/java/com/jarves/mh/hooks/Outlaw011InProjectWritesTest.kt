package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 F (Guest 2026-10-31): a write INSIDE the project no longer asks, in every level, Prudent included — the
 * run's « Annuler » puts the files back. Everything else is unchanged: the network, paths elsewhere, /sdcard, secrets, a
 * push and deletes outside the project still ask; Plan still gets a card (it only reads and proposes).
 * RED on fee097c7 (a Prudent project asked for every edit).
 */
class Outlaw011InProjectWritesTest {
    private val tmp: File = Files.createTempDirectory("o11-writes").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val resolver: (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size >= 2 && parts[0] == "workspace") File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
        else File(File(tmp, "rootfs"), p.removePrefix("/"))
    }

    private fun broker(level: ApprovalLevel, plan: Boolean): Pair<ApprovalBroker, File> {
        val dir = File(tmp, "approvals-$level-$plan").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        File(tmp, "host-demo/src").mkdirs()
        return ApprovalBroker(
            dir, allowStore = File(tmp, "allow"), resolveGuestPath = resolver,
            levelFor = { level }, editsFree = { !plan },
        ) to dir
    }

    private fun cmd(c: String) = JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", "/workspace/demo"))).toString()
    private fun write(path: String) = JSONObject().put("toolCall", JSONObject().put("name", "write_to_file").put("args", JSONObject().put("TargetFile", path).put("CodeContent", "x"))).toString()
    private fun request(dir: File, id: String, body: String) = File(dir, "requests/demo__$id.json").writeText(body)
    private fun reply(dir: File, id: String) = File(dir, "replies/demo__$id.json").takeIf { it.isFile }?.let { JSONObject(it.readText()) }

    @Test fun prudentWritesInsideTheProjectWithoutACard() {
        val (b, dir) = broker(ApprovalLevel.PRUDENT, plan = false)
        request(dir, "1", write("/workspace/demo/src/A.kt"))
        request(dir, "2", write("/sdcard/Download/x.txt"))
        request(dir, "3", cmd("curl https://example.com"))
        request(dir, "4", cmd("git push origin main"))
        request(dir, "5", write("/workspace/demo/.env"))
        request(dir, "6", cmd("rm -rf /root/notes"))
        b.pollOnce()
        assertEquals("allow", reply(dir, "1")?.getString("decision"))
        for (id in listOf("2", "3", "4", "5", "6")) assertNull("$id still asks (or is refused by the hard list)", reply(dir, id)?.takeIf { it.getString("decision") == "allow" })
        assertTrue(ActionKind.EDIT_IN_PROJECT in b.autoRan.value.map { it.kind })
    }

    @Test fun planStillAsks() {
        val (b, dir) = broker(ApprovalLevel.PRUDENT, plan = true)
        request(dir, "1", write("/workspace/demo/src/A.kt"))
        b.pollOnce()
        assertNull(reply(dir, "1"))
        assertEquals(listOf("demo__1"), b.pending.value.map { it.request.id })
    }

    @Test fun thePolicySaysAWriteInsideNeverAsks() {
        for (level in ApprovalLevel.entries) assertEquals(PolicyVerdict.ALLOW, ApprovalPolicy.verdict(level, ActionKind.EDIT_IN_PROJECT))
        assertEquals(PolicyVerdict.ASK, ApprovalPolicy.verdict(ApprovalLevel.PRUDENT, ActionKind.DELETE_IN_PROJECT))
        assertEquals(PolicyVerdict.ASK, ApprovalPolicy.verdict(ApprovalLevel.AUTO, ActionKind.NETWORK))
        assertEquals(PolicyVerdict.ASK, ApprovalPolicy.verdict(ApprovalLevel.AUTO, ActionKind.WRITE_OUTSIDE_PROJECT))
        assertEquals(PolicyVerdict.ASK, ApprovalPolicy.verdict(ApprovalLevel.AUTO, ActionKind.GIT_PUSH))
    }
}
