package com.jarves.mh.ui

import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import com.jarves.mh.ui.obsidian.obsidianPress
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.heading
import com.jarves.mh.ui.obsidian.glassBackdrop
import com.jarves.mh.ui.obsidian.obsidianGlass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import com.jarves.mh.ui.agents.arrivalPop
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.motion.Beta2Motion
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.theme.OutlawTheme

const val CHAT_TYPING_ROW_TAG = "v2b2-chat-typing"
const val CHAT_USER_BUBBLE_TAG = "v2b2-chat-user-bubble"

/**
 * 2.0.0-beta2 chat polish (Guest's refs Oct 25: iMessage, Dot, Duet, Muse, Grok Bot) — pure helpers, so they are unit-tested
 * without a screen.
 */
object ChatPolish {
    /**
     * 0.2.0 F4: the person's message the agent has taken — the last one they typed, once the turn it opened has started
     * (the agent answered, or it is running). Null otherwise: one mark at most, never on older messages.
     */
    fun seenMarkId(messages: List<com.jarves.mh.model.ChatMessage>, running: Boolean): String? {
        val i = messages.indexOfLast { it.fromUser && !it.auto }
        if (i < 0) return null
        val answered = (i + 1 until messages.size).any { !messages[it].fromUser && !messages[it].welcome }
        return if (answered || running) messages[i].id else null
    }

    /** What the agent is doing, as the verb of the status chip (« Jules vérifie… »). */
    enum class Verb { THINKS, READS, WRITES, RUNS, SEARCHES, CHECKS, WORKS }

    fun verbOf(latest: ActivityItem?, thinking: Boolean): Verb {
        if (thinking || latest == null || latest.kind == ActivityKind.THINK) return Verb.THINKS
        val tool = latest.tool?.lowercase().orEmpty()
        val detail = latest.detail.lowercase()
        return when {
            tool == "bash" && (detail.contains("test") || detail.contains("lint") || detail.contains("check")) -> Verb.CHECKS
            tool == "read" || tool == "list files" -> Verb.READS
            tool in setOf("write", "edit", "multiedit", "notebookedit") -> Verb.WRITES
            tool == "bash" -> Verb.RUNS
            tool in setOf("search", "grep", "glob", "websearch", "webfetch") -> Verb.SEARCHES
            else -> Verb.WORKS
        }
    }

    /** The « N nouveaux messages » pill: messages that landed since the reader scrolled away (never negative). */
    fun newSince(baseline: Int?, now: Int): Int = if (baseline == null) 0 else (now - baseline).coerceAtLeast(0)

    /** Which ONE live indicator the Fil shows during a turn (2.2 « pro », critic R2 S2): never two stacked dot clusters. */
    enum class LiveIndicator { NONE, TYPING, WORK }

    /**
     * While nothing is written, no step has started and the agent is not thinking: the typing dots alone. Once a step or
     * a thought shows, the work row (its own dots, verb and timer) is the single indicator. A finished turn keeps its
     * work row (no dots).
     */
    fun liveIndicator(isRunning: Boolean, answerBlank: Boolean, steps: Int, thinking: Boolean): LiveIndicator = when {
        isRunning && answerBlank && steps == 0 && !thinking -> LiveIndicator.TYPING
        isRunning || steps > 0 -> LiveIndicator.WORK
        else -> LiveIndicator.NONE
    }

    /**
     * The paragraph direction Android resolves for [text] (first strong character, as TextDirection.Content does):
     * true for Arabic / Hebrew, false for Latin, [fallbackRtl] when the text has no strong character (digits, code).
     * Markdown markers and code spans are skipped so « `CartStore.kt` : … » resolves on its prose (critic R3 N1).
     */
    fun paragraphIsRtl(text: String, fallbackRtl: Boolean): Boolean {
        var inCode = false
        for (ch in text) {
            if (ch == '`') { inCode = !inCode; continue }
            if (inCode) continue
            when (Character.getDirectionality(ch)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
                else -> Unit
            }
        }
        return fallbackRtl
    }

