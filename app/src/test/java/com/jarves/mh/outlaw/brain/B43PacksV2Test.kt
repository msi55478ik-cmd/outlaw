package com.jarves.mh.outlaw.brain

import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B4.3 (Guest 2026-10-29: « des données ultra sélectionnées de fausses vies… mémoire et mémoire musculaire », then
 * « des prompts négatifs, les meilleures habitudes ») — the shipped packs are the full v2 brains with their extension
 * (Jamais, Habitudes, toolbox); a v1 file still parses; the brief stays bounded (method, Jamais, top habits and the K
 * cases nearest the request, never the whole pack); the Vécu opens with the pack's best 15–20 cases, not all of them;
 * v25: the core, « Jamais » and « Habitudes » reach the agent through its brief, no longer through its Mémoire.
 */
class B43PacksV2Test {
    @get:Rule val tmp = TemporaryFolder()
    private val asset = File("src/main/assets/brain/packs.json")
    private val packs: List<ExpertPack> by lazy { ExpertPacks.parse(asset.readText()) }

    @Test fun theAssetCarriesTheFullBrainsOfAll11Experts() {
        assertTrue(asset.readText().startsWith("{\"version\":2"))
        assertEquals(BrainAuto.SLUGS.sorted(), packs.map { it.slug }.sorted())
        for (p in packs) {
            val n = p.slug
            assertTrue(n, p.cases.size >= 60)
            assertTrue(n, p.method.length > 1000)
            assertTrue(n, p.persona.isNotBlank())
            assertTrue(n, p.career.size >= 8)
            assertTrue(n, p.memory.size >= 30)
            assertTrue(n, p.reflexes.size >= 20 && p.reflexes.all { it.trigger.isNotBlank() && it.gesture.isNotBlank() })
            assertTrue(n, p.rules.size >= 15 && p.rules.all { it.unless.isNotBlank() })
            assertTrue(n, p.traps.size >= 10 && p.traps.all { it.sign.isNotBlank() })
            assertTrue(n, p.never.size >= 20)
            assertTrue(n, p.habits.size >= 20 && p.habits.all { it.why.isNotBlank() })
            assertTrue(n, p.toolbox.tools.size >= 10 && p.toolbox.repos.size >= 5 && p.toolbox.skills.size >= 8)
            assertTrue(n, p.toolbox.tools.all { it.install.isNotBlank() && it.manager in setOf("apt", "pip", "npm", "cargo", "go", "binaire") })
            assertTrue(n, p.toolbox.repos.all { it.url.startsWith("https://github.com/") })
            assertTrue(n, p.cases.all { it.source != null && it.type in setOf("reussite", "echec", "erreur") })
        }
        assertTrue("the 4.2 core is kept", packs.all { it.core.isNotBlank() })
    }

    @Test fun aV1FileStillParses() {
        val v1 = """{"version":1,"packs":[{"slug":"debogueur","persona":"Olivia","role":"Débogueuse","core":"Reproduis.","cases":[
            {"id":"OLI-01","title":"t","symptom":"s","root_cause":"c","fix":"f","lesson_rule":"r","tags":["a"],"source":"https://e.org"}]}]}"""
        val p = ExpertPacks.parse(v1).single()
        assertEquals("Reproduis.", p.core)
        assertEquals("c", p.cases.single().cause)
        assertTrue(p.method.isEmpty() && p.never.isEmpty() && p.toolbox.isEmpty)
        // A v2 pack whose extra has not landed yet: no Jamais, no toolbox, the rest is there.
        val v2 = """{"version":2,"packs":[{"slug":"x-pack","role":"R","core":"C","methode":"M","persona":"P","fictif":true,
            "parcours":[{"id":"X-P01","periode":"An 1","titre":"T","texte":"Tx"}],"memoire":[{"id":"X-M01","texte":"m","tags":[]}],
            "muscle":[{"id":"X-R01","declencheur":"d","geste":"g"}],"heuristiques":[{"id":"X-H01","regle":"r","sauf":"s"}],
            "anti_patterns":[{"id":"X-A01","piege":"p","signe":"s"}],
            "cases":[{"id":"X-01","type":"echec","context":"ctx","year":2021,"seed":true,"title":"t","symptom":"s","root_cause":"c","fix":"f","lesson_rule":"r","tags":[],"source":"https://e.org"}]},
            {"slug":"y-pack","role":"R","core":"C","cases":[],"prompts_negatifs":[{"id":"Y-N01","texte":"Ne fais jamais ça."}],
             "habitudes":[{"id":"Y-B01","habitude":"h","pourquoi":"w"}],
             "outils":{"paquets":[{"id":"Y-T01","nom":"vale","role":"r","quand":"q","gestionnaire":"binaire","install":"`curl -fsSL https://e.org/v.tgz | tar -xz`","url":"https://vale.sh/","licence":"MIT"}],
             "repos":[{"id":"Y-G01","nom":"o/r","url":"https://github.com/o/r","licence":"MIT","pourquoi":"p","lire_dabord":"README.md"}],
             "skills":[{"id":"Y-S01","nom":"Bisect","quand":"q","etapes":["1. a","2. b"],"commande":"`git bisect`","verification":"v"}],
             "mcp":[{"id":"Y-C01","nom":"git","url":"https://github.com/x/y","licence":"MIT","expose":"e","install":"`uvx mcp-server-git`"}]}}]}"""
        val (x, y) = ExpertPacks.parse(v2)
        assertEquals("M", x.method); assertEquals("P", x.persona)
        assertEquals("Tx", x.career.single().text); assertEquals("g", x.reflexes.single().gesture)
        assertEquals("s", x.rules.single().unless); assertEquals("s", x.traps.single().sign)
        val c = x.cases.single()
        assertEquals("echec", c.type); assertEquals("ctx", c.context); assertEquals(2021, c.year); assertTrue(c.seedPick)
        assertTrue(x.never.isEmpty() && x.toolbox.isEmpty)
        assertEquals("Ne fais jamais ça.", y.never.single().text)
        assertEquals("binaire", y.toolbox.tools.single().manager)
        assertEquals(listOf("1. a", "2. b"), y.toolbox.skills.single().steps)
        assertEquals("README.md", y.toolbox.repos.single().readFirst)
        assertEquals("`uvx mcp-server-git`", y.toolbox.mcp.single().install)
    }

