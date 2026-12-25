package com.jarves.mh.ui.v027

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v022.StepSummary

/**
 * 0.2.7 polish (Guest, Nov 9 11:34 AM « trop générique, fait par IA, pas pro ; tu montres des mécanismes que les pros ne
 * montrent pas »). How the Claude and ChatGPT apps show an agent at work: ONE quiet line whose words shimmer while it works
 * (« Réflexion… », « lance les tests… »), folded by default; a tap opens a short list of plain sentences of what was done
 * (« A lancé les tests », « A modifié Panier.kt »). No step card, no command, no monospace, no duration, no counter, no tool
 * name, no spinner. The sentences are [StepSummary]'s (0.2.2), without the « · N lignes » tail.
 */
object QuietWork {
    /** The plain-sentence rows of the finished steps: tools only (no notes, no thinking), grouped like the 0.2.2 trace. */
    fun rows(items: List<ActivityItem>): List<StepSummary.Row> =
        StepSummary.rows(items.filter { it.kind == ActivityKind.TOOL && it.isComplete }).map { it.copy(lines = null) }
            // A sentence said once: « A lancé les tests » before and after a fix reads once, at its last place.
            .asReversed().distinctBy { Triple(it.kind, it.arg, it.failed) }.asReversed()
}

/** A short phrase whose ink sweeps softly left to right (Claude's « Thinking… » shimmer); still under reduce-motion. */
@Composable
fun ShimmerText(text: String, modifier: Modifier = Modifier, running: Boolean = true) {
    val c = OutlawTheme.colors
    // Design loop r12 (judges r11 + r11b: 13 / 14 sp grey lines beside 13 sp hours): every quiet line is the 13 sp meta style.
    val style = QUIET_META_STYLE
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    if (!running || reduced) {
        Text(text, modifier, style = style, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val t = rememberInfiniteTransition(label = "v027-shimmer")
    val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "v027-shimmer-x")
    val base = c.textSecondary
    val shine = c.textPrimary
    val w = 220f
    val brush = Brush.linearGradient(
        colors = listOf(base, shine, base),
        start = Offset(x * w - w / 2, 0f),
        end = Offset(x * w + w / 2, 0f),
    )
    Text(text, modifier, style = style.copy(brush = brush), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * The one quiet line: the agent's small shape (optional), the phrase, a small chevron when there is something to open.
 * 48 dp to the finger; TalkBack hears the phrase and « replié / déplié ».
 */
/** Test tag of a quiet line's leading state glyph (design loop r9). */
const val QUIET_LINE_GLYPH_TAG = "v027-quiet-glyph"

/** Design loop r12: ONE rule for every quiet grey line — a glyph box, its mark at the box's start, a gap, 13 sp words.
 *  Design loop r14 (judges r13 + r13b: the words at 46 dp, the mark at 16 — a 30 dp indent, two left edges): the box is the
 *  mark's own 16 dp and the gap 8, so the words start at 40 dp, as a list row's icon and label. */
val QUIET_GLYPH_BOX: androidx.compose.ui.unit.Dp = 16.dp
val QUIET_GLYPH_GAP: androidx.compose.ui.unit.Dp = 8.dp
/** Design loop r13: optical pull-backs of the Lucide marks whose ink sits inside their box (pause 4 dp, file-code ≈ 2.7 dp). */
val QUIET_PAUSE_OPTICAL: androidx.compose.ui.unit.Dp = (-3).dp
val QUIET_FILE_OPTICAL: androidx.compose.ui.unit.Dp = (-2).dp
val QUIET_META_STYLE: TextStyle get() = TextStyle(fontFamily = com.jarves.mh.ui.theme.OutlawFonts.Sans, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal)

@Composable
fun QuietWorkLine(
    phrase: String,
    running: Boolean,
    open: Boolean,
    canOpen: Boolean,
    onToggle: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    shape: (@Composable (Modifier) -> Unit)? = null,
    stopped: Boolean = false,
) {
    val c = OutlawTheme.colors
    val state = stringResource(if (open) R.string.v027_open else R.string.v027_folded)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .then(if (canOpen) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier)
            .semantics { if (running) liveRegion = LiveRegionMode.Polite; if (canOpen) stateDescription = state }
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(QUIET_GLYPH_GAP),
    ) {
        // Design loop r9 (blind r8 « flat grey status lines », judges r8 + r8b: no hierarchy): every quiet line leads with its
        // state — a live accent dot while it works, a quiet ✓ when done, a pause when cut — so the eye reads state, then words.
        // Design loop r12 (judges r11 + r11b: glyph edges at 16.5 / 18.5 / 20 / 21 / 22 dp): the glyph sits at the START of
        // its 20 dp box, so every quiet line's mark — dot, ✓, pause, file — starts on the thread's 16 dp gutter.
        Box(Modifier.size(QUIET_GLYPH_BOX).testTag(QUIET_LINE_GLYPH_TAG), contentAlignment = Alignment.CenterStart) {
            when {
                shape != null -> shape(Modifier.size(QUIET_GLYPH_BOX))
                running -> Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.accent))
                // Design loop r13 (measured r12: ✓ ink at 16.5 dp, pause at 19.0): Lucide's pause has a 4 dp inner margin; it is pulled
                // back so every mark's ink starts on the 16 dp gutter.
                else -> Icon(if (stopped) OutlawIcons.Pause else OutlawIcons.CheckCircle, null, Modifier.offset(x = if (stopped) QUIET_PAUSE_OPTICAL else 0.dp).size(16.dp), tint = c.textTertiary)
            }
        }
        ShimmerText(phrase, Modifier.weight(1f, fill = false), running = running)
        if (canOpen) Icon(
            OutlawIcons.ChevronRight, contentDescription = null, tint = c.textTertiary,
            modifier = Modifier.size(16.dp).rotate(if (open) 90f else 0f),
        )
    }
}

/** The list a tap opens: one plain sentence per thing done, quiet grey, a failed one says so in words. */
@Composable
fun HumanSteps(rows: List<StepSummary.Row>, modifier: Modifier = Modifier, indent: Boolean = true) {
    val c = OutlawTheme.colors
    Column(
        modifier.padding(start = if (indent) QUIET_GLYPH_BOX + QUIET_GLYPH_GAP else 0.dp, bottom = 4.dp).testTag(com.jarves.mh.ui.V027_LIVE_STEPS_TAG),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { row ->
            val words = StepSummary.text(row)
            val line = if (row.failed) stringResource(R.string.v027_step_failed, words) else words
            Text(
                line,
                style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
                color = if (row.failed) c.textPrimary else c.textSecondary,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
