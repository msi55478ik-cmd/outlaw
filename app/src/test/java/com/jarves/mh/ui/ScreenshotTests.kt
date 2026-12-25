@file:OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)

package com.jarves.mh.ui

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.test.hasTestTag
import com.jarves.mh.ui.engines.*

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.provideRoborazziContext
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.runtime.OpenCodeServerState
import com.jarves.mh.runtime.OpenCodeServerStatus
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders screens to PNG so they can be reviewed without a device, and asserts two things:
 *  1. Golden compare: shots named in [GOLDEN_SHOTS] are stored under src/test/screenshots/ and
 *     `-Proborazzi.test.verify=true` fails the test when a pixel changes (record mode refreshes them).
 *     Every other shot goes to build/outputs/roborazzi/ for review only.
 *  2. Legibility: every visible Text node must reach a minimum contrast against the pixels around it
 *     (catches black-on-black / white-on-white, which a missing content colour produces).
 * The content is wrapped exactly like the real app: PocketTheme + a Surface that provides the
 * background AND LocalContentColor (the app's root Scaffold does the same).
 * Reference device: itel P55+ (720x1612, ~ 360x806 dp).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ScreenshotBase {
    // B0: the v2 rule (StandardTestDispatcher) changes timing; migrating is test work, not a mechanical bump.
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    protected fun shot(
        name: String,
        dark: Boolean,
        online: Boolean = true,
        checkContrast: Boolean = true,
        settleSpinner: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        // 0.2.5 colour sheet (Guest Nov 6, « couleur spatiale »): OUTLAW_SPATIAL=A|B|C renders this shot with that candidate
        // into build/outputs/roborazzi/spatial_<K>_<name>.png and nothing else (no golden, no audit).
        val spatial = System.getenv("OUTLAW_SPATIAL")?.let { k -> com.jarves.mh.ui.theme.SpatialAccents.ALL.firstOrNull { it.key == k } }
        if (spatial != null) {
            val was = com.jarves.mh.ui.theme.Spatial.current
            com.jarves.mh.ui.theme.Spatial.current = spatial
            try {
                compose.setContent { ScreenshotFrame(dark, online) { content() } }
                compose.waitForIdle()
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/spatial_${spatial.key}_$name.png", RoborazziOptions(taskType = RoborazziTaskType.Record))
            } finally { com.jarves.mh.ui.theme.Spatial.current = was }
            return
        }
        V027EdgeProbe.listen()
        // Critic R4 N6: a running spinner is drawn as an open arc, not its first frame's « , » (see LocalSpinnerStillSweep).
        compose.setContent {
            ScreenshotFrame(dark, online) {
                if (settleSpinner) CompositionLocalProvider(LocalSpinnerStillSweep provides SHOT_SPINNER_SWEEP, content = content) else content()
            }
        }
        compose.waitForIdle()
        val golden = GOLDEN_SHOTS.any { shot -> GOLDEN_PREFIXES.any { prefix -> name == prefix + shot } }
        if (golden) {
            compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
        } else {
            val ctx = provideRoborazziContext().options.taskType
            // Review-only shots are never verified (no reference exists for them); record whenever any task runs.
            val type = if (ctx.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png", RoborazziOptions(taskType = type))
        }
        // 0.4 D8: accessibility audit (48 dp targets, labelled controls, a heading per screen) on the audited shots.
        val a11y = A11yAudit.violations(compose, requireHeading = A11yAudit.needsHeading(name))
        A11yAudit.survey(name, a11y)
        if (A11yAudit.audited(name)) {
            val left = A11yAudit.enforced(name, a11y)
            assertTrue("$name: accessibility audit: $left", left.isEmpty())
        }
        // Design loop r3 (be-ambitious, automated checks): LEGIBILITY_SURVEY=dir measures the pixels' contrast on EVERY shot,
        // the review-only ones too, and writes one report per shot (nothing fails here; the round reads the reports).
        System.getenv("LEGIBILITY_SURVEY")?.let { dir ->
            java.io.File(dir).mkdirs()
            java.io.File(dir, "$name.txt").writeText(runCatching { legibilityProblems(name) }.getOrElse { listOf("survey error: $it") }.joinToString("\n"))
        }
        if (checkContrast) {
            val problems = legibilityProblems(name)
            assertTrue("$name: illegible text (min ${Legibility.MIN_RATIO}:1): $problems", problems.isEmpty())
        }
    }

    /** Text nodes whose pixels do not stand out from their own background, as "text" contrast N. */
    protected fun legibilityProblems(name: String): List<String> {
        // captureToImage() hangs under Robolectric (PixelCopy); Roborazzi's capture works, so read its PNG back.
        val file = File("build/tmp/legibility/$name.png")
        compose.onRoot().captureRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        val img = requireNotNull(BitmapFactory.decodeFile(file.path)) { "no capture for $name" }
        val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        // SHELL-FIX4 (C83b, C81c precedent): page text lying wholly under LargeTitleScaffold's COLLAPSED glass bar is
        // occluded by it (not meant to be read there; TalkBack still reaches it by scrolling). The bar's own nodes stay checked.
        val bar = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.design.ios.COLLAPSED_TOP_BAR_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
        fun underCollapsedBar(n: androidx.compose.ui.semantics.SemanticsNode): Boolean {
            if (bar == null) return false
            var p = n.parent
            while (p != null) { if (p.id == bar.id) return false; p = p.parent }
            val b = bar.boundsInRoot; val r = n.boundsInRoot
            return r.top >= b.top - 0.5f && r.bottom <= b.bottom + 0.5f && r.left >= b.left - 0.5f && r.right <= b.right + 0.5f
        }
        // ChatGPT iOS (2026-10-24), same precedent: the Fil runs on under the FLOATING glass composer, so page text the
        // composer covers (wholly or partly) is occluded there, not meant to be read; the composer's own nodes stay checked.
        val composer = compose.onAllNodes(hasTestTag(OBSIDIAN_COMPOSER_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
        fun underFloatingComposer(n: androidx.compose.ui.semantics.SemanticsNode): Boolean {
            if (composer == null) return false
            var p: androidx.compose.ui.semantics.SemanticsNode? = n
            while (p != null) { if (p.id == composer.id) return false; p = p.parent }
            return n.boundsInRoot.overlaps(composer.boundsInRoot)
        }
        // ChatGPT iOS header (2026-10-24), same precedent: the Fil also runs on under the FLOATING glass header (the ≡
        // button, the model pill, the ✎ ⋯ capsule over a soft fade), so page text it covers is occluded there; the header's
        // own nodes stay checked.
        val header = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.obsidian.HEADER_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
        fun underFloatingHeader(n: androidx.compose.ui.semantics.SemanticsNode): Boolean {
            if (header == null) return false
            var p: androidx.compose.ui.semantics.SemanticsNode? = n
            while (p != null) { if (p.id == header.id) return false; p = p.parent }
            // Design loop r12: the thread dissolves through CHAT_TOP_FADE right under the header — text it covers there is
            // occluded the same way (the precedent of the floating composer above, wholly or partly).
            val hb = header.boundsInRoot
            val fade = CHAT_TOP_FADE.value * compose.density.density
            return n.boundsInRoot.overlaps(androidx.compose.ui.geometry.Rect(hb.left, hb.top, hb.right, hb.bottom + fade))
        }
        // 2.1 finesse, same precedent: Réglages' rows scroll on under the pinned search bar (an opaque capsule over a short
        // fade into the page), so page text it covers is occluded there; the bar's own nodes stay checked.
        val searchBar = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.settings.SETTINGS_SEARCH_BAR_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
        fun underSearchBar(n: androidx.compose.ui.semantics.SemanticsNode): Boolean {
            if (searchBar == null) return false
            var p: androidx.compose.ui.semantics.SemanticsNode? = n
            while (p != null) { if (p.id == searchBar.id) return false; p = p.parent }
            return n.boundsInRoot.overlaps(searchBar.boundsInRoot)
        }
        // UXA DS-E #2 (LargeTitleScaffold): above a floating bottom bar the page fades out on purpose (BOTTOM_EDGE_FADE);
        // page text lying partly in that fade is not meant to be read there either.
        val edgeFade = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.design.ios.BOTTOM_EDGE_FADE_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
        fun inBottomEdgeFade(n: androidx.compose.ui.semantics.SemanticsNode): Boolean =
            edgeFade != null && n.boundsInRoot.overlaps(edgeFade.boundsInRoot)
        return nodes.mapNotNull { node ->
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty().trim()
            if (text.isEmpty()) return@mapNotNull null
            if (underCollapsedBar(node)) return@mapNotNull null
            if (underFloatingComposer(node)) return@mapNotNull null
            if (underFloatingHeader(node)) return@mapNotNull null
            if (underSearchBar(node)) return@mapNotNull null
            if (inBottomEdgeFade(node)) return@mapNotNull null
            // Partly scrolled out of its list: what is left may be only padding, so it proves nothing.
            if (node.boundsInRoot.height < node.size.height * 0.6f) return@mapNotNull null
            val ratio = Legibility.inkContrast(img, node.boundsInRoot) ?: return@mapNotNull null
            if (ratio < Legibility.MIN_RATIO) "\"${text.take(40)}\" contrast ${"%.2f".format(ratio)}" else null
        }
    }
}

/** The same chrome as MainActivity + PocketDevApp's root: theme, background surface, content colour. */
@Composable
internal fun ScreenshotFrame(dark: Boolean, online: Boolean = true, content: @Composable () -> Unit) {
    // Design loop r3 (be-ambitious): OUTLAW_FONT_SCALE=1.3 renders every shot of the run with the phone's text 130 %.
    val scale = System.getenv("OUTLAW_FONT_SCALE")?.toFloatOrNull()
    if (scale != null) {
        val d = androidx.compose.ui.platform.LocalDensity.current
        CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, scale)) {
            ScreenshotFrameInner(dark, online, content)
        }
        return
    }
    ScreenshotFrameInner(dark, online, content)
}

@Composable
private fun ScreenshotFrameInner(dark: Boolean, online: Boolean, content: @Composable () -> Unit) {
    PocketTheme(themeMode = if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT) {
        // V1: a phone with a speech recogniser (the itel has one); Robolectric has none, which would grey every mic.
        CompositionLocalProvider(
            LocalOnlineOverride provides online,
            com.jarves.mh.ui.voice.LocalSpeechEngineFactory provides com.jarves.mh.ui.voice.SpeechEngineFactory { com.jarves.mh.ui.voice.FakeSpeechEngine() },
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) { content() }
        }
    }
}

/**
 * 0.4.1: fixtures that sit "3 h ago" or "26 h ago" fall in today's or yesterday's group depending on
 * the hour the suite runs (after 00:00 UTC "3 h ago" was yesterday and the drawer/files goldens moved).
 * For the test, this puts the JVM's local clock at about noon on the same calendar date as UTC, so the
 * day groups are the same whenever the suite runs; relative words ("il y a 3 h") do not depend on it.
 */
class MiddayTimeZone : org.junit.rules.ExternalResource() {
    private var saved: java.util.TimeZone? = null
    override fun before() {
        saved = java.util.TimeZone.getDefault()
        val utcHour = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).hour
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(java.time.ZoneOffset.ofHours(12 - utcHour)))
    }
    override fun after() {
        saved?.let(java.util.TimeZone::setDefault)
    }
}

