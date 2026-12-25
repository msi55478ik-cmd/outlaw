package com.jarves.mh.ui.f5

import android.content.Context
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AGENT_TASK_ERROR_TAG
import com.jarves.mh.ui.myagents.AGENT_TASK_FIELD_TAG
import com.jarves.mh.ui.myagents.AgentDetailActions
import com.jarves.mh.ui.myagents.AgentDetailScreen
import com.jarves.mh.ui.myagents.AgentDetailUi
import com.jarves.mh.ui.myagents.AgentEngineBridge
import com.jarves.mh.ui.myagents.AgentTaskLaunch
import com.jarves.mh.ui.myagents.launchAgentTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * AUDIT A P1 #10: « Donne une tâche à … » cleared the field and said nothing when the task did not start, and the
 * agent's engine had already been switched for all of Outlaw. Red on beta 3: onRun returned nothing, the field was
 * emptied unconditionally, and the switch happened before the start with no way back.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F5AgentTaskTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private class Engine(var kind: AgentKind, var model: String) {
        val switches = mutableListOf<Pair<AgentKind?, String?>>()
        fun launch(started: Boolean, refusal: String?) = AgentTaskLaunch(
            currentEngine = { kind to model },
            switchEngine = { k, m -> switches += k to m; k?.let { kind = it }; m?.let { model = it } },
            start = { started },
            refusal = { refusal },
        )
    }

    private val toAgy = AgentEngineBridge.Plan(AgentKind.ANTIGRAVITY, "gemini-3-pro", null)

    @Test fun aRefusedStartLeavesThePersonsEngineAsItWas() {
        val e = Engine(AgentKind.CLAUDE_CODE, "flash")
        val why = launchAgentTask(toAgy, e.launch(started = false, refusal = "Connecte Antigravity d’abord"), "pas démarré")
        assertEquals("Connecte Antigravity d’abord", why)
        assertEquals(AgentKind.CLAUDE_CODE, e.kind)
        assertEquals("flash", e.model)
    }

    @Test fun aRefusalWithNoReasonStillSaysSomething() {
        val e = Engine(AgentKind.CLAUDE_CODE, "")
        assertEquals("pas démarré", launchAgentTask(AgentEngineBridge.Plan(null, null, null), e.launch(false, null), "pas démarré"))
        assertEquals(emptyList<Pair<AgentKind?, String?>>(), e.switches)
    }

    @Test fun anAcceptedStartRunsOnTheAgentsEngine() {
        val e = Engine(AgentKind.CLAUDE_CODE, "flash")
        assertNull(launchAgentTask(toAgy, e.launch(true, null), "x"))
        assertEquals(AgentKind.ANTIGRAVITY, e.kind)
        assertEquals(1, e.switches.size)
    }

    @Test fun thePageKeepsTheTextAndShowsWhy() {
        val agent = PersonalAgent(id = "a1", name = "Astra", role = "Designer")
        var calls = 0
        compose.setContent {
            ScreenshotFrame(true) {
                AgentDetailScreen(AgentDetailUi(agent, "", emptyList(), false), AgentDetailActions(onRun = { calls++; "Une tâche tourne déjà" }))
            }
        }
        compose.onNodeWithTag(AGENT_TASK_FIELD_TAG).performTextInput("Refais le logo")
        compose.onNodeWithContentDescription(ctx.getString(R.string.v2_agent_send)).performClick()
        compose.waitForIdle()
        assertEquals(1, calls)
        compose.onNodeWithTag(AGENT_TASK_ERROR_TAG).assertTextEquals("Une tâche tourne déjà")
        compose.onNodeWithTag(AGENT_TASK_FIELD_TAG).assertTextEquals("Refais le logo")
    }
}