    /**
     * Where a command may break (2.2.0-beta2, critic R4 S2 + N1). The line breaker gets one opportunity at each space and
     * a zero-width space after a path or option separator (/ : . = -) inside a token, so « :app:testOnlineDebugUnitTest »
     * moves whole to the next line instead of being cut mid-word. A leading run of separators (« ./ », « -- », « ../ »)
     * never breaks from its word. Only a run longer than [lineChars] (it cannot fit a line anyway) gets a break at every
     * grapheme boundary, and even then never inside a grapheme (emoji, flags, ZWJ sequences, NFD accents), never next to
     * a joiner, a variation selector or a combining mark, and never between two right-to-left letters (U+200B would break
     * Arabic joining). [max] bounds the work for a huge command (only a few lines are ever shown; the end is cut with « … »).
     */
    fun terminalWrap(command: String, max: Int = 600, lineChars: Int = 40): String {
        val chars = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
        chars.setText(command)
        // Grapheme boundaries of the kept prefix (never cut a surrogate pair or a cluster at [max]).
        val bounds = ArrayList<Int>()
        var b = chars.first()
        while (b != java.text.BreakIterator.DONE && b <= max) { bounds += b; b = chars.next() }
        val s = command.substring(0, bounds.last())
        val out = StringBuilder(s.length + s.length / 4)
        // Token by token (whitespace kept as is).
        var i = 0
        while (i < s.length) {
            if (s[i].isWhitespace()) { out.append(s[i]); i++; continue }
            var end = i
            while (end < s.length && !s[end].isWhitespace()) end++
            appendToken(out, s, i, end, bounds, lineChars)
            i = end
        }
        return out.toString()
    }

    private const val SEPARATORS = "/:.=-"

    private fun appendToken(out: StringBuilder, s: String, start: Int, end: Int, bounds: List<Int>, lineChars: Int) {
        // Split points after a separator, once the token has had a non-separator (« ./gradlew » stays whole).
        val cuts = ArrayList<Int>()
        var seenWord = false
        for (k in start until end) {
            val ch = s[k]
            if (ch in SEPARATORS) {
                val next = if (k + 1 < end) s[k + 1] else null
                if (seenWord && next != null && next !in SEPARATORS && safeBreak(s, k + 1)) cuts += k + 1
            } else seenWord = true
        }
        var from = start
        for (cut in cuts + end) {
            appendRun(out, s, from, cut, bounds, lineChars)
            if (cut != end) out.append('\u200B')
            from = cut
        }
    }

    /** A run between two opportunities: whole when it fits a line, else broken at safe grapheme boundaries. */
    private fun appendRun(out: StringBuilder, s: String, start: Int, end: Int, bounds: List<Int>, lineChars: Int) {
        val clusters = bounds.count { it in (start + 1) until end } + 1
        if (clusters <= lineChars) { out.append(s, start, end); return }
        var from = start
        for (bound in bounds) {
            if (bound <= start || bound >= end) continue
            if (!safeBreak(s, bound)) continue
            out.append(s, from, bound).append('\u200B')
            from = bound
        }
        out.append(s, from, end)
    }

    /** May U+200B sit at [at] (between s[at-1] and s[at])? Not next to ZWJ / VS / combining marks, not inside RTL script. */
    internal fun safeBreak(s: String, at: Int): Boolean {
        if (at <= 0 || at >= s.length) return false
        val before = s.codePointBefore(at)
        val after = s.codePointAt(at)
        fun glue(cp: Int) = cp == 0x200D || cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F ||
            Character.getType(cp).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() || it == Character.ENCLOSING_MARK.toInt() }
        if (glue(before) || glue(after)) return false
        // A flag is two regional indicators (an older BreakIterator, as the JVM's, may not pair them).
        if (before in 0x1F1E6..0x1F1FF && after in 0x1F1E6..0x1F1FF) return false
        fun rtl(cp: Int) = Character.getDirectionality(cp).let { it == Character.DIRECTIONALITY_RIGHT_TO_LEFT || it == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC }
        return !(rtl(before) && rtl(after))
    }

    /** An agent bubble may wrap its text's own width: plain prose and lists only (no code fence, table, image or card). */
    fun bubbleCanHug(markdown: String): Boolean =
        !markdown.contains("```") && !markdown.contains("![") && markdown.lineSequence().none { it.trimStart().startsWith("|") }

    /** Which side of an agent's chat a row sits on (2.2.0-beta2 bubbles); null = a card or divider, its own group. */
    enum class Side { AGENT, PERSON }

    /**
     * The space above row [index] in an agent's chat: the list's 4 dp gap between bubbles of one side, plus 8 dp when the
     * side changes (12 dp between sides, Guest 09:47Z). A card (null side) is set apart like a change of side.
     */
    fun extraGapAbove(sides: List<Side?>, index: Int): Boolean {
        if (index <= 0 || index > sides.size) return false
        val here = sides.getOrNull(index)
        val before = sides[index - 1]
        return here == null || before == null || here != before
    }
}

