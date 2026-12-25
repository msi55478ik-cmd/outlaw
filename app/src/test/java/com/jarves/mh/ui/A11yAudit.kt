package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import com.jarves.mh.ui.design.EllipsisIsIntended
import com.jarves.mh.ui.design.FoldedBehindShowAll
import java.io.File

/**
 * 0.4 D8 accessibility audit: walks the merged semantics tree of what is on screen and reports
 *  - clickable nodes whose touch target is under 48 x 48 dp (Material's minimum, TalkBack and thumbs),
 *  - clickable nodes with nothing to read: no text, no content description (an icon-only button without a label),
 *  - screens with no heading at all (TalkBack's heading navigation has nothing to jump to).
 *  - (FD4, critique R4-M7 / minor 15) Text cut by its layout: an ellipsis, or text overflowing its box (a word
 *    eaten by a badge, a title reduced to "…"), on every audited shot and so at 150 % text too. A Text marked
 *    [com.jarves.mh.ui.design.ellipsisIsIntended] (a long file name in a list) may end in "…" on ONE line.
 * Nodes cut by the viewport (half-scrolled rows, the edge of a horizontal strip) are skipped: their visible
 * size says nothing about their real size.
 */
internal object A11yAudit {
    const val MIN_TARGET_DP = 48f
    /** Sub-pixel rounding: 47.6 dp is a 48 dp target laid out on an xhdpi grid. */
    private const val TOLERANCE_DP = 0.5f

