package com.jarves.mh.ui.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 0.1.1 (Guest's phone test, 31 Oct, « ça prend trop de place, regarde par exemple WhatsApp »): the chat's message
 * density, WhatsApp as the reference. Text sizes are sp, so the phone's own font scale still applies.
 */
object ChatDensity {
    /** Message body (answers, the person's bubble, lists, quotes, tables). */
    val body = 15.sp
    val bodyLine = 20.sp
    /** A « # » title and the other Markdown headings: semibold, at most 2 sp above the body. */
    val headingH1 = 17.sp
    val headingH1Line = 22.sp
    val heading = 16.sp
    val headingLine = 21.sp
    /** The model's thinking, under its fold. */
    val thinking = 14.sp
    val thinkingLine = 19.sp
    /** Code blocks and inline code. */
    val code = 12.sp
    val codeLine = 17.sp
    /** « A travaillé 3 s » and the work row's headline. */
    val meta = 12.sp
    val metaLine = 16.sp
    /** Space between two Markdown blocks (paragraphs, list items, headings). */
    val blockGap = 6.dp
    /** Inside a bubble. */
    val bubblePadH = 12.dp
    val bubblePadV = 8.dp
    /** 0.2.0 F1: an agent's chat breathes a little more (10 × 14 dp, still WhatsApp-compact; the backlog's 12 × 16 was too airy). */
    val agentBubblePadH = 14.dp
    val agentBubblePadV = 10.dp
    /** The chat list's side margins. Design loop r6 (judges r5 + r6b: prose at 10 dp, the header at 14, cards at 10, the
     *  composer at 16 — five margins on one screen; ChatGPT / Claude / M3 compact: 16): 16 dp, the composer's. */
    val listGutter = 16.dp
    /** One nesting level of a list. */
    val listIndent = 12.dp
}

/** The message body style: the theme's body face (and its RTL tracking) at [ChatDensity.body]. */
@Composable
fun chatBodyStyle(): TextStyle =
    MaterialTheme.typography.bodyLarge.forMessage().copy(fontSize = ChatDensity.body, lineHeight = ChatDensity.bodyLine)

/** A Markdown heading: semibold, [level] 1 one step above the others. */
@Composable
fun chatHeadingStyle(level: Int): TextStyle = chatBodyStyle().copy(
    fontSize = if (level == 1) ChatDensity.headingH1 else ChatDensity.heading,
    lineHeight = if (level == 1) ChatDensity.headingH1Line else ChatDensity.headingLine,
    fontWeight = FontWeight.SemiBold,
)