/** Shots kept as goldens (fr light + fr dark of the core screens). */
internal val GOLDEN_PREFIXES = listOf("fr_light", "fr_dark")
internal val GOLDEN_SHOTS = listOf(
    // F2 (beta-3 merge): the running chat at 150 % text, Antigravity's /usage gauge and the timer wrapped under the bar.
    "_font150_chat_running",
    // F2 (critic S9): the same in Arabic RTL at 150 % (F2HeaderArLargeFontShots).
    "_f2_ar_font150_chat_running",

    // F7 « Cerveau d’expert »: the agent page rows (Cerveau, Vécu) and the Vécu list — fr light / fr dark / ar.
    "_f7_brain_rows", "_f7_vecu_list", "_f7_ar_brain_rows", "_f7_ar_vecu_list",
    // B4.3: the agent's toolbox (Outils, Repos) under its Cerveau.
    "_f7_toolbox", "_f7_ar_toolbox",
    // B4.4 D « Interface intelligente »: the outlaw-ui catalogue (data, questions, progress, answered) — fr light / fr dark / ar.
    "_b44_ui_data", "_b44_ui_ask", "_b44_ui_progress", "_b44_ui_answered",
    "_b44_ar_ui_data", "_b44_ar_ui_ask", "_b44_ar_ui_progress", "_b44_ar_ui_answered",
    // Onboarding V3 (Guest 2026-10-26 11:27Z « il est confus »): Bienvenue, IA, Ubuntu, launch — fr light / fr dark / ar dark.
    "_onb3_welcome", "_onb3_ai_key", "_onb3_ai_key_empty", "_onb3_ai_account", "_onb3_ubuntu_start", "_onb3_ubuntu_downloading", "_onb3_ubuntu_error", "_onb3_ubuntu_error_details", "_onb3_ubuntu_offline", "_onb3_launch", "_onb3_launch_slow",
    "_onb3_ar_welcome", "_onb3_ar_ai_key", "_onb3_ar_ai_key_empty", "_onb3_ar_ai_account", "_onb3_ar_ubuntu_start", "_onb3_ar_ubuntu_downloading", "_onb3_ar_ubuntu_error", "_onb3_ar_ubuntu_error_details", "_onb3_ar_ubuntu_offline", "_onb3_ar_launch", "_onb3_ar_launch_slow",
    // 2.2 agents batch 1 (v22-feat): the flat list, the creator, the avatar editor, the agent chat, « Ordinateur », the model picker.
    "_f22_agents_list", "_f22_bubble_hues", "_f22_create", "_f22_avatar", "_f22_chat", "_f22_chat_jules", "_f22_group_chat", "_f22_v024_group_room", "_f22_ar_v024_group_room", "_f22_computer", "_f22_model_picker",
    // Design critic B1 R3 S1/S5: the agent page, the chat bar, the live Ordinateur and the Approbations levels page are guarded too.
    "_f22_agent_page", "_f22_header_bar", "_f22_computer_live",
    // Design critic B1 R4 S-D1: Archivés opened, the delete confirmation and the « Modifier » page; the Arabic agent screens
    // (Mes agents, the agent page, Archivés, the chat bar, the delete confirmation, Modifier) as fr-prefixed ar_ variants.
    "_f22_agents_archived", "_f22_delete_confirm", "_f22_agent_settings",
    "_f22_ar_agents_list", "_f22_ar_agent_page", "_f22_ar_agents_archived", "_f22_ar_header_bar", "_f22_ar_delete_confirm", "_f22_ar_agent_settings",
    "_appr_page", "_appr_picker", "_appr_card", "_appr_card_family", "_appr_ar_page", "_appr_ar_picker", "_appr_ar_card", "_appr_ar_card_family",
    // Outlaw Studio (Atelier level 1): a token change applied live (before / after), the change card, Réglages › Outlaw Studio, live logs.
    "_atelier_tokens_default", "_atelier_tokens_applied", "_atelier_card", "_atelier_card_undone", "_atelier_history", "_studio_log", "_studio_file",
    // beta-4 F1 (Guest's beta-3 captures 01:34–01:42): the empty home and the engine « Agents » page, fr light / dark + ar dark.
    "_b4_home", "_b4_agents_hub", "_b4_ar_home", "_b4_ar_agents_hub", "_b4_ar_paths", "_b4_agents_hub_full", "_b4_ar_agents_hub_full",
    // UXV1: the Agents tab, the home's « Découvrir » row, DeepSeek Harness's refusal pane, the Linux download (speed/time/stop).
    "_uxv1_agents_hub", "_uxv1_dsh_not_auto", "_uxv1_runtime_downloading",
    // UX-A (UXA1): a Markdown table in a chat answer.
    "_uxa_table",
    // DRFIX2 (DR-UXA MUST 5): the table inside the real chat screen (light, dark, font 1.5, Arabic RTL).
    "_uxa_table_chat", "_uxa_font150_table_chat", "_uxa_ar_table_chat",
    // DRFIX2 (DR-UXA MUST 10): Poste, the home screen, is regression-guarded (fr light/dark).
    "_poste_normal", "_poste_empty_first", "_poste_empty_project", "_poste_offline", "_poste_blocked", "_poste_search",
    "_uxa_images",
    // DR-UXA MUST 6: a real project thumbnail beside an inert missing tile + a web tile with its site.
    "_uxa_images_local",
    // S4: Réglages (fr light/dark, font 1.5, Arabic RTL).
    "_s4_home", "_s4_updates", "_s4_font150_home", "_s4_font150_approvals", "_s4_ar_home", "_s4_ar_approvals",
    // S2: first run + project sheet (light/dark, font 1.5, Arabic RTL).
    "_s2_language", "_s2_engine", "_s2_runtime_start", "_s2_runtime_downloading", "_s2_runtime_weak", "_s2_runtime_interrupted", "_s2_project_sheet", "_s2_project_git", "_s2_font150_language", "_s2_font150_engine", "_s2_font150_runtime_start", "_s2_font150_runtime_downloading", "_s2_font150_runtime_weak", "_s2_font150_runtime_interrupted", "_s2_font150_project_sheet", "_s2_font150_project_git", "_s2_ar_language", "_s2_ar_engine", "_s2_ar_runtime_start", "_s2_ar_runtime_downloading", "_s2_ar_runtime_weak", "_s2_ar_runtime_interrupted", "_s2_ar_project_sheet", "_s2_ar_project_git",
    "_s2b_projets_sheet_new", "_s2b_projets_sheet_zip", "_s2b_font150_projets_sheet_new", "_s2b_font150_projets_sheet_zip", "_s2b_ar_projets_sheet_new", "_s2b_ar_projets_sheet_zip",
    "_screen_projects", "_screen_settings", "_screen_agent", "_screen_chat", "_chat_plan",
    // DR-DSPOLISH MUST-2: the real 4-tab shell (Projets root) and the Hermes tab root inside it.
    "_screen_shell", "_screen_hermes",
    "_model_sheet", "_opencode_install",
    // 0.4 D5: Files, Terminal, first run, provider setup, Agent on Claude Code.
    "_d5_files", "_d5_file_viewer", "_d5_terminal", "_d5_setup_error", "_d5_agent_claude_code",
    // 0.4 D6: MCP, hooks & approval card, Git panel, regrouped Settings.
    "_d6_mcp_list", "_d6_mcp_empty", "_d6_mcp_add_errors", "_d6_hooks_list", "_d6_approval_command", "_d6_approval_edit",
    "_d6_git_dirty", "_d6_git_conflict", "_d6_git_push_error", "_d6_git_diff", "_d6_settings_top", "_d6_settings_tools",
    // 0.4 D8: the Ubuntu 24.04 upgrade card (offer in Settings, rolled back + failed).
    "_d8_settings_linux_offer", "_d8_linux_rollback_failed",
    // MCP1: the global MCP list with the built-in and online groups.
    "_mcp1_builtin",
    // MCP1d: tall list (all three groups) + the web-search sheet.
    "_mcp1_all", "_mcp1_sheet",
    // MCPX-B: catalog with Higgsfield (OAuth) + Blender (PC), the OAuth sheet, the Blender sheet, font 1.5.
    // beta2 gauntlet design M4: a 40-character agent name ends in « … » clear of the header's ‹ and call buttons.
    "_v2b2_agent_header_long_name",
    "_mcpxb_catalog", "_mcpxb_oauth_sheet", "_mcpxb_oauth_connected", "_mcpxb_blender_sheet", "_mcpxb_font150_blender", "_mcpxb_font150_oauth",
)

