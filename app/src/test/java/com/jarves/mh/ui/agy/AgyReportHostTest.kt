package com.jarves.mh.ui.agy

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.jarves.mh.runtime.AgySlash
import com.jarves.mh.ui.ScreenshotFrame
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Critic R3 S2: the real [AgyReportHost] (the /usage tap's dialog), driven with a counting fake [AgyCommandSource]: a tap
 * during a running agy turn starts no agy, it shows « Waiting » (or the last rows), and agy runs once the turn has ended.
 * The state on screen is the host's own choice; nothing here draws a state directly.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AgyReportHostTest {
    @Suppress("DEPRECATION") // same rule as the other Robolectric Compose tests (EnginesScreenTest)
    @get:Rule val compose = createComposeRule()

    private val calls = AtomicInteger()
    private val running = AtomicBoolean(true)
    private val source = object : AgyCommandSource {
        override suspend fun skills(): List<AgySlash.Skill> = emptyList()
        override suspend fun report(command: String): String {
            calls.incrementAndGet()
            return "gemini-3-pro\t42 %"
        }
        override fun account(): String = "a@x"
        override fun turnRunning(): Boolean = running.get()
    }

    @Volatile private var now = 9_000_000L

    @Before fun setUp() {
        AgyReportCache.shared.clear()
        AgyReportCache.sharedClock = { now }
    }

    @After fun tearDown() {
        AgyReportCache.shared.clear()
        AgyReportCache.sharedClock = System::currentTimeMillis
    }

    private fun saveRows(percent: String, minutesAgo: Long) {
        runBlocking { AgyReportCache.shared.refresh("usage", "a@x", run = { listOf(listOf("gemini-3-pro", percent)) }) }
        now += minutesAgo * 60_000L
    }

    /**
     * Not a golden: the screen with the dialog as drawn, kept under build/ so a person can look at the label (fr and ar).
     * Roborazzi's capture (captureToImage hangs under Robolectric), always recorded, compared with nothing.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun keepForTheEye(name: String) =
        captureScreenRoboImage("build/agy-age-look/$name.png", RoborazziOptions(taskType = RoborazziTaskType.Record))

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Lets the host's polling run for a while (virtual and real time both move). */
    private fun letTimePass() = repeat(20) {
        compose.mainClock.advanceTimeBy(100)
        Thread.sleep(10)
    }

    @Test fun aUsageTapDuringARunningTurnShowsWaitingAndStartsNoAgyUntilTheTurnEnds() {
        compose.setContent { ScreenshotFrame(dark = false) { AgyReportHost("usage", source, onClose = {}, pollMs = 20) } }
        compose.waitUntil(5_000) { shown("Waiting") }
        letTimePass()
        assertEquals("no agy beside the live turn", 0, calls.get())
        compose.onNodeWithText("Waiting").assertExists()
        running.set(false)
        compose.waitUntil(10_000) { shown("42 %") }
        assertEquals("one agy once the turn ended", 1, calls.get())
    }

    @Test fun aUsageTapDuringARunningTurnShowsTheLastRowsWithTheirAgeAndStartsNoAgy() {
        saveRows("17 %", minutesAgo = 3)
        compose.setContent { ScreenshotFrame(dark = false) { AgyReportHost("usage", source, onClose = {}, pollMs = 20) } }
        compose.waitUntil(5_000) { shown("17 %") }
        letTimePass()
        assertEquals("the last rows, and no agy beside the live turn", 0, calls.get())
        compose.onNodeWithText("17 %").assertExists()
        compose.onNodeWithText("\u20663\u2069 min ago").assertExists()
    }

    @Test fun rowsUnderAMinuteOldCarryNoAgeLabel() {
        saveRows("17 %", minutesAgo = 0)
        compose.setContent { ScreenshotFrame(dark = false) { AgyReportHost("usage", source, onClose = {}, pollMs = 20) } }
        compose.waitUntil(5_000) { shown("17 %") }
        assertEquals(0, compose.onAllNodesWithText("ago", substring = true).fetchSemanticsNodes().size)
    }

    @Test @Config(qualifiers = "fr-night")
    fun frenchSavedRowsSayIlYA() {
        saveRows("17 %", minutesAgo = 3)
        compose.setContent { ScreenshotFrame(dark = true) { AgyReportHost("usage", source, onClose = {}, pollMs = 20) } }
        compose.waitUntil(5_000) { shown("\u20663\u2069 min") || compose.onAllNodesWithText("il y a", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("il y a \u20663\u2069 min").assertExists()
        keepForTheEye("fr_dark")
    }

    @Test @Config(qualifiers = "ar-night")
    fun arabicSavedRowsSayMundhu() {
        saveRows("17 %", minutesAgo = 3)
        compose.setContent { ScreenshotFrame(dark = true) { AgyReportHost("usage", source, onClose = {}, pollMs = 20) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("منذ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("دقائق", substring = true).assertExists()
        keepForTheEye("ar_dark")
    }

    /** Critic R4 S2: a refresh that fails keeps the last good rows and their age on screen, the failure above them. */
    @Test fun aFailedRefreshStillShowsTheLastRowsWithTheirAgeAndTheFailure() {
        saveRows("17 %", minutesAgo = 3)
        running.set(false)
        val failing = object : AgyCommandSource by source {
            override suspend fun report(command: String): String {
                calls.incrementAndGet()
                throw IllegalStateException("timeout")
            }
        }
        compose.setContent { ScreenshotFrame(dark = false) { AgyReportHost("usage", failing, onClose = {}, pollMs = 20) } }
        compose.waitUntil(10_000) { calls.get() == 1 && shown("Antigravity didn’t answer: timeout") }
        compose.onNodeWithText("17 %").assertExists()
        compose.onNodeWithText("\u20663\u2069 min ago").assertExists()
        assertEquals("one agy for that tap", 1, calls.get())
    }
}