    fun violations(compose: ComposeContentTestRule, requireHeading: Boolean = true): List<String> {
        val all = compose.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = false)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        val out = mutableListOf<String>()
        val clickables = all.filter { it.config.contains(SemanticsActions.OnClick) }
        for (node in clickables) {
            if (node.config.getOrNull(SemanticsProperties.Disabled) != null && labelOf(node).isEmpty()) continue
            val d = node.layoutInfo.density.density
            val bounds = node.boundsInRoot
            val clipped = bounds.width < node.size.width * 0.95f || bounds.height < node.size.height * 0.95f
            if (clipped) continue
            // The laid-out size of the target's layout node (which includes Material's
            // minimumInteractiveComponentSize box around a 40 dp IconButton), not touchBoundsInRoot: Compose widens
            // every small pointer target to 48 dp in hit testing only where nothing overlaps, so that probe passes
            // a 20 dp text link and a 24 dp checkbox that still miss thumbs next to their neighbours.
            val w = maxOf(node.size.width, node.layoutInfo.width) / d
            val h = maxOf(node.size.height, node.layoutInfo.height) / d
            val label = labelOf(node)
            val who = describe(node, label)
            if (w + TOLERANCE_DP < MIN_TARGET_DP || h + TOLERANCE_DP < MIN_TARGET_DP) {
                out += "small target ${"%.0f".format(java.util.Locale.ROOT, w)}x${"%.0f".format(java.util.Locale.ROOT, h)} dp: $who"
            }
            if (label.isEmpty()) out += "no label: $who"
        }
        out += truncations(compose)
        if (requireHeading && all.none { it.config.contains(SemanticsProperties.Heading) }) out += "no heading on screen"
        return out
    }

    /** Text nodes whose layout cut them: an ellipsis on any line, or a visual overflow of their box. */
    fun truncations(compose: ComposeContentTestRule): List<String> {
        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        val out = mutableListOf<String>()
        for (node in texts) {
            val results = mutableListOf<TextLayoutResult>()
            val got = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) ?: false
            val r = results.firstOrNull() ?: continue
            if (!got || r.lineCount == 0) continue
            val ellipsized = (0 until r.lineCount).any { r.isLineEllipsized(it) }
            // Not hasVisualOverflow: its width test trips on sub-pixel rounding for every Text under Robolectric.
            // A line that runs past the box (softWrap = false, Clip) or more lines than maxLines (Clip) is a cut.
            // Line WIDTH, not its right edge: a centred label's line sits in a paragraph wider than its box.
            val w = r.size.width + 1.5f
            // A single line wider than its box, when the box could not grow (it is at its max width): clipped.
            // (A box with room left, like a crumb in a sideways-scrolling row, is never cut by its width.)
            val atMaxWidth = r.layoutInput.constraints.hasBoundedWidth && r.size.width >= r.layoutInput.constraints.maxWidth - 1
            val wide = atMaxWidth && (
                (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > w } ||
                    (r.lineCount == 1 && r.multiParagraph.intrinsics.maxIntrinsicWidth > w)
                )
            val tooManyLines = r.didOverflowHeight && r.size.height < r.multiParagraph.height - 1.5f
            if (!ellipsized && !wide && !tooManyLines) continue
            val intended = node.config.getOrNull(EllipsisIsIntended) != null
            if (intended && r.lineCount == 1) continue
            if (node.config.getOrNull(FoldedBehindShowAll) != null) continue // I5: folded, "Afficher tout" right below
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            val b = node.boundsInRoot
            val d = node.layoutInfo.density.density
            val how = if (ellipsized) "ellipsized" else "overflows"
            out += "cut text ($how, ${r.lineCount} line(s)) \"${text.take(48)}\" @${(b.left / d).toInt()},${(b.top / d).toInt()}dp"
        }
        return out
    }

    private fun labelOf(node: SemanticsNode): String {
        val c = node.config
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            c.getOrNull(SemanticsProperties.EditableText)?.text,
            c.getOrNull(SemanticsActions.OnClick)?.label,
        ).joinToString(" ").trim()
    }

    private fun describe(node: SemanticsNode, label: String): String {
        val role = node.config.getOrNull(SemanticsProperties.Role)?.toString() ?: "clickable"
        val b = node.boundsInRoot
        val where = "@${(b.left / node.layoutInfo.density.density).toInt()},${(b.top / node.layoutInfo.density.density).toInt()}dp"
        val testTag = node.config.getOrNull(SemanticsProperties.TestTag)?.let { " #$it" }.orEmpty()
        return "$role \"${label.take(40)}\" $where$testTag"
    }

    /**
     * Shots the audit enforces (the suffix after the locale/theme prefix), every prefix: projects, chat idle /
     * running / stop card / diff card / approval card, drawer, model sheet, settings, files, terminal, git panel,
     * onboarding, Agent and the Linux upgrade card.
     */
    val AUDITED = listOf(
        "screen_projects", "screen_chat", "chat_running", "chat_error", "fl2_stop_unreachable", "fl1_diff_pending",
        "d6_approval_command", "d6_approval_edit", "drawer_default", "model_sheet", "screen_settings", "d6_settings_tools",
        "d5_files", "d5_files_selection", "d5_terminal", "d5_terminal_running", "d6_git_dirty", "d5_onb_language",
        "d5_setup_tools", "d5_provider_setup", "screen_agent", "s1_engines_list", "d6_hooks_list", "d6_mcp_list", "d8_settings_linux_offer", "d8_agent_linux_offer", "s1_engines_list",
        // 0.2.6 polish: held clean once fixed (labelled switches, 48 dp chips, labelled 48 dp fields).
        "f22_v025_loop_mausbot", "f22_v025_herdr_agents", "f22_v025_buzz_fil",
        "f22_agent_page", "f22_v025_page_approbations", "f22_v025_page_identite", "f22_v025_page_ordinateur", "f22_v025_page_taches",
        "v020_vault_logins", "v020_vault_addresses",
    )

    /**
     * FD4 (critique minor 15): every state of the 0.4 screens is audited too, on all 8 prefixes: first run and
     * Linux setup (d5), tools and approvals (d6), the Linux card (d8), restored chats (l8) and FD4's own shots.
     */
    private val AUDITED_FAMILIES = listOf("d5", "d6", "d8", "l8", "fd4", "onb3", "f7")

    fun audited(name: String): Boolean = AUDITED.any { name.endsWith("_$it") } || AUDITED_FAMILIES.any { name.contains("_${it}_") }

    /**
     * Shots that render a whole screen or sheet (title included). The chat cards, Files and Terminal shots render
     * the tab body without the workspace bar, whose conversation title is the heading in the app.
     */
    private val WHOLE_SCREENS = listOf(
        "screen_projects", "screen_chat", "drawer_default", "model_sheet", "screen_settings", "d6_settings_tools",
        "d5_onb_language", "d5_setup_tools", "d5_provider_setup", "screen_agent", "s1_engines_list", "d6_hooks_list", "d6_mcp_list", "d8_settings_linux_offer", "d8_agent_linux_offer",
    )

    /** Whole first-run screens (FD4): every onboarding, setup and sign-in state has its title as a heading. */
    private val WHOLE_SCREEN_FAMILIES = listOf("onb3_", "d5_onb_", "d5_setup_", "d5_signin", "d5_provider_setup", "d6_settings_", "d6_mcp_", "d6_hooks_", "d6_git_")

    /** Not whole screens with a title: the diff viewer (its header is the file path) and the setup splash (a logo). */
    private val NO_TITLE = listOf("d6_git_diff", "d5_setup_loading", "onb3_launch", "onb3_launch_slow", "onb3_ar_launch", "onb3_ar_launch_slow", "onb3_font150_launch", "onb3_font150_launch_slow")

    fun needsHeading(name: String): Boolean = NO_TITLE.none { name.endsWith("_$it") } &&
        (WHOLE_SCREENS.any { name.endsWith("_$it") } || WHOLE_SCREEN_FAMILIES.any { name.contains("_$it") })

    /** Every audited shot is enforced in full (the lane L chat allowlist was emptied at I4, hooks merged). */
    @Suppress("UNUSED_PARAMETER")
    fun enforced(name: String, problems: List<String>): List<String> = if (System.getenv("A11Y_SURVEY") != null) emptyList() else problems

    /** Report-only mode for a survey (env A11Y_SURVEY=dir): every shot's violations go to one file per shot. */
    fun survey(name: String, problems: List<String>) {
        val dir = System.getenv("A11Y_SURVEY") ?: return
        File(dir).mkdirs()
        File(dir, "$name.txt").writeText(problems.joinToString("\n"))
    }
}