/** 2.2.0-beta2: the action row under an assistant answer (copy, retry, read aloud). */
const val ASSISTANT_ACTIONS_TAG = "v22-assistant-actions"

/** Three dots breathing one after the other, on the page where the agent's answer will appear (2.2: no bubble, no tail). Still under reduced motion. */
@Composable
fun TypingDots(modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val phase = if (reduced) 0f else rememberInfiniteTransition(label = "typing-dots").animateFloat(0f, 1f, Beta2Motion.typingDots(), label = "typing").value
    Row(
        modifier
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { i ->
            val a = if (reduced) 0.7f else Beta2Motion.typingDotAlpha(phase, i)
            Box(Modifier.size(7.dp).alpha(a).clip(CircleShape).background(c.textSecondary))
        }
    }
}

/** The typing dots alone, where the agent's answer will appear (2.2: no bubble, no label: the agent header carries the verb). */
@Composable
fun ChatTypingRow(modifier: Modifier = Modifier) {
    val typing = stringResource(R.string.b2chat_typing)
    Row(
        modifier.testTag(CHAT_TYPING_ROW_TAG).semantics { contentDescription = typing },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TypingDots()
    }
}

const val AGENT_CHAT_HEADER_TAG = "v2b2-agent-chat-header"
/** The agent's answer in a named agent's chat: its bubble since 2.2.0-beta2 (Guest 2026-10-26 09:47Z). */
const val AGENT_ANSWER_TAG = "v2b2-agent-bubble"


/** beta2 gauntlet design M4: the agent header's name keeps clear of the two buttons' 48 dp touch targets on each side. */
internal val AGENT_HEADER_SIDE_CLEARANCE = 56.dp
internal const val AGENT_HEADER_NAME_TAG = "agent_header_name"
/** 2.2.0-beta2 (critic R3 N3): the agent header's space under its last line, down to the hairline. */
internal val AGENT_HEADER_BOTTOM_GAP = 12.dp
internal const val AGENT_HEADER_BACK_TAG = "agent_header_back"

/** The name in the header's status chip: whole up to 16 characters, else its first word (at most 16 characters). */
internal fun chipName(name: String): String =
    if (name.length <= 16) name else name.trim().substringBefore(' ').take(16)

