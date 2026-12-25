package com.jarves.mh.outlaw.agents

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 2.2 (Guest 09:47Z): the model each agent runs on, and what its mascot wears. */
class AgentModelOutfitTest {
    @get:Rule val tmp = TemporaryFolder()

    private val agy = EngineFacts("antigravity", "Antigravity", installed = true, ready = true, models = listOf("gemini-3-pro", "gemini-3-flash"), currentModel = "gemini-3-flash")
    private val claude = EngineFacts("claude-code", "Claude Code", installed = true, ready = true, models = listOf("claude-sonnet-4-6"), currentModel = "claude-sonnet-4-6")
    private val dsh = EngineFacts("deepseek-harness", "DeepSeek Harness", installed = false, ready = false)
    private val cursor = EngineFacts("cursor", "Cursor", installed = true, ready = false)
    private val engines = listOf(agy, claude, dsh, cursor)

    @Test fun defaultChoiceChangesNothing() {
        assertEquals(EngineResolution.Default, AgentEngineResolver.resolve(AgentEngineChoice(), "antigravity", engines, busy = true))
        assertNull(AgentEngineResolver.label(AgentEngineChoice(), engines))
    }

    @Test fun usesTheAgentsEngineAndModel() {
        val r = AgentEngineResolver.resolve(AgentEngineChoice("antigravity", "gemini-3-pro"), "claude-code", engines, busy = false)
        assertEquals(EngineResolution.Use("antigravity", "gemini-3-pro", switches = true), r)
        // Same engine, same model as now: nothing to switch, no model to set.
        assertEquals(EngineResolution.Use("antigravity", null, switches = false), AgentEngineResolver.resolve(AgentEngineChoice("antigravity", "gemini-3-flash"), "antigravity", engines, busy = true))
        assertEquals("Antigravity · gemini-3-pro", AgentEngineResolver.label(AgentEngineChoice("antigravity", "gemini-3-pro"), engines))
        assertEquals("Claude Code", AgentEngineResolver.label(AgentEngineChoice("claude-code"), engines))
    }

    @Test fun fallsBackWithTheReason() {
        fun reason(c: AgentEngineChoice, busy: Boolean = false) = (AgentEngineResolver.resolve(c, "antigravity", engines, busy) as EngineResolution.Fallback)
        assertEquals(Reason.NOT_INSTALLED, reason(AgentEngineChoice("deepseek-harness")).reason)
        assertEquals("antigravity", reason(AgentEngineChoice("deepseek-harness")).engine)
        assertEquals(Reason.NOT_READY, reason(AgentEngineChoice("cursor")).reason)
        assertEquals(Reason.UNKNOWN_ENGINE, reason(AgentEngineChoice("gone-engine")).reason)
        // A run is going: the engine cannot be switched now (same rule as the engine picker).
        assertEquals(Reason.BUSY, reason(AgentEngineChoice("claude-code"), busy = true).reason)
        // The model is no longer offered: the agent's engine with its current model, and the message names what was asked.
        val gone = reason(AgentEngineChoice("antigravity", "gemini-2-old"))
        assertEquals(Reason.MODEL_GONE, gone.reason)
        assertEquals("antigravity", gone.engine)
        assertEquals("Antigravity · gemini-2-old", gone.wantedLabel)
    }

    @Test fun engineWithoutAModelListKeepsItsOwnModel() {
        val outlaw = EngineFacts("outlaw", "Outlaw", installed = true, ready = true)
        val r = AgentEngineResolver.resolve(AgentEngineChoice("outlaw", "whatever"), "antigravity", engines + outlaw, busy = false)
        assertEquals(EngineResolution.Use("outlaw", null, switches = true), r)
    }

    @Test fun storeKeepsModelAndOutfitAndReadsOldFiles() {
        val store = PersonalAgentStore(tmp.newFolder("a"))
        val outfit = AgentOutfit(OutfitHat.CROWN, OutfitGlasses.ROUND, OutfitAccessory.SCARF)
        val a = store.create("Nova", "Relis mes PR", AgentGlyph.BOT, AgentHue.INDIGO, mascot = AgentMascot.ASTRA, outfit = outfit, tint = AgentHue.CORAL,
            engine = AgentEngineChoice("antigravity", " gemini-3-pro "), title = "Relecteur")
        val back = store.all().single { it.id == a.id }
        assertEquals("antigravity", back.engine)
        assertEquals("gemini-3-pro", back.model)
        assertEquals(outfit, back.outfitLook)
        assertEquals("CORAL", back.tint)
        assertEquals("ASTRA", back.mascot)
        assertEquals("Relecteur", back.title)
        // A model without an engine is never stored (« Par défaut » has no model); an empty outfit is stored as nothing.
        val d = store.create("Def", "x", AgentGlyph.BOT, AgentHue.INDIGO, engine = AgentEngineChoice(null, "m"))
        val dd = store.all().single { it.id == d.id }
        assertNull(dd.model); assertNull(dd.outfit)
        assertTrue(dd.engineChoice.isDefault)
        // A 2.1 file (no engine / model / outfit keys) still reads.
        val old = tmp.newFolder("old")
        java.io.File(old, "agents.json").writeText("[{\"id\":\"x1\",\"name\":\"Jules\",\"role\":\"r\"}]")
        val o = PersonalAgentStore(old).all().single()
        assertNull(o.engine); assertTrue(o.outfitLook.isEmpty)
    }

    @Test fun outfitRoundTripsAndToleratesGarbage() {
        for (h in OutfitHat.entries) for (g in OutfitGlasses.entries) for (x in OutfitAccessory.entries) {
            val o = AgentOutfit(h, g, x)
            assertEquals(o, AgentOutfit.decode(o.encode()))
        }
        assertNull(AgentOutfit().encode())
        assertTrue(AgentOutfit.decode(null).isEmpty); assertTrue(AgentOutfit.decode("").isEmpty); assertTrue(AgentOutfit.decode("CAP|NONE").isEmpty)
        // A part from a later version is « Aucun »; the others still read.
        assertEquals(AgentOutfit(OutfitHat.CAP, OutfitGlasses.NONE, OutfitAccessory.SCARF), AgentOutfit.decode("CAP|LASER|SCARF"))
    }

    @Test fun surpriseAlwaysChangesTheOutfit() {
        val r = Random(7)
        var prev = AgentOutfit()
        repeat(300) { val n = AgentOutfit.random(r, avoid = prev); assertNotEquals(prev, n); prev = n }
        // Over many draws every part shows up at least once.
        val seen = (0 until 400).map { AgentOutfit.random(Random(it)) }
        assertEquals(OutfitHat.entries.toSet(), seen.map { it.hat }.toSet())
        assertEquals(OutfitGlasses.entries.toSet(), seen.map { it.glasses }.toSet())
        assertEquals(OutfitAccessory.entries.toSet(), seen.map { it.accessory }.toSet())
        assertFalse(seen.all { it.isEmpty })
    }
}
