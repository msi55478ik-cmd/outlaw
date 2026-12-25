package com.jarves.mh.ui.f5

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AgentRoutineActions
import com.jarves.mh.ui.myagents.AgentRoutineForm
import com.jarves.mh.ui.myagents.AgentRoutineUi
import com.jarves.mh.ui.myagents.AgentRoutinesSection
import com.jarves.mh.ui.myagents.RoutineChat
import com.jarves.mh.ui.myagents.routineChat
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.assertCountEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * AUDIT A P1 #12, #17, #18: a routine of an agent with no chat attached to whatever chat was open; « Chaque semaine »
 * had no day (it ran on Monday); and the row hid which engine a routine runs on (since F5 R3 it names none: the agent's own engine runs it). Red on beta 3: no day reached
 * the schedule, routineChat did not exist (the open chat was used), and the row had no engine.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F5RoutinesTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun anAgentWithNoChatGetsItsOwnNeverTheOpenOne() {
        val fresh = PersonalAgent(id = "a1", name = "Astra", role = "r")
        assertEquals(RoutineChat.Create("p-open"), routineChat(fresh, "p-open"))
        assertEquals(RoutineChat.Create(null), routineChat(fresh, null))
        val busy = fresh.copy(tasks = listOf(AgentTask("p1", "c-old", "a", 10L), AgentTask("p2", "c-new", "b", 20L)))
        assertEquals(RoutineChat.Existing("p2", "c-new"), routineChat(busy, "p-open"))
    }

    @Test fun weeklyAsksTheDayAndPassesIt() {
        var got: List<Any>? = null
        compose.setContent {
            ScreenshotFrame(true) {
                AgentRoutineForm(onCreate = { n, i, h, m, rep, day -> got = listOf(n, i, h, m, rep, day); null }, onCancel = {})
            }
        }
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Veille")
        fields[1].performTextInput("Résume les nouveautés")
        compose.onNodeWithText(ctx.getString(R.string.ab2_r_rep_weekly)).performClick()
        compose.onNodeWithContentDescription("mercredi").performClick()
        // v23-int: F3 cut the form's footer sentence (« Chaque mercredi à 09:00 »); the day reaches onCreate (below) and
        // the saved row says it (theRowSaysTheDayAndClaimsNoEngine).
        compose.onAllNodes(hasText("Chaque\u00A0mercredi", substring = true)).assertCountEquals(0)
        compose.onNodeWithText(ctx.getString(R.string.ab2_r_create)).performClick()
        assertEquals(listOf("Veille", "Résume les nouveautés", 9, 0, ScheduleRepeat.WEEKLY, 3), got)
    }

    /**
     * F5 R3 N-M2 (CRITIC_F5_R2): since S7 a routine runs on its agent's own engine, so the row names no engine at all —
     * the old « · Outlaw » suffix was false for every agent on another engine. The line is exactly the day and the time.
     */
    @Test fun theRowSaysTheDayAndClaimsNoEngine() {
        val r = AgentRoutineUi("s1", "Veille", ScheduleRepeat.WEEKLY, 9, 0, true, dayOfWeek = 5)
        compose.setContent { ScreenshotFrame(true) { AgentRoutinesSection(listOf(r), AgentRoutineActions(), onNew = {}) } }
        compose.onNode(hasText("Chaque\u00A0vendredi à\u00A009:00")).assertExists()
        compose.onAllNodes(hasText("Outlaw", substring = true)).assertCountEquals(0)
    }
}