/** Pixel-level contrast probe for one text node's bounds. */
internal object Legibility {
    /**
     * Below this the text is effectively invisible (black-on-black measures ~1.0-1.2). Body text is >= 4.5,
     * tertiary >= 3; Material's disabled controls (WCAG-exempt, onSurface at 38 %) measure ~2.5.
     */
    const val MIN_RATIO = 2.3

    fun luminance(argb: Int): Double {
        fun ch(v: Int): Double { val c = v / 255.0; return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((argb shr 16) and 0xFF) + 0.7152 * ch((argb shr 8) and 0xFF) + 0.0722 * ch(argb and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** Max contrast between the region's dominant colour (its background) and any pixel in it, or null if too small. */
    fun inkContrast(img: Bitmap, bounds: androidx.compose.ui.geometry.Rect): Double? {
        val l = bounds.left.toInt().coerceIn(0, img.width); val r = bounds.right.toInt().coerceIn(0, img.width)
        val t = bounds.top.toInt().coerceIn(0, img.height); val b = bounds.bottom.toInt().coerceIn(0, img.height)
        if (r - l < 8 || b - t < 8) return null
        val counts = HashMap<Int, Int>()
        val px = IntArray((r - l) * (b - t))
        img.getPixels(px, 0, r - l, l, t, r - l, b - t)
        for (p in px) counts.merge(p or 0xFF000000.toInt(), 1, Int::plus)
        val bg = counts.maxByOrNull { it.value }!!.key
        return px.maxOf { contrast(it or 0xFF000000.toInt(), bg) }
    }
}

/** The legibility gate must catch the B3 bug: implicit black text on the dark background. */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class LegibilityGateSelfTest : ScreenshotBase() {
    @Test fun blackOnBlackIsCaught() {
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0C))) {
                Text("Démarrage d'OpenCode…", color = Color(0xFF0B0B0C), fontSize = 22.sp)
                Text("Visible", color = Color(0xFFF4F4F2), fontSize = 22.sp, modifier = Modifier.padding(top = 64.dp))
            }
        }
        val problems = legibilityProblems("selftest_black_on_black")
        assertEquals(1, problems.size)
        assertTrue(problems.single().contains("OpenCode"))
    }

    /** RV-DSPOLISH SHOULD-1: only text WHOLLY under the collapsed bar is skipped; text straddling its edge is measured. */
    @Test fun onlyTextWhollyUnderTheCollapsedBarIsSkipped() {
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0C))) {
                Text("Sous la barre", color = Color(0xFF0B0B0C), fontSize = 22.sp, modifier = Modifier.padding(top = 8.dp))
                Text("À cheval", color = Color(0xFF0B0B0C), fontSize = 22.sp, modifier = Modifier.padding(top = 44.dp))
                // Drawn last = above the page text, as LargeTitleScaffold's collapsed glass bar is.
                Box(
                    Modifier.fillMaxWidth().height(56.dp).background(Color(0xFF0B0B0C))
                        .testTag(com.jarves.mh.ui.design.ios.COLLAPSED_TOP_BAR_TAG),
                )
            }
        }
        val problems = legibilityProblems("selftest_collapsed_bar")
        assertEquals(problems.toString(), 1, problems.size)
        assertTrue(problems.single().contains("cheval"))
    }

    @Test fun frameGivesImplicitTextTheThemeColour() {
        compose.setContent { ScreenshotFrame(dark = true) { Text("Ajouter OpenCode à ce projet", fontSize = 22.sp) } }
        assertEquals(emptyList<String>(), legibilityProblems("selftest_frame_dark"))
    }
}

