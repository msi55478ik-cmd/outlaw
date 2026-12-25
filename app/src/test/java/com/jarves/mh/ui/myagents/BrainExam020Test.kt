package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.brain.BrainExams
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 audit A5 (Guest, 29 oct. « Il ont quel résultat »): a brain's exam result, one line on the agent's page. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class BrainExam020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun theMeasuredScoresAsTheBenchWroteThem() {
        val d = BrainExams.of("designer-ui")!!
        assertEquals(87, d.score)
        assertEquals(81, d.baseline)
        assertEquals(94, BrainExams.of("relecteur-code")!!.score)
        assertNull("not measured, not invented", BrainExams.of("chercheur"))
    }

    @Test fun oneLineWithTheScore() {
        compose.setContent { ScreenshotFrame(false) { BrainExamLine("designer-ui") } }
        compose.onNodeWithTag(BRAIN_EXAM_TAG).assertExists()
        compose.onNodeWithText("Examen du 31 oct.\u202F: 87/100 avec ce cerveau (81 sans).").assertExists()
    }

    @Test fun anUnmeasuredTradeSaysSo() {
        compose.setContent { ScreenshotFrame(false) { BrainExamLine("chercheur") } }
        compose.onNodeWithText("Pas encore d’examen pour ce métier.").assertExists()
    }
}
