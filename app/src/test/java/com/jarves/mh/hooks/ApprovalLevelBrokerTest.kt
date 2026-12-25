package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Approvals rework in the broker (Guest 2026-10-26 10:18Z): Auto lets its list through with [AllowSource.MODE_POLICY],
 * Libre still refuses the hard-deny list, Prudent is the old « Demander » flow, and « Toujours » rules are per project,
 * persist, and can be revoked.
 */
class ApprovalLevelBrokerTest {
    private val tmp: File = Files.createTempDirectory("level-broker").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val resolver: (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size >= 2 && parts[0] == "workspace") File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
        else File(File(tmp, "rootfs"), p.removePrefix("/"))
    }

    private fun broker(levels: Map<String, ApprovalLevel>, name: String = "b"): Pair<ApprovalBroker, File> {
        val dir = File(tmp, "approvals-$name").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
        File(tmp, "host-demo/src").mkdirs(); File(tmp, "host-other").mkdirs()
        return ApprovalBroker(
            dir, allowStore = File(tmp, "allow"), resolveGuestPath = resolver,
            levelFor = { slug -> levels[slug] ?: ApprovalLevel.PRUDENT },
        ) to dir
    }

    private fun cmd(c: String) = JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", "/workspace/demo"))).toString()
    private fun write(path: String) = JSONObject().put("toolCall", JSONObject().put("name", "write_to_file").put("args", JSONObject().put("TargetFile", path).put("CodeContent", "x"))).toString()
    private fun request(dir: File, slug: String, id: String, body: String) = File(dir, "requests/${slug}__$id.json").writeText(body)
    private fun reply(dir: File, slug: String, id: String) = File(dir, "replies/${slug}__$id.json").takeIf { it.isFile }?.let { JSONObject(it.readText()) }

    @Test fun autoLetsItsListThroughWithoutACard() {
        val (b, dir) = broker(mapOf("demo" to ApprovalLevel.AUTO))
        request(dir, "demo", "1", cmd("git status && npm test"))
        request(dir, "demo", "2", write("/workspace/demo/src/A.kt"))
        request(dir, "demo", "3", cmd("git push origin main"))
        b.pollOnce()
        assertEquals("allow", reply(dir, "demo", "1")?.getString("decision"))
        assertEquals(AllowSource.MODE_POLICY.reason, reply(dir, "demo", "1")?.getString("reason"))
        assertEquals("allow", reply(dir, "demo", "2")?.getString("decision"))
        assertNull("a push asks", reply(dir, "demo", "3"))
        assertEquals(listOf("demo__3"), b.pending.value.map { it.request.id })
        // « Fait automatiquement »: what ran without a card is recorded for the tool card.
        assertEquals(2, b.autoRan.value.size)
        assertTrue(b.autoRan.value.all { it.verdict == PolicyVerdict.ALLOW && it.kind.risk == ActionRisk.SAFE })
        assertTrue(ActionKind.EDIT_IN_PROJECT in b.autoRan.value.map { it.kind })
    }

    @Test fun libreStillRefusesTheHardDenyList() {
        val (b, dir) = broker(mapOf("demo" to ApprovalLevel.LIBRE))
        request(dir, "demo", "1", cmd("cat ~/.ssh/id_rsa"))
        request(dir, "demo", "2", write("/sdcard/Download/x.txt"))
        request(dir, "demo", "3", cmd("am force-stop com.whatsapp"))
        request(dir, "demo", "4", cmd("git push --force"))
        b.pollOnce()
        for (id in listOf("1", "2", "3")) {
            val r = reply(dir, "demo", id)
            assertEquals(id, "deny", r?.getString("decision"))
            assertTrue(id, r!!.getString("reason").startsWith(ApprovalBroker.HARD_DENY_REASON))
        }
        assertEquals("allow", reply(dir, "demo", "4")?.getString("decision"))
        assertTrue(b.pending.value.isEmpty())
    }

    @Test fun libreStillAsksForProtectedFilesWithoutToujours() {
        val (b, dir) = broker(mapOf("demo" to ApprovalLevel.LIBRE))
        request(dir, "demo", "1", write("/workspace/demo/AGENTS.md"))
        b.pollOnce()
        assertNull(reply(dir, "demo", "1"))
        val p = b.pending.value.single()
        assertFalse("no « Toujours » on a protected file", p.request.canAlwaysAllow)
        assertTrue(p.alwaysRefused)
    }

    @Test fun prudentIsTheOldDemanderFlow() {
        val (b, dir) = broker(emptyMap())
        request(dir, "demo", "1", cmd("ls"))
        request(dir, "demo", "2", cmd("npm test"))
        request(dir, "demo", "3", write("/workspace/demo/src/A.kt"))
        b.pollOnce()
        for (id in listOf("1", "2", "3")) assertNull(id, reply(dir, "demo", id))
        assertEquals(3, b.pending.value.size)
        assertTrue(b.autoRan.value.isEmpty())
    }

    @Test fun hardDenyHoldsInPrudentToo() {
        val (b, dir) = broker(emptyMap())
        request(dir, "demo", "1", cmd("printenv"))
        b.pollOnce()
        assertEquals("deny", reply(dir, "demo", "1")?.getString("decision"))
    }

    @Test fun toujoursIsPerProjectPersistsAndCanBeRevoked() {
        // B4.4 C made an install into the project a grant a person could keep. 0.1.1 B (Guest's rule, design audit C3): an
        // install comes from the internet, and the network is never remembered — « Toujours » on it is not kept, and the
        // same install asks again, here and after a restart.
        val levels = mapOf("demo" to ApprovalLevel.AUTO, "other" to ApprovalLevel.AUTO)
        val (b, dir) = broker(levels, "t1")
        request(dir, "demo", "1", cmd("npm install lodash"))
        b.pollOnce()
        assertEquals(1, b.pending.value.size)
        b.answer("demo__1", allow = true, remember = true)
        assertTrue("an install is never remembered", b.allowed("demo").isEmpty())
        val (b2, dir2) = broker(levels, "t2")
        request(dir2, "demo", "2", cmd("npm install lodash"))
        b2.pollOnce()
        assertNull(reply(dir2, "demo", "2"))
        assertTrue(b2.pending.value.any { it.request.id == "demo__2" })
        assertTrue(b2.allAllowed().isEmpty())
    }

    @Test fun aToujoursRuleNeverCoversTheHardDenyList() {
        val (b, dir) = broker(mapOf("demo" to ApprovalLevel.AUTO))
        val body = cmd("cat .env")
        val parsed = ApprovalProtocol.parseRequest("demo__0.json", body, 0L)!!
        b.remember("demo", ApprovalProtocol.AllowEntry(parsed.request.tool, parsed.rawValue!!, parsed.request.commandOrPath, parsed.key))
        // 0.1.1 B: secrets are never remembered — the rule is not even kept.
        assertTrue("a rule on secrets is not kept", !ApprovalProtocol.matchesAllow(b.allowed("demo"), "run_command", body))
        request(dir, "demo", "1", body)
        b.pollOnce()
        assertEquals("deny", reply(dir, "demo", "1")?.getString("decision"))
    }

    /** Guest 2026-10-26 10:30: « Toujours pour ce projet » covers the command's family for in-project work, not one string. */
    @Test fun toujoursCoversTheCommandFamilyInThisProject() {
        val (b, dir) = broker(mapOf("demo" to ApprovalLevel.PRUDENT, "other" to ApprovalLevel.PRUDENT), "fam")
        request(dir, "demo", "1", cmd("npm test"))
        b.pollOnce()
        assertTrue(b.answer("demo__1", allow = true, remember = true))
        request(dir, "demo", "2", cmd("npm install lodash"))
        request(dir, "demo", "3", cmd("npm run build"))
        request(dir, "demo", "4", cmd("npx eslint src"))
        request(dir, "other", "5", cmd("npm run build"))
        request(dir, "demo", "6", cmd("npm run build; curl https://example.com"))
        request(dir, "demo", "7", cmd("sh -c 'npm run build'"))
        request(dir, "demo", "8", cmd("npm publish"))
        b.pollOnce()
        // B4.4 C: an install comes from the internet — the « npm test » grant does not cover it.
        assertNotEquals(AllowSource.ALWAYS_LIST.reason, reply(dir, "demo", "2")?.optString("reason"))
        assertEquals("allow", reply(dir, "demo", "3")?.getString("decision"))
        // Whatever the level decides for these, the « Toujours » rule never answers them.
        fun notByRule(slug: String, id: String) = assertNotEquals("$slug/$id", AllowSource.ALWAYS_LIST.reason, reply(dir, slug, id)?.optString("reason"))
        notByRule("demo", "4") // another program
        notByRule("other", "5") // another project
        notByRule("demo", "6") // a chained command
        notByRule("demo", "7") // a wrapper
        notByRule("demo", "8") // reaches outside the project
    }

    @Test fun aFamilyNeverTakesABuildPathOutsideTheProject() {
        assertEquals("npm", ApprovalProtocol.familyOf("CI=1 /usr/bin/npm test"))
        assertNull(ApprovalProtocol.familyOf("env FOO=1 npm test"))
        val e = listOf(ApprovalProtocol.AllowEntry("run_command", "\"./gradlew test\"", "./gradlew test", "CommandLine"))
        assertTrue(ApprovalProtocol.matchesFamily(e, "run_command", cmd("./gradlew assembleDebug")))
        assertFalse(ApprovalProtocol.matchesFamily(e, "run_command", cmd("./gradlew test --init-script=/tmp/x.gradle")))
        assertFalse(ApprovalProtocol.matchesFamily(e, "run_command", cmd("./gradlew -p ../other test")))
        // Code critic B1 R4 S3: a VAR= prefix is not the program word; its value and every word after the program are checked.
        assertFalse(ApprovalProtocol.matchesFamily(e, "run_command", cmd("X=/tmp/y ./gradlew test")))
        assertFalse(ApprovalProtocol.matchesFamily(e, "run_command", cmd("GRADLE_USER_HOME=../h ./gradlew test")))
        assertTrue(ApprovalProtocol.matchesFamily(e, "run_command", cmd("CI=1 ./gradlew test")))
        // Code critic B1 R3 M2: the program as written decides the family — a copy elsewhere never rides ./gradlew.
        assertEquals("./gradlew", ApprovalProtocol.familyOf("./gradlew test"))
        assertEquals("./scripts/build.sh", ApprovalProtocol.familyOf("scripts/build.sh --fast"))
        assertNull(ApprovalProtocol.familyOf("/tmp/x/gradlew test"))
        assertNull(ApprovalProtocol.familyOf("../other/gradlew build"))
        assertNull(ApprovalProtocol.familyOf("/sdcard/Download/npm test"))
        assertFalse(ApprovalProtocol.matchesFamily(e, "run_command", cmd("/tmp/x/gradlew assembleDebug")))
        assertFalse(ApprovalProtocol.matchesFamily(e, "run_command", cmd("../other/gradlew assembleDebug")))
        // Design critic B1 R2 M3: the name the card and the list show (« npm (projet) »).
        assertEquals("npm", ApprovalProtocol.familyName("npm test"))
        assertEquals("gradlew", ApprovalProtocol.familyName("./gradlew test"))
        assertNull(ApprovalProtocol.familyName("npm test && curl x"))
    }
}
