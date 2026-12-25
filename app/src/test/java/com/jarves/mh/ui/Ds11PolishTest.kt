package com.jarves.mh.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.R
import com.jarves.mh.outlaw.ux.LoadedContext
import com.jarves.mh.ui.design.SectionLabel
import com.jarves.mh.ui.hermes.HermesTabEmpty
import com.jarves.mh.ui.tools.LoadedContextPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** DS11 design touch-ups: each assertion fails on c2c8504 (before the fix) and passes after. */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Ds11PolishTest : ScreenshotBase() {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** DR-DSPOLISH S2: one section-header style — sentence case like the grouped pages, never upper-cased. */
    @Test fun sectionLabelKeepsSentenceCase() {
        compose.setContent { ScreenshotFrame(false) { SectionLabel("Projets récents") } }
        compose.onNodeWithText("Projets récents").assertExists()
        compose.onAllNodesWithText("PROJETS RÉCENTS").assertCountEquals(0)
    }

    /** DR-IDEAS1 S4 + S5: « OUTLAW.md » shown once; « non approuvé » is its own trailing status, not subtitle prose. */
    @Test fun loadedContextRowsSayThingsOnce() {
        val lines = listOf(
            LoadedContext.Line(LoadedContext.Kind.RULES, "OUTLAW.md", "OUTLAW.md"),
            LoadedContext.Line(LoadedContext.Kind.PLUGIN, "lint-pack 1.2", ".outlaw/plugins/lint-pack", active = false),
        )
        compose.setContent { ScreenshotFrame(false) { LoadedContextPage(lines, onBack = {}) } }
        compose.onAllNodesWithText("OUTLAW.md").assertCountEquals(1)
        compose.onNodeWithText(".outlaw/plugins/lint-pack").assertExists()
        compose.onNodeWithText(ctx.getString(R.string.ideas_loaded_not_approved)).assertExists()
        // At 100 % it is a trailing status (same line as the row, after the text column).
        val p = compose.onNodeWithText(".outlaw/plugins/lint-pack").getBoundsInRoot()
        val label = compose.onNodeWithText(ctx.getString(R.string.ideas_loaded_not_approved)).getBoundsInRoot()
        assertTrue("label left ${label.left} after path right ${p.right}", label.left >= p.right)
    }

    /** DR-DSPOLISH2 S2: the Hermes empty state sits in the middle of the page, not pinned under the title. */
    @Test fun hermesEmptyStateIsCentred() {
        compose.setContent { ScreenshotFrame(false) { HermesTabEmpty(onPickProject = {}) } }
        val root = compose.onRoot().getBoundsInRoot()
        val t = compose.onNodeWithText(ctx.getString(R.string.dspa_hermes_empty_title)).getBoundsInRoot()
        val ratio = ((t.top + t.bottom) / 2 - root.top) / (root.bottom - root.top)
        assertTrue("title centre at ${"%.2f".format(ratio)} of the screen", ratio in 0.38f..0.62f)
    }

    /** DR-IDEAS1 S2 / DR-MCPX S2: « mode Demander » never breaks inside, and a wrapped line never starts with « · »
     *  (DS11b: every « · » stays glued to the word before it; the only breaks left are after « · »). */
    @Test fun schedRunLineKeepsModeTogether() {
        val s = ctx.getString(R.string.ideas_sched_run_line, "08:00", "terminé", "Demander")
        assertEquals("08:00\u00A0· terminé\u00A0· mode\u00A0Demander", s)
    }

    /** DS11b (RV-DS11 SHOULD-2): the same two rules in all 7 locales; formats with 3 args, all present. zh has no space
     *  around « 模式 » (CJK), so only the « · » rule applies there. */
    @Test fun schedRunLineRulesHoldInEveryLocale() {
        for (tag in listOf("en", "fr", "es", "ru", "ar", "hi", "zh")) {
            val conf = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
            val s = ctx.createConfigurationContext(conf).getString(R.string.ideas_sched_run_line, "T1", "S2", "M3")
            listOf("T1", "S2", "M3").forEach { assertTrue("$tag: « $s » lacks $it", s.contains(it)) }
            // DRFIX10 (DR-DRFIX8 N1): Arabic never puts « · » beside a value (it reads as zero); its separator is « — », same NBSP rule.
            val sep = if (tag == "ar") "—" else "·"
            if (tag == "ar") assertTrue("ar: « $s » — no middle dot beside a value", !s.contains("·"))
            assertTrue("$tag: « $s » — NBSP right before « $sep » after the state", s.contains("S2\u00A0$sep"))
            assertTrue("$tag: « $s » — no line may start with « $sep » (an NBSP before every « $sep »)", !s.contains(" $sep") && s.contains("T1\u00A0$sep"))
            if (tag != "zh") assertTrue("$tag: « $s » — the mode never splits", s.contains("\u00A0M3") || s.contains("M3\u00A0"))
        }
    }
}