/**
 * 2.2 agent chat bar, redrawn in 0.1.3 like Dot (Guest 2026-11-01 09:52 « fais comme pour Dot », 10:35 « mascotte plus
 * grande »): ‹ on the start side and the computer on the end side, each in a 40 dp white circle with a hairline (48 dp
 * targets), level with the mascot; in the middle the agent's mascot, big (64 dp, no circle behind it), and under it a small
 * white label with a hairline that overlaps the mascot's foot by 6 dp — the agent's name at rest, what it is doing while it
 * works (« en train d'écrire… », « attend ta réponse »), then the name again. No grey pill, no chevron. A tap on the mascot or
 * the label opens the agent's page, a long press the chat's menu; with [AgentHeaderActions.readOnly] (an archived agent)
 * they open nothing and the computer button is absent.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AgentChatHeader(
    agent: com.jarves.mh.outlaw.agents.PersonalAgent,
    running: Boolean,
    verb: ChatPolish.Verb,
    onBack: () -> Unit,
    /** 0.2.2: the real current step for the pill ([com.jarves.mh.ui.v022.LiveStatus.of]); null = thinking while running. */
    step: com.jarves.mh.ui.v022.LiveStatus.Step? = null,
    backLabel: String,
    onName: () -> Unit,
    modifier: Modifier = Modifier,
    nameMenu: @Composable () -> Unit = {},
    actions: AgentHeaderActions = AgentHeaderActions(),
    /** 0.1.1 (WhatsApp): an approval or a question waits for the person — the label reads « attend ta réponse ». */
    waiting: Boolean = false,
) {
    // 2.2.0-beta2 (critic R3 N3): 12 dp under the label down to the header's edge, the same as the Fil's first gap.
    // Design loop r7 (judges r6 + r6b: the room's first bubble slid under the label, cut, with no veil): the header stands
    // on the page's own colour and fades out over its last 12 dp, so the thread scrolls away under a soft edge.
    val pageBg = OutlawTheme.colors.background
    Box(
        modifier.fillMaxWidth()
            // Design loop r14 (judges r13 + r13b: a bubble or « 2 réponses » under the label): the main chat's one top edge —
            // the page colour, opaque to its edge (no 12 dp fade), the hairline once the thread runs under it.
            .background(pageBg)
            .testTag(AGENT_HEADER_VEIL_TAG)
            .padding(start = AGENT_HEADER_EDGE, end = AGENT_HEADER_EDGE, top = 4.dp, bottom = AGENT_HEADER_BOTTOM_GAP),
    ) {
        HeaderCircleButton(
            com.jarves.mh.ui.design.OutlawIcons.ChevronLeft, backLabel, onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(top = AGENT_HEADER_ICON_TOP).testTag(AGENT_HEADER_BACK_TAG),
        )
        androidx.compose.foundation.layout.Column(
            Modifier
                .align(Alignment.TopCenter)
                // beta2 gauntlet design M4: clear of the ‹ and computer buttons on both sides (48 dp targets + 8 dp).
                .padding(horizontal = AGENT_HEADER_SIDE_CLEARANCE)
                .testTag(com.jarves.mh.ui.obsidian.HEADER_TAG),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val pageLabel = stringResource(R.string.v020_open_page, agent.name)
            val chatMenuLabel = stringResource(R.string.obs_project_menu)
            val openPage = actions.onOpenPage
            // The mascot and its label are one tap target (≥ 48 dp): a tap opens the agent's page, a long press the chat's menu.
            androidx.compose.foundation.layout.Column(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .then(
                        if (actions.readOnly) Modifier else Modifier.combinedClickable(
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClickLabel = if (openPage != null) pageLabel else chatMenuLabel,
                            onLongClickLabel = if (openPage != null) chatMenuLabel else null,
                            onLongClick = if (openPage != null) onName else null,
                            onClick = openPage ?: onName,
                        ),
                    )
                    .heightIn(min = com.jarves.mh.ui.obsidian.MIN_TOUCH)
                    .widthIn(min = com.jarves.mh.ui.obsidian.MIN_TOUCH)
                    .padding(start = 4.dp, end = 4.dp, top = AGENT_HEADER_MASCOT_TOP)
                    .semantics { heading() }
                    .testTag(AGENT_HEADER_NAME_PILL_TAG),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.testTag(AGENT_HEADER_AVATAR_TAG)) {
                    // VIDEO_UX_NOTES §11 rule 9 + Guest 11:11Z: the header mascot floats 2 dp over 2.4 s while it works,
                    // wears the face of what it does, and hops once when the work ends; all still under reduced motion.
                    val reduced = LocalReducedMotion.current
                    var finishedAt by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
                    var wasRunning by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(running) }
                    val hop = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
                    androidx.compose.runtime.LaunchedEffect(running) {
                        val before = if (wasRunning) com.jarves.mh.ui.agents.AgentMotion.State.WORKING else com.jarves.mh.ui.agents.AgentMotion.State.IDLE
                        wasRunning = running
                        if (!running && before == com.jarves.mh.ui.agents.AgentMotion.State.WORKING) {
                            finishedAt = System.currentTimeMillis()
                            if (com.jarves.mh.ui.agents.AgentMotion.hops(before, com.jarves.mh.ui.agents.AgentMotion.State.DONE, reduced)) {
                                val half = com.jarves.mh.ui.agents.AgentMotion.HOP_MS / 2
                                hop.animateTo(1f, com.jarves.mh.ui.motion.AgentSpecs.enter(half))
                                hop.animateTo(0f, com.jarves.mh.ui.motion.AgentSpecs.settle(half))
                            }
                            kotlinx.coroutines.delay(com.jarves.mh.ui.agents.AgentMotion.DONE_HOLD_MS)
                            finishedAt = 0L
                        }
                    }
                    val state = com.jarves.mh.ui.agents.AgentMotion.stateOf(running = running, justFinished = finishedAt != 0L)
                    // Critic B1 R1 S7: the float and the hop are read inside graphicsLayer (draw phase), so the
                    // header does not recompose 60 times a second while the agent works.
                    val float: androidx.compose.runtime.State<Float>? = if (com.jarves.mh.ui.agents.AgentMotion.floats(state, reduced)) {
                        val t = rememberInfiniteTransition(label = "agent-float")
                        t.animateFloat(
                            0f, 1f,
                            androidx.compose.animation.core.infiniteRepeatable(
                                com.jarves.mh.ui.motion.AgentSpecs.enter(com.jarves.mh.ui.agents.AgentMotion.FLOAT_PERIOD_MS / 2),
                                androidx.compose.animation.core.RepeatMode.Reverse,
                            ),
                            label = "agent-float-y",
                        )
                    } else null
                    com.jarves.mh.ui.myagents.AgentAvatar(
                        agent, AGENT_HEADER_MASCOT,
                        // 0.2.0: another agent in the header turns round once and pops in.
                        androidx.compose.ui.Modifier.arrivalPop(agent.id).graphicsLayer {
                            val f = float?.value ?: 0f
                            translationY = -(f * com.jarves.mh.ui.agents.AgentMotion.FLOAT_DP + hop.value * com.jarves.mh.ui.agents.AgentMotion.HOP_DP).dp.toPx()
                        },
                        running = running,
                        state = state,
                    )
                }
                // 0.1.1 + 0.1.3 (Dot / Muse): the label says the name at rest, what the agent does while it works or waits
                // (« en train d'écrire… », « attend ta réponse »), then the name again; a new text crossfades in with a slight
                // rise (150 ms), instant under reduced motion. TalkBack hears what it does (« Jules vérifie… »).
                // Design critic B1 R3 S3: the name is isolated (FSI…PDI), so in Arabic the verb sets the line's direction.
                // A caller that only knows the verb still gets the matching step (never a stale « réfléchit… » beside a command).
                val liveStep = step ?: when (verb) {
                    ChatPolish.Verb.READS -> com.jarves.mh.ui.v022.LiveStatus.Step.READS_MANY
                    ChatPolish.Verb.WRITES -> com.jarves.mh.ui.v022.LiveStatus.Step.EDITS
                    ChatPolish.Verb.RUNS -> com.jarves.mh.ui.v022.LiveStatus.Step.RUNS
                    ChatPolish.Verb.SEARCHES -> com.jarves.mh.ui.v022.LiveStatus.Step.SEARCHES
                    ChatPolish.Verb.CHECKS -> com.jarves.mh.ui.v022.LiveStatus.Step.TESTS
                    else -> com.jarves.mh.ui.v022.LiveStatus.Step.THINKS
                }
                val activity = headerActivity(running = running, waiting = waiting, step = liveStep)
                val spokenStatus = if (activity == null) null else if (running && !waiting) stringResource(R.string.b2chat_status, "\u2068${chipName(agent.name)}\u2069", activity) else com.jarves.mh.ui.design.joinParts("\u2068${agent.name}\u2069", activity)
                // Design loop r3 (judges r1 + r2, top flaw; Grok Bot / Buzz): the label always says who this is — « Jules ·
                // lance les tests… » while it works or waits (0.1.3's live verb kept), the name alone at rest.
                val named = activity?.let { com.jarves.mh.ui.design.joinParts("\u2068${agent.name}\u2069", it) }
                HeaderLabel(named, agent.name, spokenStatus, amber = waiting)
            }
            nameMenu()
        }
        val onComputer = actions.onComputer
        if (onComputer != null) HeaderCircleButton(
            com.jarves.mh.ui.design.OutlawIcons.Monitor,
            stringResource(R.string.f22h_computer_label),
            onComputer,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = AGENT_HEADER_ICON_TOP).testTag(AGENT_CHAT_HEADER_TAG),
        )
    }
}

