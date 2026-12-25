package com.jarves.mh.b44

import com.jarves.mh.hooks.ActionKind
import com.jarves.mh.hooks.ActionRisk
import com.jarves.mh.hooks.ApprovalLevel
import com.jarves.mh.hooks.ApprovalPolicy
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.PolicyVerdict
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4.4 C, expiring approvals. A « Toujours autoriser » grant now ends ([ApprovalProtocol.ALWAYS_TTL_MS]); a grant saved
 * before 4.4 has no end date and counts as ended (its card comes back once, then the person decides again). A grant
 * is never silent outside the project: « Toujours » is offered, and the remembered list matches, only for what stays
 * inside the project (the classifier's SAFE kinds). The rules that stay: Auto runs quietly inside the project and asks
 * for the network (installs, clones), paths outside it, /sdcard, secrets, a push, a program it cannot resolve, and
 * every Blender MCP call.
 */
class B44ExpiringApprovalsTest {
    private val day = 86_400_000L
    private val ctx = ApprovalPolicy.Context("boutique")
    private fun bash(cmd: String) = JSONObject().put("command", cmd)

    @Test fun aGrantEndsAndAnOldGrantCountsAsEnded() {
        val now = 1_000 * day
        val fresh = ApprovalProtocol.AllowEntry("Bash", "npm test", "npm test", "command", expiresAt = now + ApprovalProtocol.ALWAYS_TTL_MS)
        val ended = fresh.copy(raw = "npm run lint", display = "npm run lint", expiresAt = now - 1)
        val legacy = ApprovalProtocol.parseAllow("Bash\tnpm run build\tnpm run build\tcommand").single()
        assertEquals(0L, legacy.expiresAt)
        assertEquals(listOf(fresh), ApprovalProtocol.live(listOf(fresh, ended, legacy), now))
        val back = ApprovalProtocol.parseAllow(fresh.line()).single()
        assertEquals(fresh, back)
        assertEquals(7, (ApprovalProtocol.ALWAYS_TTL_MS / day).toInt())
        assertEquals(7, fresh.daysLeft(now))
        assertEquals(1, fresh.daysLeft(fresh.expiresAt - 1))
    }

    /** A grant ends after seven days (never later), only live grants match, and ended ones leave the file. */
    @Test fun theBrokerMatchesOnlyLiveGrantsAndWritesAnEnd() {
        var now = 1_000_000_000L
        val dir = java.nio.file.Files.createTempDirectory("b44-allow").toFile()
        try {
            val broker = com.jarves.mh.hooks.ApprovalBroker(File(dir, "q"), clock = { now }, allowStore = File(dir, "allow"))
            val ttl = com.jarves.mh.hooks.ApprovalProtocol.ALWAYS_TTL_MS
            broker.remember("boutique", com.jarves.mh.hooks.ApprovalProtocol.AllowEntry("Bash", "npm test", "npm test"))
            assertEquals(now + ttl, broker.allowed("boutique").single().expiresAt)
            // A grant handed in with a longer end is cut to seven days.
            broker.remember("boutique", com.jarves.mh.hooks.ApprovalProtocol.AllowEntry("Bash", "npm run build", "npm run build", expiresAt = now + 100 * ttl))
            assertTrue(broker.allowed("boutique").all { it.expiresAt <= now + ttl })
            assertEquals(2, com.jarves.mh.hooks.ApprovalProtocol.live(broker.allowed("boutique"), now).size)
            now += ttl + 1
            assertTrue("an ended grant answers nothing", com.jarves.mh.hooks.ApprovalProtocol.live(broker.allowed("boutique"), now).isEmpty())
            // The next write drops what ended (a pre-4.4 line with no end too).
            broker.remember("boutique", com.jarves.mh.hooks.ApprovalProtocol.AllowEntry("Bash", "ls", "ls"))
            assertEquals(listOf("ls"), broker.allowed("boutique").map { it.raw })
            // The broker's matching itself reads the live list only.
            assertTrue("ApprovalProtocol.live(allowed(parsed.slug), now)" in File("src/main/java/com/jarves/mh/hooks/ApprovalBroker.kt").readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun alwaysIsOfferedOnlyInsideTheProject() {
        val inside = ApprovalPolicy.decide(ApprovalLevel.PRUDENT, "Bash", bash("npm test"), ctx)
        assertEquals(ActionRisk.SAFE, inside.kind.risk)
        assertTrue("an in-project build may be remembered", inside.canAlways)
        for (cmd in listOf("curl https://example.org", "git push origin main", "cat ~/.ssh/id_rsa", "cp a.txt /sdcard/Download/a.txt", "git clone https://github.com/a/b")) {
            val d = ApprovalPolicy.decide(ApprovalLevel.AUTO, "Bash", bash(cmd), ctx)
            assertFalse("$cmd: never « Toujours » (${d.kind})", d.canAlways)
        }
        // Code review MUST 1: an install that also reaches the internet, a path elsewhere or an unknown program is judged by
        // that — never an « install » card a seven-day grant could answer.
        for (cmd in listOf("npm install github:a/b", "npm i user/repo", "npm install ../../other/x.tgz", "npm ci && some-unresolved-prog", ".venv/bin/pip install --target /root/elsewhere x")) {
            val d = ApprovalPolicy.decide(ApprovalLevel.AUTO, "Bash", bash(cmd), ctx)
            assertFalse("$cmd: never « Toujours » (${d.kind})", d.canAlways)
            assertNotEquals(cmd, ActionKind.INSTALL_IN_PROOT, d.kind)
        }
    }

    @Test fun autoStaysQuietInsideAndAsksForWhatLeaves() {
        fun auto(cmd: String) = ApprovalPolicy.decide(ApprovalLevel.AUTO, "Bash", bash(cmd), ctx).verdict
        assertEquals(PolicyVerdict.ALLOW, auto("npm test"))
        assertEquals(PolicyVerdict.ALLOW, auto("ls src"))
        for (cmd in listOf(
            "curl -O https://example.org/x.tgz", // network
            "git clone https://github.com/a/b", // clone
            "pip install requests", // install from the network
            "npm install left-pad", // install from the network
            "cat /etc/hosts > /root/elsewhere.txt", // outside path
            "git push origin main", // push
        )) assertEquals(cmd, PolicyVerdict.ASK, auto(cmd))
        // /sdcard and secrets are stricter still: a write to shared storage and a key read are refused outright.
        assertEquals(PolicyVerdict.DENY, auto("cp a.txt /sdcard/Download/a.txt"))
        assertEquals(PolicyVerdict.DENY, auto("cat ~/.ssh/id_rsa"))
        // A program Outlaw cannot vouch for (fetched on the fly, or from outside the project) is never silent; the
        // project's own scripts (./tool) are project code and stay quiet (Guest 2026-10-26).
        for (cmd in listOf("npx some-random-pkg", "/tmp/x/gradlew test")) assertNotEquals(cmd, PolicyVerdict.ALLOW, auto(cmd))
        assertEquals(PolicyVerdict.ASK, auto("cat /sdcard/Download/notes.txt"))
    }

    @Test fun everyBlenderMcpCallAsks_evenOneTheServerCallsReadOnly() {
        val readOnly = ApprovalPolicy.Context("boutique", mcpReadOnly = { true })
        for (tool in listOf("mcp__Blender__get_scene_info", "mcp__BlenderMCP__get_object", "mcp__blender__get_scene_info", "mcp__outlaw__blender_get_object", "mcp__blender__execute_blender_code")) {
            val d = ApprovalPolicy.decide(ApprovalLevel.AUTO, tool, JSONObject(), readOnly)
            assertEquals(tool, PolicyVerdict.ASK, d.verdict)
            assertFalse(tool, d.canAlways)
        }
    }
}
