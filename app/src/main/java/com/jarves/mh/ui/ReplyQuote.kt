package com.jarves.mh.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Outlaw 0.1.1 H (Guest 2026-10-31: swipe to reply, like WhatsApp). A reply is the person's words after the answered
 * message, quoted: `> « quote »` then a blank line then the reply. The agent reads the quote as context; the person's
 * bubble draws it as a strip at its top (never the `>`).
 */
object ReplyQuote {
    const val MAX = 160
    /** 0.2.2 K: the chip and the bubble line show about 60 characters on one line. */
    const val CHIP_MAX = 60

    /** The answered message on one line, cut at [MAX] characters — never a raw fence or JSON (0.2.2 K, [PlainPreview]). */
    fun snippet(text: String): String {
        val body = PlainPreview.of(parse(text).second)
        val line = body.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").replace(Regex("[*_`#>]+"), "")
        return if (line.length > MAX) line.take(MAX - 1).trimEnd() + "…" else line
    }

    fun compose(quoted: String, reply: String): String = "> " + snippet(quoted) + "\n\n" + reply

    /** 0.2.2 B2: how long the quoted message stays lit after a tap on « ↪ extrait » (Grok). */
    const val FLASH_MS = 1_200L

    /**
     * 0.2.2 B2 (Grok): the message a quote points at — the latest one before [before] whose own snippet is the quote (or
     * starts with its words when the quote was cut with « … »). Null when it is not loaded or no longer there.
     */
    fun findQuoted(quote: String, messages: List<ChatMessage>, before: Int): Int? {
        val q = quote.trim()
        if (q.isEmpty()) return null
        val stem = q.removeSuffix("…").trimEnd()
        for (i in (minOf(before, messages.size) - 1) downTo 0) {
            val m = messages[i]
            if (!canReply(m)) continue
            val s = snippet(m.text)
            if (s == q || (stem.length >= 8 && s.startsWith(stem))) return i
        }
        return null
    }

    /** The brief light on the quoted message: the accent at low alpha behind the row, nothing otherwise. */
    @Composable
    fun flashModifier(on: Boolean): Modifier {
        val c = OutlawTheme.colors
        val reduce = com.jarves.mh.ui.motion.LocalReducedMotion.current
        val target = if (on) c.accent.copy(alpha = 0.14f) else Color.Transparent
        val tint = if (reduce) target else androidx.compose.animation.animateColorAsState(target, label = "quote-flash").value
        return if (tint.alpha == 0f) Modifier else Modifier.background(tint, RoundedCornerShape(16.dp)).testTag(QUOTE_FLASH_TAG)
    }

    /** (quote, body): the quote of a reply, else null and the whole text. */
    fun parse(text: String): Pair<String?, String> {
        if (!text.startsWith("> ")) return null to text
        val end = text.indexOf("\n\n")
        if (end < 0) return null to text
        val quote = text.substring(2, end).trim()
        return if (quote.isEmpty()) null to text else quote to text.substring(end + 2)
    }

    /** Messages one can answer: the person's own and the agent's words (not system lines, cards or empty steps). */
    fun canReply(m: ChatMessage): Boolean =
        !m.auto && !m.welcome && m.verify == null && m.changes == null && m.contextSummary == null && m.text.isNotBlank()
}

internal const val REPLY_STRIP_TAG = "o11-reply-strip"
internal const val REPLY_STRIP_CLOSE_TAG = "o11-reply-strip-close"

/**
 * Swipe toward the end (left → right; right → left in RTL) past 64 dp to answer the message; the row follows the finger up
 * to 96 dp and springs back. TalkBack: the « Répondre » action on the message.
 */
fun Modifier.swipeToReply(onReply: () -> Unit): Modifier = composed {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val trigger = with(density) { 64.dp.toPx() }
    val max = with(density) { 96.dp.toPx() }
    val view = LocalView.current
    val reply by rememberUpdatedState(onReply)
    var offset by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    val label = stringResource(R.string.o11_reply)
    this
        .semantics { customActions = listOf(CustomAccessibilityAction(label) { reply(); true }) }
        .pointerInput(rtl) {
            // 0.2.7 (Guest's Nov 9 capture: his bubbles pushed past the right edge): a drag cut short by the list's scroll,
            // a recomposition or the item leaving the screen cancels this coroutine without onDragCancel — the bubble then
            // stayed translated. Whatever ends the gesture, the bubble returns to its place.
            try { detectHorizontalDragGestures(
                onDragEnd = {
                    if (armed) reply()
                    offset = 0f
                    armed = false
                },
                onDragCancel = { offset = 0f; armed = false },
            ) { change, drag ->
                val next = (offset + if (rtl) -drag else drag).coerceIn(0f, max)
                if (next != offset) {
                    change.consume()
                    offset = next
                }
                val now = offset >= trigger
                if (now && !armed) view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                armed = now
            } } finally { offset = 0f; armed = false }
        }
        .graphicsLayer { translationX = if (rtl) -offset else offset }
}

/**
 * 0.2.2 K (Guest: « c'est exactement le même que WhatsApp, change »; the root's pick from the research: Grok's pattern).
 * Inside the top of the composer: a rounded grey chip (12 dp) — ↪, the quoted words on one grey line, ✕ at the end. No
 * coloured stripe, no sender name.
 */
@Composable
internal fun ReplyStrip(snippet: String, fromPerson: Boolean, onClose: () -> Unit) {
    val c = OutlawTheme.colors
    val short = if (snippet.length > ReplyQuote.CHIP_MAX) snippet.take(ReplyQuote.CHIP_MAX - 1).trimEnd() + "…" else snippet
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.surfaceOverlay)
            .padding(start = 12.dp)
            .testTag(REPLY_STRIP_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Reply, null, tint = c.textSecondary, modifier = Modifier.size(16.dp).graphicsLayer { scaleX = -1f })
        Spacer(Modifier.width(8.dp))
        Text(
            short, style = OutlawTheme.type.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { contentDescription = "↪ $short" },
        )
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp).testTag(REPLY_STRIP_CLOSE_TAG)) {
            Icon(OutlawIcons.Close, stringResource(R.string.o11_reply_cancel), tint = c.textTertiary, modifier = Modifier.size(16.dp))
        }
    }
}

/** 0.2.2 K: in the sent bubble, a subtle grey « ↪ excerpt… » line above the message (no box, no bar). */
@Composable
internal fun BubbleQuote(quote: String, ink: Color, fromId: String? = null) {
    val short = PlainPreview.line(quote, ReplyQuote.CHIP_MAX)
    val jump = LocalQuoteJump.current
    val label = stringResource(R.string.v022b2_quote_jump)
    Row(
        Modifier
            .padding(bottom = 2.dp)
            // 0.2.2 B2 (Grok): the line is a 48 dp target that scrolls to the quoted message.
            .then(
                if (jump != null && fromId != null) Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = label) { jump(quote, fromId) }.testTag(QUOTE_JUMP_TAG)
                else Modifier,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Reply, null, tint = ink.copy(alpha = 0.6f), modifier = Modifier.size(13.dp).graphicsLayer { scaleX = -1f })
        Spacer(Modifier.width(4.dp))
        Text(short, style = OutlawTheme.type.bodySmall, color = ink.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 0.2.2 B2: the chat list's « go to the quoted message » (quote, id of the bubble that quotes it); null outside a chat list. */
internal val LocalQuoteJump = androidx.compose.runtime.staticCompositionLocalOf<((String, String) -> Unit)?> { null }
internal const val QUOTE_JUMP_TAG = "v022b2-quote-jump"
internal const val QUOTE_FLASH_TAG = "v022b2-quote-flash"
