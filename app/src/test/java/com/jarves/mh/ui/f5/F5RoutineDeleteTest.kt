package com.jarves.mh.ui.f5

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AgentRoutineActions
import com.jarves.mh.ui.myagents.AgentRoutineUi
import com.jarves.mh.ui.myagents.AgentRoutinesSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** AUDIT A P2 #46: a routine's « Supprimer » removed its schedule at once. Red on beta 3: no confirmation. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5RoutineDeleteTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun deletingARoutineAsksFirst() {
        val deleted = mutableListOf<String>()
        val r = AgentRoutineUi("s1", "Veille", com.jarves.mh.outlaw.run.ScheduleRepeat.DAILY, 9, 0, true)
        compose.setContent { ScreenshotFrame(false) { AgentRoutinesSection(listOf(r), AgentRoutineActions(onDelete = { deleted += it }), onNew = {}) } }
        compose.onNodeWithText("Supprimer").performClick()
        assertEquals(emptyList<String>(), deleted)
        compose.onNodeWithText("Supprimer la routine\u00A0Veille\u00A0?").assertExists()
        compose.onNode(hasText("Supprimer") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("s1"), deleted)
    }
}