/** Unclipped bounds (position in root + size): a lazy list clips what overflows, the defect this looks for. */
private fun androidx.compose.ui.test.SemanticsNodeInteraction.rawBounds(): androidx.compose.ui.geometry.Rect {
    val n = fetchSemanticsNode()
    return androidx.compose.ui.geometry.Rect(n.positionInRoot, androidx.compose.ui.geometry.Size(n.size.width.toFloat(), n.size.height.toFloat()))
}

/** DS11b (RV-DS11 MUST-1/SHOULD-1, RV-DS11b SHOULD-1): when the empty state is taller than ≈ 86 % of the viewport it
 *  must grow its item (the list scrolls), never spill above it over the large title or below it. The frames below are
 *  short (split-screen heights) and the text large so the column IS taller than 86 % of the whole screen (asserted first, so the guard cannot
 *  pass vacuously); with 327f9fe/1912fa9's fixed-height item the icon then sat above the item's top. */
internal fun assertHermesEmptyStaysInsideItsItem(t: ScreenshotBase, ctx: android.content.Context) {
    t.compose.setContent { ScreenshotFrame(false) { HermesTabEmpty(onPickProject = {}) } }
    val root = t.compose.onRoot().rawBounds()
    val item = t.compose.onNodeWithTag(com.jarves.mh.ui.hermes.HERMES_EMPTY_TAG).rawBounds()
    val icon = t.compose.onNodeWithTag(com.jarves.mh.ui.hermes.HERMES_EMPTY_ICON_TAG, useUnmergedTree = true).rawBounds()
    val pick = t.compose.onNodeWithText(ctx.getString(R.string.dspa_hermes_pick), useUnmergedTree = true).rawBounds()
    val content = pick.bottom - icon.top
    assertTrue("precondition: column ${content} taller than 86 % of the screen ${root.height}", content > com.jarves.mh.ui.hermes.HERMES_EMPTY_FRACTION * root.height)
    assertTrue("item ${item.height} grew to hold the column ${content}", item.height >= content - 0.5f)
    assertTrue("icon top ${icon.top} above its item top ${item.top} (spills over the large title)", icon.top >= item.top - 0.5f)
    assertTrue("button bottom ${pick.bottom} below its item bottom ${item.bottom} (spills past the list's end)", pick.bottom <= item.bottom + 0.5f)
}

@Config(sdk = [35], qualifiers = "fr-w780dp-h200dp-land-xhdpi", fontScale = 2.0f)
class Ds11PolishTestLandscape : ScreenshotBase() {
    @Test fun hermesEmptyStateGrowsInsteadOfOverlapping() =
        assertHermesEmptyStaysInsideItsItem(this, ApplicationProvider.getApplicationContext())
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h240dp-xhdpi", fontScale = 2.0f)
class Ds11PolishTestHermesFont200 : ScreenshotBase() {
    @Test fun hermesEmptyStateGrowsAtFont200OnAShortScreen() =
        assertHermesEmptyStaysInsideItsItem(this, ApplicationProvider.getApplicationContext())
}

/** DS11b: at font 150 % the « non approuvé » status sits under the origin path (stacked), so the path stays on one line
 *  instead of wrapping letter by letter beside a trailing label. Fails on 327f9fe (label trailing, path on 3 lines). */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class Ds11PolishTestFont150 : ScreenshotBase() {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun notApprovedStacksUnderThePathAtLargeText() {
        val path = ".outlaw/plugins/lint-pack"
        val lines = listOf(LoadedContext.Line(LoadedContext.Kind.PLUGIN, "lint-pack 1.2", path, active = false))
        compose.setContent { ScreenshotFrame(false) { LoadedContextPage(lines, onBack = {}) } }
        val p = compose.onNodeWithText(path).getBoundsInRoot()
        val label = compose.onNodeWithText(ctx.getString(R.string.ideas_loaded_not_approved)).getBoundsInRoot()
        assertTrue("label top ${label.top} under path bottom ${p.bottom}", label.top >= p.bottom)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(path).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals("origin path lines at font 150 %", 1, layouts.single().lineCount)
    }
}