private val runningServer = OpenCodeServerState(OpenCodeServerStatus.STARTING, url = "http://127.0.0.1:1/", projectId = "p")

abstract class OpenCodeShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun installCard() = shot("${prefix}_opencode_install", dark) {
        OpenCodeTab(false, false, 0f, null, null, OpenCodeServerState(), "p", {}, {}, {})
    }
    // 42 % of the "about 60 Mo" the install card announces (m11).
    @Test fun installing() = shot("${prefix}_opencode_installing", dark) {
        OpenCodeTab(false, true, 0.42f, androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.rt_install_downloading_version, "OpenCode", "1.19.0"), 26_424_115L to 62_914_560L, OpenCodeServerState(), "p", {}, {}, {})
    }
    @Test fun starting() = shot("${prefix}_opencode_starting", dark) {
        OpenCodeTab(true, false, 0f, null, null, runningServer, "p", {}, {}, {})
    }
    @Test fun failed() = shot("${prefix}_opencode_failed", dark) {
        OpenCodeTab(true, false, 0f, null, null,
            OpenCodeServerState(
                OpenCodeServerStatus.FAILED,
                projectId = "p",
                message = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.hci_opencode_start_failed) + "\n" +
                    androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.l03_opencode_port_in_use),
                failure = com.jarves.mh.runtime.OpenCodeFailure.PORT_IN_USE,
                detail = "Error: listen EADDRINUSE 127.0.0.1:41234",
            ), "p", {}, {}, {})
    }
    @Test fun stopped() = shot("${prefix}_opencode_stopped", dark) {
        OpenCodeTab(true, false, 0f, null, null, OpenCodeServerState(OpenCodeServerStatus.STOPPED, projectId = "p"), "p", {}, {}, {})
    }
    /** D7: the running bar (the web view itself is OpenCode's page; a plain stand-in here). */
    @Test fun running() = shot("${prefix}_opencode_running", dark) {
        OpenCodeRunningChrome(address = "127.0.0.1:41234", loading = true, onReload = {}, onOpenInBrowser = {}, onRestart = {}, onStop = {}) {
            Box(Modifier.fillMaxSize().background(if (dark) Color(0xFF131313) else Color(0xFFF8F8F8)).padding(16.dp)) {
                Text("opencode · boutique-abidjan", color = if (dark) Color(0xFFE6E6E6) else Color(0xFF1A1A1A), fontSize = 14.sp)
            }
        }
    }
    @Test fun modelsLoading() = shot("${prefix}_models_loading", dark) {
        AntigravityModelsEmptyState(loading = true, error = null, signedIn = true, onRetry = {})
    }
    @Test fun modelsSignedOut() = shot("${prefix}_models_signed_out", dark) {
        AntigravityModelsEmptyState(loading = false, error = null, signedIn = false, onRetry = {}, onSignIn = {})
    }
}

// Matrix: FR/EN x light/dark, 150 % text in both themes, one Arabic RTL pass.
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class OpenCodeShotsFrLight : OpenCodeShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class OpenCodeShotsFrDark : OpenCodeShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class OpenCodeShotsEnLight : OpenCodeShots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class OpenCodeShotsEnDark : OpenCodeShots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class OpenCodeShotsFrLightLargeFont : OpenCodeShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class OpenCodeShotsFrDarkLargeFont : OpenCodeShots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class OpenCodeShotsArDark : OpenCodeShots("ar_dark", true)
