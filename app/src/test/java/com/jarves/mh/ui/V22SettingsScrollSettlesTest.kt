package com.jarves.mh.ui

import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.2 copy cut (v4, 2026-10-26): scrolling Réglages down to « Apparence » never went idle — the main thread recomposed
 * for 25 min, then the test JVM ran out of memory (ChatGptShots settingsTheme / v2SettingsAppearance; the same tests take
 * 0.5 s on v22-c). A screen that never settles is a frozen, battery-draining page on a phone.
 *
 * With the clock held by hand (no auto-advance, so this test cannot hang), every list position of Réglages must settle:
 * after the first second at that position, one more second applies no composition change.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V22SettingsScrollSettlesTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun changes(): Long = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    private fun setReglages() {
        compose.setContent {
            ScreenshotFrame(true, true) {
                SettingsScreen(
                    state = readyState(true),
                    onSaveProvider = { _, _ -> },
                    onDiscoverModels = { _, _ -> error("unused") },
                    onValidateProvider = { _, _, _ -> error("unused") },
                    onSetThemeMode = {},
                    onPing = {},
                    onClearTerminal = {},
                    getSavedApiKey = { "" },
                    getSavedApiKeys = { emptyList() },
                    onAddApiKey = { _, _, _ -> emptyList() },
                    onActivateApiKey = { _, _ -> emptyList() },
                    onRemoveApiKey = { _, _ -> emptyList() },
                )
            }
        }
    }

    /**
     * The end state of ChatGptShots.settingsTheme (« Système » on screen), with the clock held so it cannot hang. The list
     * is scrolled by index, row by row, until « Système » is composed: performScrollToNode under a held clock loops
     * (each idle pass grows Robolectric's trace queue until the test JVM runs out of memory; the same test-step loop F1
     * found on the Agents page, which its LargeTitleScaffold fix c13dd2bb removes at the root). The settle check is unchanged.
     */
    @Test fun scrollToThemeSettles() {
        compose.mainClock.autoAdvance = false
        setReglages()
        compose.mainClock.advanceTimeBy(2_000)
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val system = ctx.getString(com.jarves.mh.R.string.theme_system)
        val list = compose.onAllNodes(hasScrollToNodeAction()).onFirst()
        val rows = list.fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.CollectionInfo) { null }?.rowCount ?: 0
        val shown = { compose.onAllNodes(hasText(system), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        var at = -1
        for (i in 0 until rows) {
            list.performScrollToIndex(i)
            compose.mainClock.advanceTimeBy(500)
            if (shown()) { at = i; break }
        }
        assertTrue("« $system » reached by index (rows $rows)", at >= 0)
        val changed = java.util.Collections.synchronizedList(mutableListOf<String>())
        var watching = false
        val handle = Snapshot.registerApplyObserver { set, _ -> if (watching) set.forEach { o -> changed += o.javaClass.name + ":" + o.toString().take(160) } }
        val per = mutableListOf<Long>()
        repeat(4) {
            val a = changes()
            changed.clear(); watching = true
            compose.mainClock.advanceTimeBy(1_000)
            watching = false
            per += changes() - a
        }
        handle.dispose()
        val top = changed.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8).joinToString("\n") { "    ${it.value}x ${it.key}" }
        assertTrue("after scrolling to « Système », changes per second $per; last second:\n$top", per.last() == 0L)
    }

    @Test fun everyPositionOfReglagesSettles() {
        compose.mainClock.autoAdvance = false
        setReglages()
        compose.mainClock.advanceTimeBy(2_000)
        val list = compose.onAllNodes(hasScrollToNodeAction()).onFirst()
        val rows = list.fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.CollectionInfo) { null }?.rowCount ?: 0
        assertTrue("Réglages exposes its rows to the list semantics ($rows)", rows > 3)
        val report = StringBuilder()
        val loops = mutableListOf<Int>()
        // Which state objects change while the screen should be idle: names the loop instead of only counting it.
        val changed = java.util.Collections.synchronizedList(mutableListOf<String>())
        var watching = false
        val handle = Snapshot.registerApplyObserver { set, _ -> if (watching) set.forEach { o -> changed += o.javaClass.name + ":" + o.toString().take(160) } }
        for (i in 0 until rows) {
            list.performScrollToIndex(i)
            compose.mainClock.advanceTimeBy(1_000)
            val a = changes()
            changed.clear(); watching = true
            compose.mainClock.advanceTimeBy(1_000)
            watching = false
            val b = changes()
            val range = list.fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.VerticalScrollAxisRange) { null }
            report.append("item $i: +${b - a} changes in the 2nd second, scroll ${range?.value?.invoke()} / ${range?.maxValue?.invoke()}\n")
            if (b - a > 0) {
                loops += i
                changed.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).forEach { (k, n) -> report.append("    ${n}x $k\n") }
            }
        }
        handle.dispose()
        println(report)
        assertTrue("Réglages keeps recomposing at items $loops:\n$report", loops.isEmpty())
    }
}
