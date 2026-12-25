package com.jarves.mh.ui.v021.plugins

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.RoutineEngine
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.ScheduleStore
import com.jarves.mh.outlaw.run.Schedules
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.runtime.antigravityWorkspacePrompt
import com.jarves.mh.ui.v021.V021PluginFences
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.1 lane P (n°8, n°7, n°22): catalogue, proposal and automation blocks, routine engine per automation. */
class V021PCatalogTest {
    private fun asset(): String = listOf(File("src/main/assets/v021p/plugins.json"), File("app/src/main/assets/v021p/plugins.json")).first { it.isFile }.readText()
    private val presets = PluginCatalog.appPresets()

    @Test fun everyListedPluginIsOneTheAppReallyInstalls() {
        val ids = JSONObject(asset()).getJSONArray("plugins").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
        val all = PluginCatalog.parse(asset(), "fr", presets)
        assertEquals("no entry dropped: each maps to a RemotePresets id", ids, all.map { it.id })
        assertTrue(all.all { p -> RemotePresets.all.any { it.id == p.preset } })
        assertEquals("KNOWN_IDS follows the asset", ids, PluginCatalog.KNOWN_IDS.keys.toList())
        for (refused in listOf("figma", "firebase")) assertNull("$refused cannot be installed, so not listed", PluginCatalog.byId(all, refused))
        assertTrue(all.size >= 12)
        for (partner in listOf("linear", "notion", "stripe", "supabase", "vercel", "canva")) assertNotNull(partner, PluginCatalog.byId(all, partner))
    }

    @Test fun everyLocaleHasItsOwnWordsAndHttpsSite() {
        for (lang in listOf("en", "fr", "es", "ar", "hi", "ru", "zh")) {
            val list = PluginCatalog.parse(asset(), lang, presets)
            assertEquals(lang, PluginCatalog.KNOWN_IDS.size, list.size)
            assertTrue(lang, list.all { it.line.isNotBlank() && it.about.isNotBlank() && it.prompts.size >= 2 && it.site.startsWith("https://") })
        }
        val fr = PluginCatalog.byId(PluginCatalog.parse(asset(), "fr", presets), "linear")!!
        val en = PluginCatalog.byId(PluginCatalog.parse(asset(), "en", presets), "linear")!!
        assertEquals("Tickets, projets et cycles", fr.line)
        assertEquals("Issues, projects and cycles", en.line)
        assertEquals("unknown locale reads English", en.line, PluginCatalog.byId(PluginCatalog.parse(asset(), "de", presets), "linear")!!.line)
    }

    @Test fun anEntryWhosePresetTheAppDoesNotKnowIsNotShown() {
        val list = PluginCatalog.parse(asset(), "fr", presets - "linear")
        assertNull(PluginCatalog.byId(list, "linear"))
        assertTrue(PluginCatalog.parse("{not json", "fr", presets).isEmpty())
    }

    @Test fun searchIgnoresAccentsAndCaseAndShelvesComeInAntigravitysOrder() {
        val fr = PluginCatalog.parse(asset(), "fr", presets)
        val hits = PluginCatalog.search(fr, "DEPLOIEMENT").map { it.id }
        assertTrue(hits.toString(), "vercel" in hits && "netlify" in hits)
        assertEquals(fr, PluginCatalog.search(fr, "  "))
        val shelves = PluginCatalog.shelves(fr)
        assertNull("« À la une » first", shelves.first().first)
        assertEquals(listOf(null, PluginShelf.DEV, PluginShelf.PRODUCTIVITY, PluginShelf.HOSTING), shelves.map { it.first })
        assertEquals("each plugin once", fr.size, shelves.sumOf { it.second.size })
    }

    @Test fun statusFollowsTheSettingsAndTheVault() {
        assertEquals(PluginStatus.AVAILABLE, pluginStatus(PluginAuth.OAUTH, on = false, signedIn = false, needsReauth = false, connecting = false, keySaved = false))
        assertEquals(PluginStatus.CONNECTING, pluginStatus(PluginAuth.OAUTH, on = true, signedIn = false, needsReauth = false, connecting = true, keySaved = false))
        assertEquals(PluginStatus.ACTIVE, pluginStatus(PluginAuth.OAUTH, on = true, signedIn = true, needsReauth = false, connecting = false, keySaved = false))
        assertEquals(PluginStatus.NEEDS_SIGN_IN, pluginStatus(PluginAuth.OAUTH, on = true, signedIn = true, needsReauth = true, connecting = false, keySaved = false))
        assertEquals(PluginStatus.NEEDS_SIGN_IN, pluginStatus(PluginAuth.OAUTH, on = true, signedIn = false, needsReauth = false, connecting = false, keySaved = false))
        assertEquals("off with its account kept", PluginStatus.DISABLED, pluginStatus(PluginAuth.OAUTH, on = false, signedIn = true, needsReauth = false, connecting = false, keySaved = false))
        assertEquals(PluginStatus.ACTIVE, pluginStatus(PluginAuth.NONE, on = true, signedIn = false, needsReauth = false, connecting = false, keySaved = false))
        assertEquals(PluginStatus.AVAILABLE, pluginStatus(PluginAuth.KEY, on = true, signedIn = false, needsReauth = false, connecting = false, keySaved = false))
        assertFalse(PluginStatus.AVAILABLE.added)
        assertTrue(PluginStatus.DISABLED.added)
    }