/** 0.1.1 groups: the group header's name pill and its member avatars. */
const val GROUP_HEADER_TAG = "o11f-group-header"
const val GROUP_HEADER_MEMBERS_TAG = "o11f-group-header-members"
/** 0.1.3: the group name under its stacked faces. */
const val GROUP_HEADER_NAME_TAG = "o013-group-header-name"

/** 0.1.3 (Dot): the small white label under the mascot (the name, or what the agent does). */
const val AGENT_HEADER_LABEL_TAG = "o013-header-label"

/**
 * 0.1.1 groups (Guest 31 Oct, WhatsApp group), redrawn in 0.1.3 like Dot: ‹ in its white circle on the start side; in the
 * middle the members' faces stacked, and under them the group's name in the same white label as an agent's (the status
 * words while someone writes or waits for the person). A tap on the faces or the name opens the group's page.
 */
@Composable
fun GroupChatHeader(
    group: com.jarves.mh.ui.myagents.ChatGroupUi,
    running: Boolean,
    waiting: Boolean,
    onBack: () -> Unit,
    backLabel: String,
    onOpenPage: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** 0.2.5 Buzz C: opens the room's shared canvas (top end). */
    onCanvas: (() -> Unit)? = null,
) {
    // Design loop r7 (judges r6 + r6b: the room's first bubble slid under the label, cut, with no veil): the header stands
    // on the page's own colour and fades out over its last 12 dp, so the thread scrolls away under a soft edge.
    val pageBg = OutlawTheme.colors.background
    Box(
        modifier.fillMaxWidth()
            // Design loop r14 (judges r13 + r13b: a bubble or « 2 réponses » under the label): the main chat's one top edge —
            // the page colour, opaque to its edge (no 12 dp fade), the hairline once the thread runs under it.
            .background(pageBg)
            .testTag(AGENT_HEADER_VEIL_TAG)
            .padding(start = AGENT_HEADER_EDGE, end = AGENT_HEADER_EDGE, top = 4.dp, bottom = AGENT_HEADER_BOTTOM_GAP),
    ) {
        HeaderCircleButton(
            com.jarves.mh.ui.design.OutlawIcons.ChevronLeft, backLabel, onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(top = AGENT_HEADER_ICON_TOP).testTag(AGENT_HEADER_BACK_TAG),
        )
        if (onCanvas != null) HeaderCircleButton(
            com.jarves.mh.ui.design.OutlawIcons.Pin, androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.v025_canvas_open), onCanvas,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = AGENT_HEADER_ICON_TOP).testTag(com.jarves.mh.ui.buzz.CANVAS_HEADER_TAG),
        )
        androidx.compose.foundation.layout.Column(
            Modifier.align(Alignment.TopCenter).padding(horizontal = AGENT_HEADER_SIDE_CLEARANCE).testTag(com.jarves.mh.ui.obsidian.HEADER_TAG),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val members = com.jarves.mh.outlaw.agents.GroupThread.names(group.members)
            androidx.compose.foundation.layout.Column(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .then(if (onOpenPage != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpenPage) else Modifier)
                    .heightIn(min = com.jarves.mh.ui.obsidian.MIN_TOUCH)
                    .widthIn(min = com.jarves.mh.ui.obsidian.MIN_TOUCH)
                    .padding(start = 4.dp, end = 4.dp, top = AGENT_HEADER_MASCOT_TOP + (AGENT_HEADER_MASCOT - GROUP_HEADER_FACE) / 2)
                    .semantics { heading() }
                    .testTag(GROUP_HEADER_TAG),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // TalkBack still hears who is in the group (« Jules, Mariner, Opal »), the line the faces replace.
                GroupAvatars(group.members, GROUP_HEADER_FACE, Modifier.padding(bottom = (AGENT_HEADER_MASCOT - GROUP_HEADER_FACE) / 2).semantics { contentDescription = members }.testTag(GROUP_HEADER_MEMBERS_TAG))
                val activity = headerActivity(running = running, waiting = waiting)
                // Design loop r3 (judges r1 + r2, Buzz / Slack): a room always says its name — « Voyage · attend ta réponse »
                // while it waits on the person, the name alone otherwise.
                val named = activity?.let { com.jarves.mh.ui.design.joinParts("\u2068${group.group.name}\u2069", it) }
                HeaderLabel(named, group.group.name, named, nameTag = GROUP_HEADER_NAME_TAG, amber = waiting)
            }
        }
    }
}

