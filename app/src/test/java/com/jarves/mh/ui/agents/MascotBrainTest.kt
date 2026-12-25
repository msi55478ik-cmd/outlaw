package com.jarves.mh.ui.agents

import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.DefaultAgent
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 2.0.0-beta2 mascots: the brain's motion stays in bounds and alive; the six defaults never wipe the person's agents. */
class MascotBrainTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun run(kind: AgentMascot, seed: Int, mood: MascotMood = MascotMood.IDLE, ms: Long = 30_000L, reduced: Boolean = false): List<MascotPose> {
        val b = MascotBrain(kind, seed)
        return (0..ms step 16L).map { b.tick(1_000L + it, mood, reduced) }
    }

    /** Design critic B1 R1 S4: six states, six different flat faces for every chosen face, and a friendly working face. */
    @Test fun sixStatesSixFlatFaces() {
        com.jarves.mh.outlaw.agents.FaceExpression.entries.forEach { base ->
            val faces = AgentMotion.State.entries.map { AgentMotion.expressionFor(it, base) }
            assertEquals("$base: $faces", AgentMotion.State.entries.size, faces.toSet().size)
            assertEquals("at rest the chosen face", base, AgentMotion.expressionFor(AgentMotion.State.IDLE, base))
            val working = AgentMotion.expressionFor(AgentMotion.State.WORKING, base)
            assertTrue("$base: working never frowns ($working)", working !in setOf(
                com.jarves.mh.outlaw.agents.FaceExpression.DETERMINED, com.jarves.mh.outlaw.agents.FaceExpression.ANGRY, com.jarves.mh.outlaw.agents.FaceExpression.GRUMPY,
            ))
        }
    }

    /** Design critic B1 R1 S4: six states, six moods on the clay mascots, each its own still face under reduced motion. */
    @Test fun sixStatesSixMascotFaces() {
        val moods = AgentMotion.State.entries.map { AgentMotion.moodFor(it) }
        assertEquals("one mood per state: $moods", AgentMotion.State.entries.size, moods.toSet().size)
        val still = moods.map { m -> run(AgentMascot.WHISK, 5, m, ms = 1_000L, reduced = true).last().let { listOf(it.eyeX, it.eyeY, it.eyeScale, it.squint, it.sad) } }
        assertEquals("a still face per mood: $still", moods.size, still.toSet().size)
        // Working keeps the eyes open (narrowed eyes read as anger).
        val working = run(AgentMascot.WHISK, 5, MascotMood.WORKING, ms = 3_000L).filter { it.eyeOpen > 0.5f }
        assertTrue(working.all { it.eyeOpen > 0.9f })
    }

    @Test fun eyesStayInsideAndMove() {
        AgentMascot.entries.forEach { k ->
            val poses = run(k, 42)
            assertTrue(k.name, poses.all { it.eyeX in -1f..1f && it.eyeY in -1f..1f })
            val spots = poses.map { (it.eyeX * 4).toInt() to (it.eyeY * 4).toInt() }.toSet()
            assertTrue("$k looks around: $spots", spots.size >= 4)
        }
    }

    @Test fun blinksEveryFourToSevenSeconds() {
        val poses = run(AgentMascot.JULES, 7, ms = 60_000L)
        // Count blink starts (open -> closing).
        var starts = 0
        for (i in 1 until poses.size) if (poses[i - 1].eyeOpen >= 0.99f && poses[i].eyeOpen < 0.99f) starts++
        // 60 s at one blink every 4-7 s (+ some doubles, which add a second start): between 8 and 30.
        assertTrue("blinks: $starts", starts in 8..30)
    }

    @Test fun breathingIsAboutTwoToThreePercent() {
        val poses = run(AgentMascot.OPAL, 3)
        val sy = poses.map { it.sy }
        assertTrue("min ${sy.min()}", sy.min() in 0.96f..0.985f)
        assertTrue("max ${sy.max()}", sy.max() in 1.015f..1.04f)
    }

    @Test fun twoSeedsNeverMoveInSync() {
        val a = run(AgentMascot.STITCH, 1)
        val b = run(AgentMascot.STITCH, 2)
        val same = a.indices.count { kotlin.math.abs(a[it].sy - b[it].sy) < 0.001f && kotlin.math.abs(a[it].eyeX - b[it].eyeX) < 0.01f }
        assertTrue("in sync on $same of ${a.size} frames", same < a.size / 10)
    }

    @Test fun reducedMotionOnlyBlinks() {
        val poses = run(AgentMascot.ASTRA, 9, reduced = true, ms = 20_000L)
        assertTrue(poses.all { it.sx == 1f && it.sy == 1f && it.rot == 0f && it.lift == 0f && it.eyeX == 0f && it.eyeY == 0f })
        assertTrue("still blinks", poses.any { it.eyeOpen < 0.5f })
    }

    /** An agent's avatar under reduced motion (the chat header): no blink at all, whatever the seed. */
    @Test fun reducedMotionAvatarNeverBlinks() {
        for (seed in 0 until 20) {
            val b = MascotBrain(AgentMascot.JULES, seed)
            val poses = (0..20_000L step 16L).map { b.tick(1_000L + it, MascotMood.WORKING, reduced = true, blinkWhenReduced = false) }
            assertTrue("seed $seed: eyes stay open", poses.all { it.eyeOpen == 1f })
        }
    }

    @Test fun moodsChangeTheFace() {
        assertTrue(run(AgentMascot.WHISK, 5, MascotMood.DONE, ms = 2_000L).last().squint == 1f)
        assertTrue(run(AgentMascot.WHISK, 5, MascotMood.ERROR, ms = 2_000L).last().sad == 1f)
        val working = run(AgentMascot.WHISK, 5, MascotMood.WORKING, ms = 3_000L)
        assertTrue("working looks down", working.last().eyeY > 0.3f)
        assertTrue("working bobs faster", working.maxOf { it.lift } > 0.04f)
    }

    @Test fun tapSquishesThenSettles() {
        val b = MascotBrain(AgentMascot.MARINER, 11)
        b.tick(1_000L, MascotMood.IDLE, false)
        b.tap(1_016L)
        val hit = b.tick(1_032L, MascotMood.IDLE, false)
        assertTrue("squish ${hit.sx}/${hit.sy}", hit.sx > 1.05f && hit.sy < 0.95f && hit.squint == 1f)
        var p = hit
        for (t in 1_048L..3_000L step 16L) p = b.tick(t, MascotMood.IDLE, false)
        assertEquals(0f, p.squint, 0f)
    }

    @Test fun defaultsAreSeededOnceAndNeverWipe() {
        val store = PersonalAgentStore(tmp.newFolder("agents"))
        val mine = store.create("Relecteur", "Mon relecteur", AgentGlyph.EYE, AgentHue.BLUE)
        store.setMemory(mine.id, "ma mémoire")
        val defaults = AgentMascot.entries.map { DefaultAgent(it, it.displayName, "rôle de " + it.displayName, AgentGlyph.BOT, AgentHue.INDIGO) }
        val added = store.seedDefaults(defaults)
        assertEquals(6, added.size)
        assertEquals(7, store.all().size)
        assertEquals("ma mémoire", store.memory(mine.id))
        assertEquals(AgentMascot.entries.map { it.name }.toSet(), added.map { it.mascot }.toSet())
        // Each default has its own memory folder.
        store.setMemory(added[0].id, "a"); store.setMemory(added[1].id, "b")
        assertNotEquals(store.memory(added[0].id), store.memory(added[1].id))
        // Once seeded, a deleted (archived) default stays deleted.
        store.archive(added[0].id)
        assertEquals(0, store.seedDefaults(defaults).size)
        assertEquals(6, store.all().size)
    }

    @Test fun aTakenNameIsSkipped() {
        val store = PersonalAgentStore(tmp.newFolder("agents2"))
        store.create("Jules", "le mien", AgentGlyph.BOT, AgentHue.INDIGO)
        val added = store.seedDefaults(AgentMascot.entries.map { DefaultAgent(it, it.displayName, "r", AgentGlyph.BOT, AgentHue.INDIGO) })
        assertEquals(5, added.size)
        assertEquals("le mien", store.all().first { it.name == "Jules" }.role)
        assertEquals(null, store.all().first { it.name == "Jules" }.mascot)
    }

    @Test fun mascotSurvivesTheJsonRoundTrip() {
        val dir = tmp.newFolder("agents3")
        val a = PersonalAgentStore(dir).create("Astra", "r", AgentGlyph.BOT, AgentHue.EMERALD, AgentMascot.ASTRA)
        assertEquals("ASTRA", PersonalAgentStore(dir).all().single { it.id == a.id }.mascot)
        val b = PersonalAgentStore(dir).create("Sans", "r", AgentGlyph.BOT, AgentHue.EMERALD)
        assertEquals(null, PersonalAgentStore(dir).all().single { it.id == b.id }.mascot)
    }
}
