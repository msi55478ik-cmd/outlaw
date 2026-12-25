package com.jarves.mh.outlaw.agents

import com.jarves.mh.outlaw.brain.BrainAuto
import com.jarves.mh.outlaw.brain.ExpertPacks
import com.jarves.mh.ui.myagents.READY_MADE_SPECS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B4.3 (Guest 2026-10-29 « ajoute un bot de rétro ingénierie connecté aux vrais outils et aux meilleurs repos »): a
 * ready-made « Rétro-ingénierie » agent beside the six default mascots, through the same defaults table and the same
 * once-per-install seeding — a fresh install gets all seven; an install that already seeded the six gets the new one
 * once (as the six arrived beside the person's agents in 2.0.0-beta2), never again after it is deleted, never over a
 * taken name. Its Cerveau is the retro-ingenierie-autorisee pack, pinned as picked, so its page lists that pack's tools
 * and repos. Defensive only.
 */
class B43RetroAgentTest {
    @get:Rule val tmp = TemporaryFolder()

    private val slug = "retro-ingenierie-autorisee"
    private val locales = listOf("", "fr", "es", "ar", "hi", "ru", "zh")

    private fun str(locale: String, name: String): String? {
        val dir = if (locale.isEmpty()) "values" else "values-$locale"
        val files = File("src/main/res/$dir").listFiles { f -> f.name.endsWith(".xml") }.orEmpty()
        for (f in files) {
            val m = Regex("<string name=\"" + Regex.escape(name) + "\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(f.readText())
            if (m != null) return m.groupValues[1]
        }
        return null
    }

    private fun six() = AgentMascot.entries.map { DefaultAgent(it, it.displayName, "rôle de " + it.displayName, AgentGlyph.BOT, AgentHue.INDIGO) }
    private fun retro(name: String = "Rétro-ingénierie") =
        DefaultAgent(null, name, "Analyse les APK que tu as le droit d’étudier", AgentGlyph.BINARY, AgentHue.GRAPHITE, brain = slug, key = "RETRO")

    @Test fun theReadyMadeTableHasTheRetroAgentWithItsPinnedPack() {
        val spec = READY_MADE_SPECS.singleOrNull { it.key == "RETRO" }
        assertTrue("a RETRO ready-made spec: $READY_MADE_SPECS", spec != null)
        assertEquals(slug, spec!!.brain)
        assertEquals(AgentGlyph.BINARY, spec.glyph)
        assertTrue(slug in BrainAuto.SLUGS)
    }

    @Test fun itsPackShipsTheRealToolsAndRepos() {
        val pack = ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText()).single { it.slug == slug }
        val tools = pack.toolbox.tools.map { it.name.lowercase() }
        val repos = pack.toolbox.repos.map { (it.name + " " + it.url).lowercase() }
        val missing = listOf("radare2", "apktool", "androguard", "apkid", "flare-capa", "flare-floss", "lief", "yara", "binwalk", "diffoscope", "tshark")
            .filter { it !in tools } + listOf("skylot/jadx", "ibotpeaches/apktool", "mandiant/capa-rules", "owasp/mastg").filter { r -> repos.none { r in it } }
        assertTrue("missing from the shipped pack: $missing", missing.isEmpty())
    }

    @Test fun aFreshInstallGetsAllSevenAndTheRetroCerveauIsPinned() {
        val store = PersonalAgentStore(tmp.newFolder("fresh"))
        val added = store.seedDefaults(six() + retro())
        assertEquals(7, added.size)
        val r = store.all().single { it.name == "Rétro-ingénierie" }
        assertEquals(slug, r.brain)
        assertTrue("pinned as picked: never re-matched by role", r.brainPicked)
        assertNull("a glyph avatar, no mascot", r.mascot)
        assertEquals(AgentGlyph.BINARY.name, r.glyph)
        assertEquals(AgentHue.GRAPHITE.name, r.hue)
        // The six keep their role-matched, unpicked Cerveau.
        assertTrue(store.all().filter { it.mascot != null }.none { it.brainPicked })
        assertEquals(0, store.seedDefaults(six() + retro()).size)
    }

    @Test fun anInstallThatSeededTheSixGetsTheRetroOnceAndADeletedOneStaysDeleted() {
        val root = tmp.newFolder("old")
        // A 4.2 install: the six were seeded (legacy marker, no keys in it), the person has one agent of their own.
        val old = PersonalAgentStore(root)
        old.seedDefaults(six())
        File(root, PersonalAgentStore.SEED_MARKER).writeText("seeded 1761700000000")
        val mine = old.create("Léa", "Mon assistante", AgentGlyph.BOT, AgentHue.PINK)
        val before = old.all().size
        val store = PersonalAgentStore(root)
        val added = store.seedDefaults(six() + retro())
        assertEquals("only the new default: ${added.map { it.name }}", listOf("Rétro-ingénierie"), added.map { it.name })
        assertEquals(before + 1, store.all().size)
        assertEquals("Mon assistante", store.all().single { it.id == mine.id }.role)
        assertEquals(0, store.seedDefaults(six() + retro()).size)
        store.archive(added.single().id)
        assertEquals(0, PersonalAgentStore(root).seedDefaults(six() + retro()).size)
        assertTrue(PersonalAgentStore(root).all().none { it.name == "Rétro-ingénierie" })
    }

    @Test fun aTakenNameIsSkippedAndNotOfferedAgain() {
        val root = tmp.newFolder("taken")
        val store = PersonalAgentStore(root)
        store.seedDefaults(six())
        store.create("Rétro-ingénierie", "le mien", AgentGlyph.BOT, AgentHue.INDIGO)
        assertEquals(0, store.seedDefaults(six() + retro()).size)
        val mineOnly = store.all().single { it.name == "Rétro-ingénierie" }
        assertEquals("le mien", mineOnly.role)
        assertFalse(mineOnly.brainPicked)
        store.archive(mineOnly.id)
        assertEquals(0, store.seedDefaults(six() + retro()).size)
    }

    @Test fun nameAndRoleInTheSevenLocalesFindTheRetroPack() {
        val misses = ArrayList<String>()
        for (loc in locales) {
            val name = str(loc, "f43_agent_retro_name")
            val role = str(loc, "f43_agent_retro_role")
            if (name.isNullOrBlank() || role.isNullOrBlank()) { misses += "$loc: missing"; continue }
            if (name.length > 40) misses += "$loc: name over 40"
            val got = BrainAuto.match(name.replace("\\'", "'"), role.replace("\\'", "'"))
            if (got != slug) misses += "$loc: $name → $got"
            if (!role.contains("radare2") || !role.contains("jadx")) misses += "$loc: role names no real tool"
        }
        assertTrue(misses.joinToString("\n"), misses.isEmpty())
    }

    @Test fun theFrenchStringsFollowTheHouseTypography() {
        val fr = listOfNotNull(str("fr", "f43_agent_retro_name"), str("fr", "f43_agent_retro_role"))
        assertEquals(2, fr.size)
        for (s in fr) {
            assertFalse("straight apostrophe: $s", s.contains("'"))
            assertFalse("vouvoiement: $s", Regex("\\b(vous|votre|vos)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s))
            assertFalse("a space (not NBSP) before : ; ? ! %: $s", Regex(" [:;?!%]").containsMatchIn(s))
            assertTrue("défensif: $s", s == fr[0] || s.contains("éfensi"))
        }
    }
}