/**
 * 0.1.3 (Dot / Muse): the small label under the mascot — white (dark surface in dark) with a 1 dp hairline, overlapping the
 * mascot's foot by [AGENT_HEADER_LABEL_OVERLAP]. It shows [activity] while there is one, else [name].
 */
@Composable
private fun HeaderLabel(activity: String?, name: String, spoken: String?, nameTag: String = AGENT_HEADER_NAME_TAG, amber: Boolean = false) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(50)
    val statusMs = com.jarves.mh.ui.agents.AgentMotion.statusMs(LocalReducedMotion.current)
    Box(
        Modifier
            .overlapUp(AGENT_HEADER_LABEL_OVERLAP)
            .testTag(AGENT_HEADER_LABEL_TAG)
            .clip(shape)
            .background(headerLabelFill())
            .border(AGENT_HEADER_HAIRLINE, headerHairline(), shape)
            .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }
            .padding(horizontal = 12.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.animation.AnimatedContent(
            targetState = activity,
            transitionSpec = {
                (androidx.compose.animation.fadeIn(com.jarves.mh.ui.motion.AgentSpecs.fade(statusMs)) +
                    androidx.compose.animation.slideInVertically(com.jarves.mh.ui.motion.AgentSpecs.fade(statusMs)) { if (statusMs == 0) 0 else it / 3 }) togetherWith
                    androidx.compose.animation.fadeOut(com.jarves.mh.ui.motion.AgentSpecs.fade(statusMs)) using
                    androidx.compose.animation.SizeTransform(clip = false)
            },
            label = "agent-status",
        ) { now ->
            if (now == null) {
                Text(
                    name,
                    style = AGENT_HEADER_NAME_STYLE,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.testTag(nameTag),
                )
            } else {
                // Design loop r3 (judge r2's top flaw, Grok Bot / Buzz): who this is, then what it does — the name on its own line
                // in page ink (15 sp semi-bold), the activity under it in 12 sp, whole (one line each, never « vérifie que tout ma… »).
                val head = "\u2068$name\u2069"
                if (now.startsWith(head)) {
                    androidx.compose.foundation.layout.Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.semantics(mergeDescendants = true) { if (spoken != null) contentDescription = spoken },
                    ) {
                        Text(
                            name, style = AGENT_HEADER_NAME_STYLE, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.testTag(nameTag),
                        )
                        Text(
                            now.removePrefix(head).removePrefix(com.jarves.mh.ui.design.joinSeparator()),
                            style = AGENT_HEADER_NAME_STYLE.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.W500, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                            color = if (amber) com.jarves.mh.ui.v022.LiveStatus.color(com.jarves.mh.ui.v022.LiveStatus.Step.WAITS) else c.textSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.testTag(AGENT_HEADER_STATUS_TAG),
                        )
                    }
                    return@AnimatedContent
                }
                val label = androidx.compose.ui.text.AnnotatedString(now)
                Text(
                    label,
                    // Design critic B1 R1 S1: the status keeps the direction of its own words in an RTL layout.
                    style = AGENT_HEADER_NAME_STYLE.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W500, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                    color = if (amber) com.jarves.mh.ui.v022.LiveStatus.color(com.jarves.mh.ui.v022.LiveStatus.Step.WAITS) else c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.testTag(AGENT_HEADER_STATUS_TAG).semantics { if (spoken != null) contentDescription = spoken },
                )
            }
        }
    }
}

