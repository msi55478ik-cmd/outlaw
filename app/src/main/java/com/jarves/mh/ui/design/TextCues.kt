package com.jarves.mh.ui.design

import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics

/**
 * FD4: marks a Text whose single-line ellipsis is intentional (a long file name in a list row, where the row
 * opens the full name). The A11yAudit truncation check skips these; every other cut Text fails the audit.
 * Use it sparingly: each use is the allowlist (grep "ellipsisIsIntended").
 */
val EllipsisIsIntended = SemanticsPropertyKey<Unit>("EllipsisIsIntended")

fun Modifier.ellipsisIsIntended(): Modifier = semantics { set(EllipsisIsIntended, Unit) }

/**
 * I5: marks a multi-line Text folded to N lines with an "Afficher tout" button right under it (FL5's
 * AgyErrorText). Nothing is lost: one tap shows every line. The truncation check skips it only while folded.
 */
val FoldedBehindShowAll = SemanticsPropertyKey<Unit>("FoldedBehindShowAll")

fun Modifier.foldedBehindShowAll(): Modifier = semantics { set(FoldedBehindShowAll, Unit) }

/** Text scale from which one-line rows give their secondary text its own line (150 % in the matrix). */
const val LARGE_TEXT_SCALE = 1.3f

/** True at large system text (fontScale >= [LARGE_TEXT_SCALE]): rows stack instead of cutting words. */
@Composable
@ReadOnlyComposable
fun isLargeText(): Boolean = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE

/**
 * DRFIX6 (DR-UXA MUST 8): a product name (« Claude Code », « DeepSeek Harness ») is never split across two lines: its
 * spaces become no-break spaces, so the line breaker moves the whole name to the next line instead of cutting it.
 */
fun keepTogether(name: String): String = name.replace(' ', NO_BREAK_SPACE)

const val NO_BREAK_SPACE = '\u00A0'

/**
 * INT1 (design R11 M1): console/test output at large text wraps instead of being clipped, and every
 * wrapped continuation hangs 2 ch in, under the text after the ✓/✕ glyph (each output line is a paragraph).
 */
fun androidx.compose.ui.text.TextStyle.consoleWrap(): androidx.compose.ui.text.TextStyle =
    copy(textIndent = androidx.compose.ui.text.style.TextIndent(firstLine = 0.sp, restLine = 2.em))

/** Width of the right-edge fade that says "more to the right" on horizontally scrolled code. */
val ScrollFadeWidth: Dp = 32.dp

/**
 * Right-edge fade while [scroll] can still move forward (code blocks, tool output, the diff viewer).
 * Put it before the horizontalScroll modifier so it is drawn in the viewport, at the edge; the
 * content is forced LTR wherever this is used (code), so "right" is always the end of the line.
 */
fun Modifier.rightFadeCue(scroll: ScrollState, color: Color, width: Dp = ScrollFadeWidth, maxAlpha: Float = 1f): Modifier = drawWithContent {
    drawContent()
    if (scroll.canScrollForward) {
        val w = width.toPx().coerceAtMost(size.width)
        drawRect(
            brush = Brush.horizontalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = maxAlpha)), startX = size.width - w, endX = size.width),
            topLeft = Offset(size.width - w, 0f),
            size = Size(w, size.height),
        )
    }
}

/**
 * 0.2.2 A3-7: a horizontal scroller's edge fade on both sides, layout-direction aware. The end edge fades while
 * [scroll] can still move forward (more columns behind it), the start edge once it has moved; in RTL the forward
 * direction is to the left, so the two fades swap sides with it.
 */
fun Modifier.edgeFadeCue(scroll: ScrollState, color: Color, width: Dp = ScrollFadeWidth, maxAlpha: Float = 1f): Modifier = drawWithContent {
    drawContent()
    val w = width.toPx().coerceAtMost(size.width / 2f)
    val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
    fun fade(atRight: Boolean) = drawRect(
        brush = if (atRight) Brush.horizontalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = maxAlpha)), startX = size.width - w, endX = size.width)
        else Brush.horizontalGradient(listOf(color.copy(alpha = maxAlpha), color.copy(alpha = 0f)), startX = 0f, endX = w),
        topLeft = Offset(if (atRight) size.width - w else 0f, 0f),
        size = Size(w, size.height),
    )
    if (scroll.canScrollForward) fade(atRight = !rtl)
    if (scroll.canScrollBackward) fade(atRight = rtl)
}

/**
 * Bottom-edge fade while [scroll] can still move down (the approval card's long command, onboarding bodies
 * above their pinned action bar): says "there is more below" where a cut line would otherwise look final.
 */
fun Modifier.bottomFadeCue(scroll: ScrollState, color: Color, height: Dp = ScrollFadeWidth, maxAlpha: Float = 1f): Modifier = drawWithContent {
    drawContent()
    if (scroll.canScrollForward) {
        val h = height.toPx().coerceAtMost(size.height)
        drawRect(
            brush = Brush.verticalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = maxAlpha)), startY = size.height - h, endY = size.height),
            topLeft = Offset(0f, size.height - h),
            size = Size(size.width, h),
        )
    }
}

/**
 * [text] cut in the middle ("ThemeTo…ens.kt", "npm run t…-- --ci") so both its start and its end stay
 * readable in [maxWidthPx]. Binary search over how many characters are kept: about ten measurements.
 */
fun middleEllipsize(text: String, measurer: TextMeasurer, style: TextStyle, maxWidthPx: Int): String {
    if (maxWidthPx <= 0 || text.isEmpty()) return text
    // 0.5 (lane T): measure inside the real constraints and ask the layout itself whether it overflowed, so
    // shaping (Arabic joining, fallback fonts) and sub-pixel advances cannot leave the shown text 1 px too wide.
    fun fits(s: String) = !measurer.measure(
        s, style, maxLines = 1, softWrap = false, constraints = Constraints(maxWidth = maxWidthPx),
    ).hasVisualOverflow
    if (fits(text)) return text
    fun cut(keep: Int): String {
        val tail = (keep + 1) / 2 + (if (keep > 3) 1 else 0)
        val head = (keep - tail).coerceAtLeast(0)
        return text.take(head) + "\u2026" + text.takeLast(tail.coerceAtMost(text.length - head))
    }
    var lo = 0
    var hi = text.length - 1
    while (lo < hi) {
        val mid = (lo + hi + 1) / 2
        if (fits(cut(mid))) lo = mid else hi = mid - 1
    }
    return cut(lo)
}

/** One line of code-like text (a command, a file name) with a middle ellipsis instead of a cut end. */
@Composable
fun MiddleEllipsisText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textDecoration: TextDecoration? = null,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val max = constraints.maxWidth
        val shown = remember(text, style, max) {
            if (constraints.hasBoundedWidth) middleEllipsize(text, measurer, style, max) else text
        }
        Text(shown, style = style, color = color, maxLines = 1, softWrap = false, textDecoration = textDecoration)
    }
}
