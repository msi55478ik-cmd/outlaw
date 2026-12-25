package com.jarves.mh.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.ux.BudgetCapStore
import com.jarves.mh.outlaw.ux.BudgetCaps
import com.jarves.mh.outlaw.ux.BudgetGuard
import com.jarves.mh.outlaw.ux.SpecWorkflow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** H8c — RV-H8 MUST 1 (a cap the person sets parks the run; « Continuer » resumes it) and MUST 4 (a Cahier's ready task is one tap). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class H8cBudgetSpecTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    @After fun clear() { UxLive.caps.value = null; UxLive.budget.value = null; UxLive.projectRoot = { null } }

    private fun provider(input: Long, output: Long) = object : ModelProvider {
        override val config: ProviderConfig get() = error("unused")
        override fun stream(request: ModelRequest) = flowOf<ModelEvent>(ModelEvent.Usage(input, output))
    }

    private val req = ModelRequest("gpt-4o-mini", "s", emptyList(), emptyList())

    @Test fun capsParseAndPersistPerProject() {
        val f = File(tmp.root, "caps.tsv")
        val a = BudgetCapStore(f)
        assertTrue(a.get("p1").none)
        a.set("p1", BudgetCaps.parse("50", "0,25", ""))
        a.flush() // PB1-10: the file is written off the caller's thread
        val b = BudgetCapStore(f)
        assertEquals(BudgetCaps(maxTokens = 50_000, maxCostMicros = 250_000, maxMegabytes = null), b.get("p1"))
        assertTrue(b.get("p2").none)
        b.set("p1", BudgetCaps.parse("", "", ""))
        b.flush()
        assertTrue(BudgetCapStore(f).get("p1").none)
        assertNull(BudgetCaps.parse("-3", "abc", "0").maxTokens)
    }

    @Test fun capSetInTheMeterRowParksTheRunAndContinueResumesIt() {
        val store = BudgetCapStore(File(tmp.root, "caps.tsv"))
        val guard = BudgetGuard(caps = { store.get(it) })
        UxLive.caps.value = store
        UxLive.budget.value = guard
        store.set("p1", BudgetCaps(maxTokens = 1_000)) // any cap shows the meter row, so the person can change it
        val sent = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) { OutlawUxSection("p1", emptyList(), emptyList(), null, false, onSuggestion = { sent += it }) }
        }
        compose.onNodeWithTag("outlaw_ux_cap").performClick()
        val field = androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("outlaw_ux_cap_tokens"))
        compose.onNode(field, useUnmergedTree = true).performTextClearance()
        compose.onNode(field, useUnmergedTree = true).performTextInput("50")
        compose.onNodeWithTag("outlaw_ux_cap_save").performClick()
        compose.waitForIdle()
        assertEquals(50_000L, store.get("p1").maxTokens)

        val p = guard.wrap(provider(40_000, 20_000), "p1")
        runBlocking {
            assertTrue(p.stream(req).toList().none { it is ModelEvent.Failed })
            val parked = p.stream(req).toList().single() as ModelEvent.Failed
            assertEquals(ProviderErrorKind.BUDGET, parked.error.kind) // RV-H8b MUST 2: never the provider's QUOTA
            assertTrue(BudgetGuard.PARK_TEXT in parked.error.message)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("outlaw_ux_continue").performClick()
        compose.waitForIdle()
        assertEquals(2, guard.meter("p1").allowance)
        assertEquals(1, sent.size) // the parked run is resumed with its history: one resume turn, sent for the person
        runBlocking { assertTrue(p.stream(req).toList().none { it is ModelEvent.Failed }) }
    }

    @Test fun aCahiersReadyTaskIsSentFromProjectTools() {
        val root = tmp.newFolder("proj")
        val dir = File(root, ".outlaw/specs/login").apply { mkdirs() }
        File(dir, "requirements.md").writeText("QUAND x ALORS y")
        File(dir, "tasks.md").writeText("- [x] 1. modèle\n- [ ] 2. écran (après 1)\n- [ ] 3. tests (après 2)\n")
        UxLive.projectRoot = { root }
        val sent = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) { OutlawProjectToolsDialog("p1", emptyList(), onClose = {}, onSend = { sent += it }) }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("outlaw_ux_spec_task_login_2")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(androidx.compose.ui.test.hasTestTag("outlaw_ux_spec_task_login_3")).assertCountEquals(0) // not ready yet
        compose.onNodeWithTag("outlaw_ux_spec_task_login_2").performScrollTo().performClick()
        compose.waitForIdle()
        val spec = SpecWorkflow.load(dir)
        assertEquals(listOf(SpecWorkflow.taskPrompt(spec, spec.ready.single())), sent)
        // `/spec login` on an existing Cahier runs its next ready task too.
        assertEquals(SpecWorkflow.taskPrompt(spec, spec.ready.single()), SpecWorkflow.commandPrompt("login", root))
    }
}
