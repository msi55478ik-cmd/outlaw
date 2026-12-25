package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.2 A, replay of Guest's screenshots (2026-11-03): the agent opened the photo HE had just sent
 * (`.outlaw/attachments/<chat>/IMG-….jpg`) and listed workspace folders (`ls -la`) — each drew a card. Through the broker,
 * in every level (Prudent included), none of these reads may draw a card; a send still does, Libre included.
 */
class V022ApprovalReplayTest {
    private val tmp: File = Files.createTempDirectory("replay").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val resolver: (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size >= 2 && parts[0] == "workspace") File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
        else File(File(tmp, "rootfs"), p.removePrefix("/"))
    }

    private fun call(name: String, args: JSONObject) = JSONObject().put("toolCall", JSONObject().put("name", name).put("args", args)).toString()
    private fun cmd(c: String) = call("run_command", JSONObject().put("CommandLine", c).put("Cwd", "/workspace/quiet-lovelace"))

    @Test fun guestsReadsDrawNoCardInAnyLevel() {
        for (level in ApprovalLevel.entries) {
            val dir = File(tmp, "approvals-$level").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
            File(tmp, "host-quiet-lovelace/.outlaw/attachments/c7").mkdirs()
            File(tmp, "host-quiet-lovelace/.outlaw/attachments/c7/IMG-20261103-WA0048.jpg").writeBytes(byteArrayOf(-1, -40, -1, 0))
            // « Mode strict » off (the app's default): Prudent lets the reads through too.
            val b = ApprovalBroker(dir, allowStore = File(tmp, "allow-$level"), resolveGuestPath = resolver, levelFor = { level }, safeListOn = { true })
            val photo = "/workspace/quiet-lovelace/.outlaw/attachments/c7/IMG-20261103-WA0048.jpg"
            val reads = listOf(
                call("view_file", JSONObject().put("AbsolutePath", photo)),
                call("view_image", JSONObject().put("path", photo)),
                call("look_at_image", JSONObject().put("AbsolutePath", photo)),
                cmd("ls -la /workspace/quiet-lovelace"),
                cmd("ls -la /workspace/quiet-lovelace/.outlaw/attachments/c7"),
                call("search_web", JSONObject().put("query", "compose photo picker")),
                call("read_url_content", JSONObject().put("Url", "https://developer.android.com/training/data-storage/shared/photopicker")),
                cmd("git status && git log --oneline -3"),
            )
            reads.forEachIndexed { i, body -> File(dir, "requests/quiet-lovelace__r$i.json").writeText(body) }
            File(dir, "requests/quiet-lovelace__send.json").writeText(call("mcp__gmail__send_email", JSONObject().put("to", "a@b.c")))
            b.pollOnce()
            reads.indices.forEach { i ->
                val r = File(dir, "replies/quiet-lovelace__r$i.json").takeIf { it.isFile }?.let { JSONObject(it.readText()) }
                assertEquals("$level read #$i drew a card", "allow", r?.optString("decision"))
            }
            assertEquals("$level: only the send asks", listOf("quiet-lovelace__send"), b.pending.value.map { it.request.id })
            assertTrue(b.pending.value.single().request.canAlwaysAllow.not())
        }
    }

    @Test fun modeStrictStillAsksForEverything() {
        val dir = File(tmp, "approvals-strict").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        File(tmp, "host-quiet-lovelace").mkdirs()
        val b = ApprovalBroker(dir, allowStore = File(tmp, "allow-strict"), resolveGuestPath = resolver, levelFor = { ApprovalLevel.PRUDENT }, safeListOn = { false })
        File(dir, "requests/quiet-lovelace__s1.json").writeText(cmd("ls -la /workspace/quiet-lovelace"))
        b.pollOnce()
        assertEquals("the person's « Mode strict » keeps every card", listOf("quiet-lovelace__s1"), b.pending.value.map { it.request.id })
    }
}
