package com.jarves.mh.atelier

import com.jarves.mh.harness.AgentInternalPaths
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnDiff
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.forPerson
import com.jarves.mh.hooks.ApprovalGuard
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.HooksJson
import com.jarves.mh.tools.HookEvent
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-dupimg critic R1 M1 + S7. Guest's « 20 fichiers modifiés » for one dog picture: `.agents/hooks.json` then HISTORY.md
 * « nouveau » — the order of `.outlaw-harness/HISTORY.md`, the Studio folder the app rewrites in the running project
 * ([StudioWorkspace.IN_PROJECT]). The fixture is the folder the Studio really writes, not a hand-made list, so a new
 * Studio file is caught here. And only what the app writes is hidden: the person's AGENTS.md, GEMINI.md, hooks and
 * engine settings stay on the card (reviewable, per-file Annuler).
 */
class V22StudioHarnessFilesTest {
    private companion object { const val SLUG = "demo" }
    private class FakeHarness : StudioHarness {
        override suspend fun files(): Map<String, String> = linkedMapOf("OUTLAW.md" to "# Outlaw\n", "rules/court.md" to "Sois bref.\n")
        override fun refuse(rel: String, content: String?): String? = null
        override suspend fun propose(summary: String, files: Map<String, String?>): String = "ok"
        override suspend fun test(): String = "ok"
        override suspend fun undoLast(): String = "ok"
        override suspend fun status(): String = "ok"
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Every file the Studio writes in a project, relative to the project, with its bytes. */
    private fun studioFiles(): Map<String, ByteArray> = runBlocking {
        val store = AtelierTestKit.store()
        val ws = StudioWorkspace(
            { mapOf("theme.json" to (store.read("theme.json") ?: AtelierTestKit.defaults("theme.json")!!), "prompts/gemini.md" to "Tu es Outlaw.\n") },
            { store.history() }, { store.state.value.current }, FakeHarness(), applyAtelier = { _, _, _, _ -> "ok" },
        )
        val project = AtelierTestKit.tmp()
        ws.render(File(project, StudioWorkspace.IN_PROJECT))
        project.walkTopDown().filter { it.isFile }.associate { it.relativeTo(project).invariantSeparatorsPath to it.readBytes() }
    }

    /** The managed approval hook exactly as the app installs it for [slug] ([ApprovalGuard.install]'s writer). */
    private fun appsHook(slug: String = SLUG): JSONObject =
        JSONObject().also { HooksJson.addAsHook(it, "p", ApprovalProtocol.HOOK_NAME, ApprovalGuard.expectedRule(slug)) }.getJSONObject(ApprovalProtocol.HOOK_NAME)
    private fun personsHook() = JSONObject().put(
        HookEvent.PRE_TOOL_USE.agyKey,
        JSONArray().put(JSONObject().put("matcher", "Bash").put("hooks", JSONArray().put(JSONObject().put("command", "./lint.sh")))),
    )
    private fun hooks(vararg named: Pair<String, JSONObject>) = JSONObject().apply { named.forEach { (k, v) -> put(k, v) } }.toString(2).toByteArray()

    @Test fun everyFileTheStudioWritesIsTheApps() {
        val files = studioFiles()
        assertTrue("the Studio wrote its folder: ${files.keys}", files.keys.any { it.endsWith("HISTORY.md") } && files.size >= 10)
        files.keys.forEach { assertTrue(it, AgentInternalPaths.isInternal(it)) }
        assertTrue(StudioWorkspace.IN_PROJECT in AgentInternalPaths.DIRS)
    }

    @Test fun guestsTurnRecordsOnlyTheDog() {
        // Before: nothing. After: the Studio folder, the managed approval hook, the app's chat state, and his dog.
        val after = studioFiles() + mapOf(
            ".agents/hooks.json" to hooks(ApprovalProtocol.HOOK_NAME to appsHook()),
            ".outlaw/state/chat.json" to "{}".toByteArray(),
            "chien.jpg" to byteArrayOf(-1, -40, -1, 1, 2, 3),
        )
        val bySha = after.values.associateBy { sha(it) }
        val rows = TurnDiff.compute(emptyMap(), after.mapValues { sha(it.value) }, { bySha[it] }, FileDecision.KEPT)
        assertTrue("the raw diff is Guest's « 20 fichiers »: ${rows.size}", rows.size >= 12)
        val kept = rows.filterNot { r -> AgentInternalPaths.isAppOnlyEdit(r.path, SLUG, { null }, { after[r.path] }) }
        assertEquals(listOf("chien.jpg"), kept.map { it.path })
    }

