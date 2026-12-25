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
 * B4H2 (Guest 2026-10-29, « Mariner »: Cerveau « Analyste données », Vécu 0, Mémoire « Rien pour l’instant » — « tu l'as
 * pas pré-rempli »): an agent with a Cerveau opens experienced. Its pack's cases are in its Vécu (15 for Analyste
 * données); never twice, never back after a delete, swapped on a Cerveau change (its own cases and words untouched),
 * and done once for an agent that had its Cerveau before this build. v25: the pack's rules no longer go into its Mémoire.
 */
class B4H2BrainSeedTest {
    @get:Rule val tmp = TemporaryFolder()
    private val packs: List<ExpertPack> by lazy { ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText()) }
    private val data get() = packs.single { it.slug == "analyste-donnees" }
    private val debug get() = packs.single { it.slug == "debogueur" }

    private lateinit var root: File
    private lateinit var agents: PersonalAgentStore
    private lateinit var vecu: VecuStore

    private fun setUp() {
        root = File(tmp.root, "outlaw-agents")
        agents = PersonalAgentStore(root)
        vecu = VecuStore(root)
    }

    private fun mariner(brain: String?): String {
        val a = agents.create("Mariner", "rôle", AgentGlyph.BOT, AgentHue.INDIGO)
        agents.update(a.id) { it.copy(brain = brain) }
        return a.id
    }

    private fun agent(id: String) = agents.all().single { it.id == id }
    private fun seed(id: String) = BrainSeed.apply(root, agents, vecu, agent(id), packs)

    @Test fun anExistingAgentWithACerveauIsSeededOnceOnUpgrade() {
        setUp()
        val id = mariner("analyste-donnees")
        assertEquals("before: Vécu 0, as on Guest's phone", 0, vecu.count(id))
        assertEquals(1, BrainSeed.applyAll(root, agents, vecu, packs))
        // B4.3: the pack's best cases (18 of its 69 in v2), not all of them.
        val n = BrainSeed.seedCases(data).size
        assertEquals(18, n)
        assertEquals("Vécu shows the pack's seed cases", n, vecu.count(id))
        val cases = vecu.list(id)
        val seeds = BrainSeed.seedCases(data)
        assertEquals(seeds.map { "analyste-donnees/" + it.id }.toSet(), cases.mapNotNull { it.seed }.toSet())
        val first = cases.single { it.seed == "analyste-donnees/" + seeds[0].id }
        assertEquals(VecuStore.clean(seeds[0].title), first.title)
        assertEquals(VecuStore.clean(seeds[0].symptom), first.problem)
        assertEquals(VecuStore.clean(seeds[0].cause), first.cause)
        assertEquals(VecuStore.clean(seeds[0].fix), first.fix)
        // v25 « vrais cerveaux »: the pack's rules are no longer written into the Mémoire (they reach the turn's brief).
        assertEquals("", agents.memory(id))
        // Again: nothing more.
        assertEquals(0, BrainSeed.applyAll(root, agents, vecu, packs))
        assertEquals(n, vecu.count(id))
        assertEquals("", agents.memory(id))
    }

    @Test fun aDeletedSeededCaseNeverComesBack() {
        setUp()
        val id = mariner("analyste-donnees")
        seed(id)
        val gone = vecu.list(id).first()
        assertTrue(vecu.delete(id, gone.id))
        seed(id); BrainSeed.applyAll(root, agents, vecu, packs)
        assertEquals(BrainSeed.seedCases(data).size - 1, vecu.count(id))
        assertFalse(vecu.list(id).any { it.seed == gone.seed })
        // The brief no longer borrows it either.
        val block = AgentBrain.block(packs, vecu, agent(id), gone.title + " " + gone.problem)
        assertFalse(block.contains(gone.seed!!.substringAfter('/')))
    }

    @Test fun aCerveauChangeSwapsTheSeedsAndKeepsTheAgentsOwn() {
        setUp()
        val id = mariner("analyste-donnees")
        seed(id)
        assertTrue(vecu.add(id, VecuDraft("Le build Gradle casse sur le cache", "cache corrompu", "vider le cache puis relancer", VecuCase.VERIFY_TESTS, "msg-1")))
        val mine = "Mes notes : Guest préfère les CSV."
        agents.setMemory(id, agents.memory(id) + "\n\n" + mine)
        agents.update(id) { it.copy(brain = "debogueur") }
        seed(id)
        val cases = vecu.list(id)
        assertEquals(BrainSeed.seedCases(debug).size + 1, cases.size)
        assertTrue(cases.none { it.seed?.startsWith("analyste-donnees/") == true })
        assertEquals(BrainSeed.seedCases(debug).size, cases.count { it.seed?.startsWith("debogueur/") == true })
        assertTrue("the agent's own case stays", cases.any { it.seed == null && it.sourceId == "msg-1" })
        val memory = agents.memory(id)
        assertFalse(memory.contains("## " + data.role))
        assertFalse("v25: nothing seeded", memory.contains("## " + debug.role))
        assertTrue("the person's words stay", memory.contains(mine))
        // No Cerveau: the seeds go, the agent's own case stays.
        agents.update(id) { it.copy(brain = null) }
        seed(id)
        assertEquals(1, vecu.count(id))
        assertFalse(agents.memory(id).contains("## " + debug.role))
        assertTrue(agents.memory(id).contains(mine))
    }

    @Test fun anEditedOrDeletedMemoryBlockIsTheirs() {
        setUp()
        val id = mariner("analyste-donnees")
        seed(id)
        agents.setMemory(id, "") // the person cleared it
        seed(id)
        assertEquals("never seeded on top of a delete", "", agents.memory(id))
        agents.update(id) { it.copy(brain = "debogueur") }; seed(id)
        agents.update(id) { it.copy(brain = "analyste-donnees") }; seed(id)
        assertFalse("a pack whose block they deleted is not re-seeded", agents.memory(id).contains("## " + data.role))
    }

    @Test fun anOldBuildsMemoryBlockGoesAndThePersonsOwnLinesStay() {
        setUp()
        val id = mariner("analyste-donnees")
        val other = mariner("analyste-donnees")
        LegacyBrainSeed.install(root, agents, id, data)
        val mine = "Mes notes : Guest préfère les CSV."
        LegacyBrainSeed.install(root, agents, other, data, before = mine)
        // The person edited around the block: a line of theirs in the middle, one seeded line changed.
        val edited = agents.memory(other).replaceFirst("### Jamais", "### Jamais\n- ma règle à moi")
        agents.setMemory(other, edited)
        assertTrue(BrainSeed.apply(root, agents, vecu, agent(id), packs).memoryChanged)
        assertEquals("left as it was: the whole block goes", "", agents.memory(id))
        assertTrue(BrainSeed.apply(root, agents, vecu, agent(other), packs).memoryChanged)
        val m = agents.memory(other)
        assertTrue(m, m.contains(mine) && m.contains("- ma règle à moi"))
        assertFalse(m, m.contains("## " + data.role) || m.contains("### Jamais") || m.contains(data.never.first().text))
        // Idempotent.
        assertFalse(BrainSeed.apply(root, agents, vecu, agent(other), packs).memoryChanged)
        assertEquals(m, agents.memory(other))
    }

    // Code review MUST 2: the migration never takes a line of theirs that only reads like a seeded one.
    @Test fun theMigrationKeepsTheirLinesThatReadLikeSeededOnes() {
        setUp()
        val id = mariner("analyste-donnees")
        val block = LegacyBrainSeed.block(data)
        val bullet = block.lines().first { it.startsWith("- ") }
        // A copy of a seeded bullet above the block (theirs) and an edit inside the block: only the block's copy goes.
        LegacyBrainSeed.install(root, agents, id, data, before = "Mes règles\n$bullet\n### Jamais")
        agents.setMemory(id, agents.memory(id).replaceFirst("## " + data.role.trim(), "## " + data.role.trim() + "\n- ma ligne"))
        assertTrue(BrainSeed.apply(root, agents, vecu, agent(id), packs).memoryChanged)
        assertEquals("Mes règles\n$bullet\n### Jamais\n\n- ma ligne", agents.memory(id))
        // A Mémoire that kept only a few of the block's lines (they rewrote it) is left byte for byte.
        val few = mariner("analyste-donnees")
        LegacyBrainSeed.install(root, agents, few, data)
        val rewritten = "## " + data.role.trim() + "\n  ma version, pas la leur  \n\n\n" + bullet + "\n"
        agents.setMemory(few, rewritten)
        assertFalse(BrainSeed.apply(root, agents, vecu, agent(few), packs).memoryChanged)
        assertEquals(rewritten, agents.memory(few))
        // No block at all: untouched.
        assertEquals(null, BrainSeed.withoutSeed("a\n\n\nb ", block))
    }

    @Test fun ownCasesStillCapAtMaxWithoutPushingSeedsOut() {
        setUp()
        val id = mariner("analyste-donnees")
        seed(id)
        (1..VecuStore.MAX + 3).forEach { n -> vecu.add(id, VecuDraft("échec numéro $n unique alpha$n", "cause $n", "correction $n beta$n", VecuCase.VERIFY_TESTS, "m$n")) }
        val cases = vecu.list(id)
        assertEquals(BrainSeed.seedCases(data).size, cases.count { it.seed != null })
        assertEquals(VecuStore.MAX, cases.count { it.seed == null })
    }
}
