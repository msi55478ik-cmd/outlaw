package com.jarves.mh.ui.agents

import com.jarves.mh.outlaw.agents.FaceExpression
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Design critic B1 R2 S1 (brief R4 item 3): the flat avatar's six states are six faces at a glance, whatever face the
 * person chose as the agent's resting one. 0.2.0 (root steer): migrated from the clay-era mouth/brow tables (never drawn
 * since the flat faces) to what is drawn — the eyes and their look ([eyeLookOf]).
 */
class FlatAvatarFacesTest {
    private fun sixFaces(base: FaceExpression): List<FaceExpression> =
        AgentMotion.State.entries.map { AgentMotion.expressionFor(it, base) }

    @Test fun everyRestingFaceGivesSixStatesWithSixDrawnFaces() {
        FaceExpression.entries.forEach { base ->
            val faces = sixFaces(base)
            assertEquals("$base: six different expressions", 6, faces.toSet().size)
            assertEquals("$base: six different drawn eyes ${faces.map { eyeLookOf(it) }}", 6, faces.map { eyeLookOf(it) }.toSet().size)
        }
    }

    @Test fun everyExpressionHasItsOwnDrawnEyes() {
        assertEquals(FaceExpression.entries.size, FaceExpression.entries.map { eyeLookOf(it) }.toSet().size)
    }

    @Test fun theWorkingFaceIsFriendlyNeverAFrown() {
        FaceExpression.entries.forEach { base ->
            val e = AgentMotion.expressionFor(AgentMotion.State.WORKING, base)
            assert(e != FaceExpression.GRUMPY && e != FaceExpression.ANGRY) { "$base working face $e" }
        }
    }
}