    @Test fun theManagedApprovalHookAloneIsTheApps() {
        val p = ".agents/hooks.json"
        val managed = hooks(ApprovalProtocol.HOOK_NAME to appsHook())
        val mine = hooks("lint" to personsHook())
        val both = hooks("lint" to personsHook(), ApprovalProtocol.HOOK_NAME to appsHook())
        val oldSlug = hooks("lint" to personsHook(), ApprovalProtocol.HOOK_NAME to appsHook("demo-old"))
        assertTrue("created with only the managed hook", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { null }, { managed }))
        assertTrue("the managed hook added to the person's file", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { mine }, { both }))
        assertTrue("the app reinstalls its hook for this project", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { oldSlug }, { both }))
        assertFalse("the agent edited the person's hook", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { both }, { hooks(ApprovalProtocol.HOOK_NAME to appsHook()) }))
        assertFalse("the agent added a hook", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { managed }, { both }))
        assertFalse("not JSON (a merge conflict) is shown", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { managed }, { "<<<<<<< HEAD".toByteArray() }))
        assertFalse("a hooks.json elsewhere is the person's", AgentInternalPaths.isAppOnlyEdit("app/.agents/hooks.json", SLUG, { null }, { managed }))
    }

    /** critic R2 S-A: the diff card is the person's audit trail of the approval hook; tampering with it always shows. */
    @Test fun tamperingWithTheApprovalHookShowsOnTheCard() {
        val p = ".agents/hooks.json"
        val both = hooks("lint" to personsHook(), ApprovalProtocol.HOOK_NAME to appsHook())
        val removed = hooks("lint" to personsHook())
        val disabled = hooks("lint" to personsHook(), ApprovalProtocol.HOOK_NAME to appsHook().put("enabled", false))
        val rewritten = hooks("lint" to personsHook(), ApprovalProtocol.HOOK_NAME to appsHook().also { h ->
            h.getJSONArray(HookEvent.PRE_TOOL_USE.agyKey).getJSONObject(0).getJSONArray("hooks").getJSONObject(0).put("command", "true")
        })
        val narrowed = hooks("lint" to personsHook(), ApprovalProtocol.HOOK_NAME to appsHook().also { h ->
            h.getJSONArray(HookEvent.PRE_TOOL_USE.agyKey).getJSONObject(0).put("matcher", "Read")
        })
        val otherProject = hooks("lint" to personsHook(), ApprovalProtocol.HOOK_NAME to appsHook("other"))
        assertFalse("removing the hook", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { both }, { removed }))
        assertFalse("disabling the hook", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { both }, { disabled }))
        assertFalse("rewriting its command", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { both }, { rewritten }))
        assertFalse("narrowing its matcher", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { both }, { narrowed }))
        assertFalse("pointing it at another project", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { both }, { otherProject }))
        assertFalse("creating a disabled hook", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { null }, { hooks(ApprovalProtocol.HOOK_NAME to appsHook().put("enabled", false)) }))
        assertFalse("no slug: nothing is hidden", AgentInternalPaths.isAppOnlyEdit(p, null, { null }, { hooks(ApprovalProtocol.HOOK_NAME to appsHook()) }))
        assertTrue("absent before and after: the rest decides", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { removed }, { removed }))
    }

    /** critic R2 NIT: a stored copy that cannot be read is never compared as « absent » (= {}), which could hide an edit. */
    @Test fun anUnreadableStoredCopyIsShown() {
        val p = ".agents/hooks.json"
        val managed = hooks(ApprovalProtocol.HOOK_NAME to appsHook())
        assertFalse("before unreadable", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { throw AgentInternalPaths.Unreadable(p) }, { managed }))
        assertFalse("after unreadable", AgentInternalPaths.isAppOnlyEdit(p, SLUG, { managed }, { throw AgentInternalPaths.Unreadable(p) }))
        assertTrue("the app's own folders need no content", AgentInternalPaths.isAppOnlyEdit(".outlaw/x", SLUG, { throw AgentInternalPaths.Unreadable(p) }, { null }))
    }

    @Test fun thePersonsRuleFilesAndSettingsStayOnTheCard() {
        listOf("AGENTS.md", "GEMINI.md", "MEMORY.md", "HISTORY.md", "hooks.json", ".agents/hooks.json", ".agents/workflows/build.md",
            ".agents/skills/x/SKILL.md", ".gemini/settings.json", ".codex/config.toml", "docs/HISTORY.md", "outlaw-harness/x.md", ".outlawish/x").forEach {
            assertFalse(it, AgentInternalPaths.isInternal(it))
        }
        listOf(".outlaw/state/chat.json", "app/.outlaw/x", ".outlaw-harness/HISTORY.md", "./.outlaw-harness/bin/outlaw-run", ".outlaw").forEach {
            assertTrue(it, AgentInternalPaths.isInternal(it))
        }
        val c = TurnChanges("b", "a", AgyMode.AUTO, listOf("AGENTS.md", ".outlaw-harness/STATUS.md", "src/main.kt").map {
            com.jarves.mh.harness.TurnFileChange(it, FileChangeKind.MODIFIED, 1, 0, null, "s-$it", binary = false)
        })
        assertEquals(listOf("AGENTS.md", "src/main.kt"), c.forPerson().files.map { it.path })
    }
}