/** 0.1.3 (Dot): the label and the header's circles are white in light, the dark surface in dark. */
@Composable
internal fun headerChromeFill(): androidx.compose.ui.graphics.Color {
    val c = OutlawTheme.colors
    // 0.2.0 G1 (Muse dark): the header's round buttons are #2A2A2A on the black page.
    return if (c.background.luminance() > 0.5f) androidx.compose.ui.graphics.Color.White else com.jarves.mh.ui.theme.AgentDark.ROUND_BUTTON
}

/** 0.2.0 G1 (Muse dark): the label under the mascot — white in light, #181818 in dark. */
@Composable
internal fun headerLabelFill(): androidx.compose.ui.graphics.Color {
    val c = OutlawTheme.colors
    return if (c.background.luminance() > 0.5f) androidx.compose.ui.graphics.Color.White else com.jarves.mh.ui.theme.AgentDark.LABEL
}

/** 0.1.3 (Dot): the label's and circles' 1 dp hairline — the light border, the stronger one in dark (still visible on the surface). */
@Composable
internal fun headerHairline(): androidx.compose.ui.graphics.Color {
    val c = OutlawTheme.colors
    return if (c.background.luminance() > 0.5f) c.border else c.borderStrong
}

/** Lays the label out [by] higher than its slot, so it overlaps what is above it and takes [by] less height. */
private fun Modifier.overlapUp(by: androidx.compose.ui.unit.Dp): Modifier = this.layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = by.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) { placeable.place(0, -shift) }
}

/**
 * 0.1.3 (Dot): a header button — the Lucide glyph in a 40 dp white circle (dark surface in dark) with a 1 dp hairline, no
 * shadow, inside a 48 dp touch target. The ‹ glyph mirrors in RTL.
 */
@Composable
internal fun HeaderCircleButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Box(
        modifier
            .size(com.jarves.mh.ui.obsidian.MIN_TOUCH)
            .obsidianPress(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(AGENT_HEADER_CIRCLE)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(headerChromeFill())
                .border(AGENT_HEADER_HAIRLINE, headerHairline(), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) { androidx.compose.material3.Icon(icon, null, Modifier.size(20.dp), tint = c.textPrimary) }
    }
}

/** 0.1.1 + 0.1.3: what the header's label says instead of the name — waiting wins over writing; nothing at rest. */
@Composable
internal fun headerActivity(running: Boolean, waiting: Boolean, step: com.jarves.mh.ui.v022.LiveStatus.Step? = null): String? = when {
    waiting -> stringResource(R.string.v022_live_waits)
    // 0.2.2: the real current step (« recherche… », « lit des fichiers… »), never always « en train d'écrire… ».
    running -> stringResource(com.jarves.mh.ui.v022.LiveStatus.label(step ?: com.jarves.mh.ui.v022.LiveStatus.Step.THINKS))
    else -> null
}