    @Test fun aProposalBlockIsACardOnlyForAPluginOfTheCatalogueWithAReason() {
        assertEquals(PluginProposal("linear", "Pour lire tes tickets."), PluginProposal.parse("""{"id":"Linear","why":"  Pour lire   tes tickets. "}"""))
        assertNull(PluginProposal.parse("""{"id":"figma","why":"Pour la maquette"}"""))
        assertNull(PluginProposal.parse("""{"id":"linear"}"""))
        assertNull(PluginProposal.parse("linear"))
        assertTrue(V021PluginFences.handles("outlaw-plugin", """{"id":"notion","why":"Tes notes de réunion sont là."}"""))
        assertFalse("a bad block stays code", V021PluginFences.handles("outlaw-plugin", """{"id":"nope","why":"x"}"""))
        assertFalse(V021PluginFences.handles("json", """{"id":"notion","why":"x"}"""))
    }

    @Test fun aScheduleBlockNeedsAValidTimeAndRepeat() {
        val d = AutomationDraft.parse("""{"title":"Résumé des PR","prompt":"Résume mes PR ouvertes","repeat":"daily","time":"8:05"}""")!!
        assertEquals(AutomationDraft("Résumé des PR", "Résume mes PR ouvertes", ScheduleRepeat.DAILY, 8, 5, 1), d)
        assertEquals(ScheduleRepeat.WEEKLY to 3, AutomationDraft.parse("""{"prompt":"x","repeat":"WEEKLY","time":"18:00","day":3}""")!!.let { it.repeat to it.day })
        assertNotNull("hourly needs no time", AutomationDraft.parse("""{"prompt":"x","repeat":"hourly"}"""))
        assertNull(AutomationDraft.parse("""{"prompt":"x","repeat":"daily","time":"25:00"}"""))
        assertNull(AutomationDraft.parse("""{"prompt":"x","repeat":"daily"}"""))
        assertNull(AutomationDraft.parse("""{"prompt":"x","repeat":"monthly","time":"08:00"}"""))
        assertNull(AutomationDraft.parse("""{"prompt":"","repeat":"daily","time":"08:00"}"""))
        assertEquals("title from the prompt", "Résume mes PR", AutomationDraft.parse("""{"prompt":"Résume mes PR","repeat":"daily","time":"08:00"}""")!!.title)
        assertTrue(V021PluginFences.handles("outlaw-schedule", """{"prompt":"x","repeat":"daily","time":"08:00"}"""))
        assertFalse(V021PluginFences.handles("outlaw-schedule", """{"prompt":"x"}"""))
    }

    private fun schedules(dir: File) = Schedules(ScheduleStore(File(dir, "s.json")), submit = {}, projectMode = { ProjectApprovalMode.DEMANDER })

    @Test fun anAutomationRunsOnTheChatsEngineAndModelAndIsCreatedOncePerCard() {
        val dir = kotlin.io.path.createTempDirectory("v021p").toFile()
        val s = schedules(dir)
        val d = AutomationDraft("PR", "Résume mes PR", ScheduleRepeat.DAILY, 8, 0)
        val first = createAutomation(s, "p", "c", d, "m1:0", ProjectApprovalMode.AUTO, EngineId.ANTIGRAVITY, "gemini-3-pro") as AutomationResult.Created
        val again = createAutomation(s, "p", "c", d, "m1:0", ProjectApprovalMode.AUTO, EngineId.ANTIGRAVITY, "gemini-3-pro") as AutomationResult.Created
        assertEquals("the same card never creates twice", first.schedule.id, again.schedule.id)
        assertEquals(1, s.list.value.size)
        assertEquals(RoutineEngine(EngineId.ANTIGRAVITY, "gemini-3-pro"), s.engineFor(first.schedule))
        assertEquals("never Auto by itself: the stricter of the chat's and the project's", ProjectApprovalMode.DEMANDER, first.schedule.mode)
        // Stored and read back.
        val reread = schedules(dir).list.value.single()
        assertEquals(Triple(EngineId.ANTIGRAVITY, "gemini-3-pro", "m1:0"), Triple(reread.engine, reread.model, reread.origin))
        // An agent routine keeps its agent's choice.
        val agent = s.add("p", "c", "a", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY, agentId = "ag", engine = EngineId.CODEX, model = "m")
        assertNull(agent.engine)
        assertNull(agent.model)
        // Without an engine: as before (the default engine).
        val plain = s.add("p", "c", "b", "y", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY)
        assertEquals(EngineId.OUTLAW, s.engineFor(plain).engine)
        dir.deleteRecursively()
    }

    @Test fun theChatsEngineMapsToTheRunHostsEngine() {
        assertEquals(EngineId.ANTIGRAVITY, runEngineOf(com.jarves.mh.model.AgentKind.ANTIGRAVITY))
        assertEquals(EngineId.CODEX, runEngineOf(com.jarves.mh.model.AgentKind.CODEX))
        assertNull(runEngineOf(null))
    }

    @Test fun antigravityHearsAboutTheCardsOnTheFirstMessageOnly() {
        val first = antigravityWorkspacePrompt("demo", "Salut", tree = "app/")
        assertTrue(first, "```outlaw-plugin" in first && "```outlaw-schedule" in first && "linear" in first)
        assertTrue("inside the workspace block", first.indexOf("outlaw-plugin") < first.indexOf("</pocketdev_workspace>"))
        val later = antigravityWorkspacePrompt("demo", "Salut")
        assertFalse("outlaw-plugin" in later)
        assertTrue(later.endsWith("Salut"))
    }
}
