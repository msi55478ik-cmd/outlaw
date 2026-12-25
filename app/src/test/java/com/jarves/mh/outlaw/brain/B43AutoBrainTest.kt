package com.jarves.mh.outlaw.brain

import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B4.3 (Guest 2026-10-29, « Ok » to « un Cerveau d’office pour chaque agent selon son rôle »): every agent with no Cerveau
 * gets the best-matching pack from its name, title and role — new agents at creation, existing ones once at start — and
 * a Cerveau the person picked, or cleared on purpose, is never overridden. The 4.2 seeding then fills Vécu and Mémoire.
 */
class B43AutoBrainTest {
    @get:Rule val tmp = TemporaryFolder()
    private val packs: List<ExpertPack> by lazy { ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText()) }

    private fun str(locale: String, file: String, name: String): String {
        val dir = if (locale.isEmpty()) "values" else "values-$locale"
        val xml = File("src/main/res/$dir/$file").readText()
        val m = Regex("<string name=\"" + Regex.escape(name) + "\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(xml)
        return m!!.groupValues[1].replace("\\'", "'")
    }

    // The six ready-made agents (the six default mascots' specialties), in every locale the app ships.
    private val templates = listOf(
        Triple("strings_v2.xml", "v2_agent_tpl_review", "relecteur-code"),
        Triple("strings_v2.xml", "v2_agent_tpl_tests", "debogueur"),
        Triple("strings_v2.xml", "v2_agent_tpl_watch", "audit-securite"),
        Triple("strings_v2b2.xml", "v2b2_agent_tpl_design", "designer-ui"),
        Triple("strings_v2b2.xml", "v2b2_agent_tpl_research", "chercheur"),
        Triple("strings_v2b2.xml", "v2b2_agent_tpl_docs", "redacteur"),
    )

    @Test fun theReadyMadeAgentsGetTheirExpertInEveryLocale() {
        val misses = ArrayList<String>()
        for (loc in listOf("", "fr", "es", "ar", "hi", "ru", "zh")) for ((file, key, slug) in templates) {
            val name = str(loc, file, key + "_name")
            val role = str(loc, file, key + "_role")
            val got = BrainAuto.match(name, role)
            if (got != slug) misses += "$loc/$key → $got (want $slug)"
            // The default mascots' role is « specialty · role » (v2b2_agent_default_role).
            val mascot = BrainAuto.match("Jules", "$name · $role")
            if (mascot != slug) misses += "$loc/$key as mascot → $mascot (want $slug)"
        }
        assertTrue(misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun rolesTheOwnerWritesFindTheirPack() {
        val cases = mapOf(
            ("Mariner" to "Analyste données") to "analyste-donnees",
            ("Mason" to "Développeur Android, Kotlin et Jetpack Compose") to "android-kotlin",
            ("Ava" to "Auditrice sécurité de l’appli") to "audit-securite",
            ("Mia" to "Cheffe de produit : roadmap et priorités") to "chef-produit",
            ("Noah" to "Fait de la recherche et cite ses sources") to "chercheur",
            ("Olivia" to "Débogueuse : trouve pourquoi ça plante") to "debogueur",
            ("Lucas" to "Designer UI/UX") to "designer-ui",
            ("Daniel" to "Développeur full-stack web, API et base") to "developpeur-fullstack",
            ("Liam" to "Rédacteur : articles et posts") to "redacteur",
            ("Ethan" to "Relit le code des pull requests") to "relecteur-code",
            ("Zoé" to "Rétro-ingénierie autorisée de binaires") to "retro-ingenierie-autorisee",
            ("Sam" to "Data analyst, SQL dashboards") to "analyste-donnees",
            ("Kim" to "Android developer") to "android-kotlin",
            ("Lee" to "Security auditor") to "audit-securite",
            ("Pat" to "Product manager") to "chef-produit",
            ("Ray" to "Reverse engineering of firmware") to "retro-ingenierie-autorisee",
        )
        val misses = cases.mapNotNull { (k, v) -> val got = BrainAuto.match(k.first, k.second); if (got == v) null else "${k.second} → $got (want $v)" }
        assertTrue(misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun everyAgentGetsAShippedPackAndTheSameOneEveryTime() {
        assertEquals(packs.map { it.slug }.sorted(), BrainAuto.SLUGS.sorted())
        val bare = BrainAuto.match("Bob", "")
        assertEquals("no keyword: the fallback pack", BrainAuto.FALLBACK, bare)
        assertTrue(packs.any { it.slug == BrainAuto.FALLBACK })
        // « ui » inside a word (suivi, build) is not a designer.
        assertEquals(BrainAuto.FALLBACK, BrainAuto.match("Bob", "suivi des builds quotidiens"))
        repeat(3) { assertEquals("debogueur", BrainAuto.match("Olivia", "Débogueuse")) }
        // The title counts too.
        assertEquals("chef-produit", BrainAuto.match("Bob", "", title = "Product owner"))
    }

    @Test fun aNewAgentGetsItsCerveauAtCreation() {
        val s = PersonalAgentStore(tmp.newFolder())
        val a = s.create("Olivia", "Débogueuse", AgentGlyph.BOT, AgentHue.INDIGO)
        assertEquals("debogueur", a.brain)
        assertFalse(a.brainPicked)
        assertEquals("debogueur", s.all().single().brain)
    }

    @Test fun existingAgentsGetOneOnceAtStartThenSeeded() {
        val root = File(tmp.root, "outlaw-agents").apply { mkdirs() }
        // A 4.2 agents.json: no brainPicked key, no Cerveau.
        File(root, "agents.json").writeText(
            JSONArray().put(JSONObject().put("id", "m1").put("name", "Mariner").put("role", "Analyste données").put("brain", JSONObject.NULL)).toString(),
        )
        val s = PersonalAgentStore(root)
        assertNull(s.all().single().brain)
        assertEquals(1, BrainAuto.applyAll(s))
        assertEquals("analyste-donnees", s.all().single().brain)
        assertEquals(0, BrainAuto.applyAll(s))
        val vecu = VecuStore(root)
        BrainSeed.applyAll(root, s, vecu, packs)
        assertTrue(vecu.count("m1") > 0)
        // v25: the pack's rules are not written into the Mémoire.
        assertEquals("", s.memory("m1"))
    }

    @Test fun aChosenCerveauOrAChosenNoneIsNeverOverridden() {
        val root = tmp.newFolder()
        val s = PersonalAgentStore(root)
        val a = s.create("Olivia", "Débogueuse", AgentGlyph.BOT, AgentHue.INDIGO)
        s.update(a.id) { BrainAuto.pick(it, null) }
        val b = s.create("Noah", "Débogueur", AgentGlyph.BOT, AgentHue.INDIGO)
        s.update(b.id) { BrainAuto.pick(it, "chercheur") }
        // The store is read back from disk, as at the next start.
        val again = PersonalAgentStore(root)
        assertEquals(0, BrainAuto.applyAll(again))
        assertNull(again.all().single { it.id == a.id }.brain)
        assertTrue(again.all().single { it.id == a.id }.brainPicked)
        assertEquals("chercheur", again.all().single { it.id == b.id }.brain)
        assertTrue(again.all().single { it.id == b.id }.brainPicked)
    }

    @Test fun theStartPassAndThePickerAreWired() {
        val install = File("src/main/java/com/jarves/mh/outlaw/brain/AgentBrain.kt").readText().substringAfter("fun install(")
        val auto = install.indexOf("BrainAuto.applyAll(")
        assertTrue("the start pass gives a Cerveau first", auto >= 0 && auto < install.indexOf("BrainSeed.applyAll("))
        val host = File("src/main/java/com/jarves/mh/ui/myagents/MyAgentsHost.kt").readText()
        assertTrue("a pick or a clear is remembered as the person's choice", host.contains("BrainAuto.pick("))
        assertFalse(host.contains("it.copy(brain = slug)"))
    }
}