/** 0.1.3 (Dot): the header's mascot is big, 64 dp, no circle behind it; the group's faces 52 dp each. */
internal val AGENT_HEADER_MASCOT = 64.dp
internal val GROUP_HEADER_FACE = 52.dp
/** 0.1.3: the mascot's top inside the header; the ‹ / computer circles (48 dp targets) centre on it. */
internal val AGENT_HEADER_MASCOT_TOP = 2.dp
// Design loop r15 (judge r14: header circles at 8 dp in the main chat and the list, 17.5 dp here): ONE top edge — the 48 dp
// targets start at the header's top, so the 40 dp circles sit at 8 dp like every other screen's.
internal val AGENT_HEADER_ICON_TOP = 0.dp
/** Design loop r10 (judges r9 + r9b: discs at 12 dp beside a 16 dp thread): 12 dp to the 48 dp target, so the 40 dp disc's edge
 * sits on the thread's 16 dp gutter. */
internal val AGENT_HEADER_EDGE = 12.dp
/** 0.1.3 (Dot): the header's white circles, the label's overlap on the mascot, their hairline. */
internal val AGENT_HEADER_CIRCLE = 40.dp
internal val AGENT_HEADER_LABEL_OVERLAP = 6.dp
internal val AGENT_HEADER_HAIRLINE = 1.dp
/** 0.1.3: the name in the label — 15 sp semibold, like Dot's. */
internal val AGENT_HEADER_NAME_STYLE: androidx.compose.ui.text.TextStyle
    @Composable get() = com.jarves.mh.ui.design.ios.IosType.subheadline.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W600)

/** 0.1.1 groups: up to three members' avatars overlapping (the group's face in the header and the Agents list). */
@Composable
fun GroupAvatars(members: List<com.jarves.mh.outlaw.agents.PersonalAgent>, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val shown = members.take(3)
    val step = size * 0.6f
    Box(modifier.width(if (shown.isEmpty()) size else size + step * (shown.size - 1)).height(size)) {
        shown.forEachIndexed { i, a ->
            // 0.2.4 polish (V024FacepileTest): the leading face is whole, the next ones tuck behind it (Slack, Buzz).
            Box(
                Modifier.zIndex((shown.size - i).toFloat()).padding(start = step * i).size(size).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(OutlawTheme.colors.background).padding(1.5.dp),
            ) { com.jarves.mh.ui.myagents.AgentAvatar(a, size - 3.dp) }
        }
    }
}

/** 2.2 (brief R4): what the agent header's pill and computer button do. */
class AgentHeaderActions(
    /** The computer button (null = no button: an archived agent, or no computer here). */
    val onComputer: (() -> Unit)? = null,
    /** The pill's tap: the agent's page (null = the pill opens the chat's menu). */
    val onOpenPage: (() -> Unit)? = null,
    /** Code critic B1 R4 S2: an archived agent's chat is read-only — its pill opens nothing (no chat menu, no Compact). */
    val readOnly: Boolean = false,
)

internal const val AGENT_HEADER_AVATAR_TAG = "agent_header_avatar"
/** 0.1.1: the chat header's status line (« en ligne » / « en train d'écrire… » / « attend ta réponse »). */
const val AGENT_HEADER_STATUS_TAG = "o11f-header-status"

/** 2.2 dots (Guest 09:55Z): the name's pill under the mascot (the name element the 12 dp gap to the hairline is measured from). */
internal const val AGENT_HEADER_NAME_PILL_TAG = "agent_header_name_pill"

internal fun verbRes(verb: ChatPolish.Verb): Int = when (verb) {
    ChatPolish.Verb.THINKS -> R.string.b2chat_verb_thinks
    ChatPolish.Verb.READS -> R.string.b2chat_verb_reads
    ChatPolish.Verb.WRITES -> R.string.b2chat_verb_writes
    ChatPolish.Verb.RUNS -> R.string.b2chat_verb_runs
    ChatPolish.Verb.SEARCHES -> R.string.b2chat_verb_searches
    ChatPolish.Verb.CHECKS -> R.string.b2chat_verb_checks
    ChatPolish.Verb.WORKS -> R.string.b2chat_verb_works
}

/** Design loop r7: the agent / room header's page-coloured veil. */
const val AGENT_HEADER_VEIL_TAG = "v027-agent-header-veil"