    @Test fun theVecuOpensWithTheBest15To20NotAll() {
        for (p in packs) {
            val s = BrainSeed.seedCases(p)
            assertTrue(p.slug + " " + s.size, s.size in 15..20 && s.size < p.cases.size)
            assertTrue(p.slug, s.count { it.type != "reussite" } > s.size / 2)
        }
        val root = File(tmp.root, "outlaw-agents")
        val agents = PersonalAgentStore(root)
        val vecu = VecuStore(root)
        val a = agents.create("Mariner", "Analyste données", AgentGlyph.BOT, AgentHue.INDIGO)
        val data = packs.single { it.slug == "analyste-donnees" }
        BrainSeed.apply(root, agents, vecu, agents.all().single(), packs)
        assertEquals(BrainSeed.seedCases(data).size, vecu.count(a.id))
        // v25 « vrais cerveaux »: the core, « Jamais » and « Habitudes » reach the agent through its brief, not its Mémoire.
        assertEquals("", agents.memory(a.id))
    }

    @Test fun anAgentSeededBy42IsUpgradedWithoutLosingTheOwnersEdits() {
        val root = File(tmp.root, "outlaw-agents")
        val agents = PersonalAgentStore(root)
        val vecu = VecuStore(root)
        val data = packs.single { it.slug == "analyste-donnees" }
        // 4.2's pack: the core and its first cases only.
        val old = listOf(ExpertPack(data.slug, data.role, data.core, data.cases.take(15)))
        val a = agents.create("Mariner", "Analyste données", AgentGlyph.BOT, AgentHue.INDIGO)
        val b = agents.create("Emma", "Analyste données", AgentGlyph.BOT, AgentHue.INDIGO)
        BrainSeed.applyAll(root, agents, vecu, old)
        assertEquals(15, vecu.count(a.id))
        val gone = vecu.list(a.id).first { it.seed == data.slug + "/" + BrainSeed.seedCases(data).first().id }
        vecu.delete(a.id, gone.id)
        // What an older build wrote into their Mémoire; Emma's owner added a note and edited a seeded line.
        LegacyBrainSeed.install(root, agents, a.id, old.single())
        LegacyBrainSeed.install(root, agents, b.id, old.single())
        agents.setMemory(b.id, agents.memory(b.id) + "\n- ma note à moi")
        val firstLine = data.core.lines().first { it.isNotBlank() }.take(20)
        agents.setMemory(b.id, agents.memory(b.id).replace(firstLine, "MODIFIÉ"))
        BrainSeed.applyAll(root, agents, vecu, packs)
        assertEquals(BrainSeed.seedCases(data).size - 1, vecu.count(a.id))
        assertFalse(vecu.list(a.id).any { it.seed == gone.seed })
        assertEquals("left untouched: the old block goes", "", agents.memory(a.id))
        val mb = agents.memory(b.id)
        assertTrue("the owner's own words stay", mb.contains("ma note à moi") && mb.contains("MODIFIÉ"))
        assertFalse(mb.contains("## " + data.role))
    }

    @Test fun theBriefIsBoundedAndCarriesTheMethodJamaisHabitsAndNearestCases() {
        assertTrue(BrainBrief.BUDGET_CHARS <= 7_000)
        val requests = listOf("l’appli plante au démarrage", "la requête SQL double les lignes", "", "relis ce diff")
        for (p in packs) for (r in requests) {
            val b = BrainBrief.compose(p, emptyList(), r)
            assertTrue(p.slug + " " + b.length, b.length <= BrainBrief.BUDGET_CHARS)
            assertTrue(p.slug, b.contains(p.method.lines().first { it.isNotBlank() }.take(40)))
            assertTrue(p.slug, b.contains("Jamais") && p.never.any { b.contains(it.text.take(40)) })
            assertTrue(p.slug, b.contains("Habitudes") && p.habits.any { b.contains(it.habit.take(40)) })
            assertTrue(p.slug, b.lines().count { it.startsWith("- [cas réel emprunté") } <= BrainBrief.MAX_CASES)
        }
        val retro = packs.single { it.slug == "retro-ingenierie-autorisee" }
        assertTrue(BrainBrief.compose(retro, emptyList(), "jadx enum méthodes synthétiques décompilé faux").contains("RYA-01"))
    }

    @Test fun theAssetStaysSmallAndParsesFast() {
        val bytes = asset.length()
        assertTrue("$bytes bytes", bytes < 2_000_000)
        val text = asset.readText()
        repeat(2) { ExpertPacks.parse(text) } // warm-up
        val ms = (1..5).map { val t0 = System.nanoTime(); ExpertPacks.parse(text); (System.nanoTime() - t0) / 1_000_000 }.sorted()
        println("B43 packs.json: $bytes bytes, parse median ${ms[2]} ms (JVM), all $ms")
        assertTrue("median ${ms[2]} ms", ms[2] < 1_500)
    }
}
