package com.jarves.mh.ui.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.ux.NotifyPolicy
import com.jarves.mh.outlaw.ux.RunAnswers
import com.jarves.mh.outlaw.ux.RunNotifierTexts
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot AB: « a fini » / « t’attend » once, per-agent switch, the answer's start, disk, computer actions. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Notify020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun onlyDoneOrWaitingWithTheAgentsNameAndTheAnswersStart() {
        val t = RunNotifierTexts()
        assertEquals(NotifyPolicy.Kind.DONE, NotifyPolicy.kindOf(RunEnd.VERIFIED))
        assertEquals(NotifyPolicy.Kind.WAITING, NotifyPolicy.kindOf(RunEnd.PARKED))
        assertEquals(NotifyPolicy.Kind.WAITING, NotifyPolicy.kindOf(RunEnd.FAILED))
        assertNull(NotifyPolicy.kindOf(RunEnd.CANCELLED))
        val (title, body) = NotifyPolicy.textFor(RunEnd.DONE, "Jules", "p", "**C’est réservé** pour jeudi.\n```bash\nrm -rf x\n```\nÀ 20 h.", "recap", "", t)!!
        assertEquals("Jules a fini", title)
        assertEquals("C’est réservé pour jeudi. À 20 h.", body)
        assertEquals("Jules t’attend", NotifyPolicy.textFor(RunEnd.PARKED, "Jules", "p", "", "Il faut ton accord", "", t)!!.first)
        assertEquals("Il faut ton accord", NotifyPolicy.textFor(RunEnd.PARKED, "Jules", "p", "", "Il faut ton accord", "", t)!!.second)
    }

    @Test fun oncePerRunAndTheAnswerIsKeptUntilTheNotification() {
        assertTrue(NotifyPolicy.firstTime("run-ab1"))
        assertFalse(NotifyPolicy.firstTime("run-ab1"))
        // The engine's notifier and the app's background notice share one claim per chat turn.
        assertTrue(NotifyPolicy.claimChat("chat-1", now = 1_000))
        assertFalse(NotifyPolicy.claimChat("chat-1", now = 30_000))
        assertTrue(NotifyPolicy.claimChat("chat-1", now = 200_000))
        RunAnswers.put("run-ab3", "Voilà le résumé")
        assertEquals("Voilà le résumé", RunAnswers.take("run-ab3"))
        assertEquals("", RunAnswers.take("run-ab3"))
    }

    @Test fun anAgentWithNotificationsOffPostsNothingAndTheAppOpenPostsNothing() {
        val wiring = File(main, "java/com/jarves/mh/ui/OutlawEngineWiring.kt").readText()
        assertTrue(wiring.contains("muted = agent?.notify == false"))
        val bg = File(main, "java/com/jarves/mh/ui/BackgroundRuns.kt").readText()
        assertTrue(bg.contains("if (agent?.notify == false) return"))
        val src = File(main, "java/com/jarves/mh/outlaw/ux/RunNotifier.kt").readText()
        assertTrue(src.contains("if (inForeground() || muted) return"))
        val store = com.jarves.mh.outlaw.agents.PersonalAgentStore(File.createTempFile("agents", "").apply { delete(); mkdirs() })
        val a = store.create("Jules", "Bras droit", com.jarves.mh.outlaw.agents.AgentGlyph.BOT, com.jarves.mh.outlaw.agents.AgentHue.EMERALD)
        store.update(a.id) { it.copy(notify = false) }
        assertFalse(store.all().first { it.id == a.id }.notify)
    }

    @Test fun diskLowListsTheFiveBiggestAndDeletesOnlyInsideTheProject() {
        assertTrue(DiskWatch.low(500L shl 20, 100L shl 30))
        assertFalse(DiskWatch.low(20L shl 30, 100L shl 30))
        val root = File.createTempFile("proj", "").apply { delete(); mkdirs() }
        (1..7).forEach { i -> File(root, "f$i.bin").writeBytes(ByteArray(i * 100)) }
        val big = DiskWatch.biggest(root)
        assertEquals(listOf("f7.bin", "f6.bin", "f5.bin", "f4.bin", "f3.bin"), big.map { it.name })
        val outside = File.createTempFile("outside", ".bin")
        val removed = DiskWatch.delete(root, big + DiskWatch.BigFile(outside.absolutePath, outside.name, 1))
        assertEquals(5, removed)
        assertTrue(outside.exists())
    }

    @Test fun resetNamesTheAgentsThatStopAndAsksFirst() {
        var resets = 0
        val actions = ComputerActions(agentsThatStop = { listOf("Jules") }, onRepair = { true }, onReset = { resets++ }, reachable = { true })
        compose.setContent { ScreenshotFrame(false) { ComputerActionsSection(actions, canUpdate = false, onUpdate = {}) } }
        compose.onNodeWithText("Réinitialiser").performClick()
        compose.onNodeWithText("Ces agents s’arrêteront\u202f: Jules").assertExists()
        assertEquals(0, resets)
        compose.onAllNodes(androidx.compose.ui.test.hasText("Réinitialiser"))[1].performClick()
        assertEquals(1, resets)
    }

    @Test fun anUnreachableComputerOffersRetry() {
        var retried = 0
        compose.setContent { ScreenshotFrame(false) { ComputerUnreachableCard(onRetry = { retried++ }) } }
        compose.onNodeWithText("L’ordinateur ne répond pas").assertExists()
        compose.onNodeWithTag(COMPUTER_RETRY_TAG).performClick()
        assertEquals(1, retried)
    }
}
