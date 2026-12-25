package com.jarves.mh.ui.myagents

import androidx.compose.animation.AnimatedContent
import com.jarves.mh.ui.design.forMessage
import com.jarves.mh.ui.design.bidiIsolate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentBookingCard
import com.jarves.mh.outlaw.agents.AgentCard
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentDelegation
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentMetricsCard
import com.jarves.mh.outlaw.agents.AgentPaymentCard
import com.jarves.mh.outlaw.agents.AgentQuestion
import com.jarves.mh.outlaw.agents.AgentTaskCard
import com.jarves.mh.outlaw.agents.AgentTaskState
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.agents.MascotMood
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.settings.rulePhrase
import com.jarves.mh.ui.settings.ruleLabel
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.OutlawSheet
import com.jarves.mh.ui.design.ios.RowIconTile
import com.jarves.mh.ui.haptics.HapticEvent
import com.jarves.mh.ui.haptics.rememberViewHaptics
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

const val AGENT_QUESTION_CARD_TAG = "ab2-question-card"
const val AGENT_QUESTION_OPTION_TAG = "ab2-question-option"
const val AGENT_QUESTION_WRITE_TAG = "ab2-question-write"
const val AGENT_DELEGATION_CARD_TAG = "ab2-delegation-card"
const val AGENT_TASK_CARD_TAG = "ab2-task-card"

/**
 * « Écrire ma réponse » asks the chat composer for the focus (the chat screen collects this; one small hook there).
 * A process-wide bus: there is one chat composer on screen at a time.
 */
object AgentComposerBus {
    private val requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val focusRequests: SharedFlow<Unit> get() = requests
    fun requestFocus() { requests.tryEmit(Unit) }
}

/** Where a delegated message stands for one recipient (read from the agent store and that agent's chat). */
enum class DelegateeState { NOT_SENT, SENT, REPLIED, UNKNOWN_AGENT }

data class DelegateeUi(
    val name: String,
    val agent: PersonalAgent?,
    val state: DelegateeState,
    /** The recipient's latest answer in its own chat (a preview), only when it really answered. */
    val reply: String? = null,
    val projectId: String? = null,
    val chatId: String? = null,
)

/** What the agent cards do in a chat; null outside one (the cards then only display). */
class AgentCardHandler(
    /** The person picked an option: sent as their next message in this chat. F5: false = the chat refused it (the card still asks). */
    val onAnswer: (String) -> Boolean = { true },
    /**
     * B4.4 D: an outlaw-ui answer — the person's bubble shows [text], the agent reads « [head] [text] » (the head rides
     * as the message's brief). F5: false = the chat refused it (the block still asks).
     */
    val onUiAnswer: (head: String, text: String) -> Boolean = { head, text -> onAnswer(if (head.isEmpty()) text else "$head $text") },
    val onWriteOwn: () -> Unit = { AgentComposerBus.requestFocus() },
    /** « Transmettre »: starts each recipient's task (a real run in its own chat). */
    val onDelegate: (from: PersonalAgent?, AgentDelegation) -> Unit = { _, _ -> },
    /** The recipients' state, read fresh each time the card or its sheet is shown. */
    val delegates: (AgentDelegation) -> List<DelegateeUi> = { d -> d.to.map { DelegateeUi(it, null, DelegateeState.NOT_SENT) } },
    val onOpenChat: (projectId: String, chatId: String) -> Unit = { _, _ -> },
)

val LocalAgentCardHandler = staticCompositionLocalOf<AgentCardHandler?> { null }

/** True when [lang] + [code] (a finished fenced block) is one of the agent cards, so MarkdownText draws it as a card. */
fun isAgentCardBlock(lang: String, code: String): Boolean = AgentCards.parse(lang, code) != null

/** Draws the card of a finished fenced block (see [isAgentCardBlock]). */
@Composable
fun AgentCardBlock(lang: String, code: String, modifier: Modifier = Modifier) {
    val card = remember(lang, code) { AgentCards.parse(lang, code) } ?: return
    AgentCardView(card, modifier)
}

@Composable
fun AgentCardView(card: AgentCard, modifier: Modifier = Modifier) {
    when (card) {
        is AgentQuestion -> AgentQuestionCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentQuestions -> AgentQuestionsCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentForm -> AgentFormCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentIdea -> AgentIdeaCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentAsk -> AgentAskCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentA2ui -> com.jarves.mh.ui.genui.A2uiSurfaceView(card.surface, modifier)
        is com.jarves.mh.outlaw.agents.AgentWake -> com.jarves.mh.ui.myagents.AgentWakeLine(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentRule -> AgentRuleCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentGoal -> AgentGoalLine(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentLookChange -> AgentLookCard(card, modifier)
        is com.jarves.mh.outlaw.agents.LibraryItem -> AgentKeepLine(card, modifier)
        is com.jarves.mh.outlaw.agents.ProductList -> ProductCarousel(card, modifier)
        is com.jarves.mh.outlaw.agents.OrderTrack -> OrderTrackCard(card, modifier)
        is com.jarves.mh.outlaw.agents.SubscriptionList -> SubscriptionsCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentLogin -> AgentLoginCard(card, modifier)
        is AgentDelegation -> AgentDelegationCard(card, modifier)
        is AgentTaskCard -> AgentTaskCardView(card, modifier)
        is AgentPaymentCard -> AgentPaymentCardView(card, modifier)
        is AgentMetricsCard -> AgentMetricsCardView(card, modifier)
        is AgentBookingCard -> AgentBookingCardView(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentTable -> AgentTableCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentSources -> AgentSourcesCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentFile -> AgentFileCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentDraft -> AgentDraftCard(card, modifier)
        is com.jarves.mh.outlaw.agents.AgentRoutineOffer -> AgentRoutineOfferCard(card, modifier)
    }
}

@Composable
internal fun CardShell(modifier: Modifier, tag: String, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(ContinuousCornerShape(20.dp))
            .background(if (c.isDark) Color(0xFF1C1C21) else Color.White)
            .border(0.5.dp, c.border, ContinuousCornerShape(20.dp))
            .padding(16.dp)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

/** The agent's small head in front of a card: its mascot (or avatar), else a tile for the kind. */
@Composable
internal fun CardHead(agent: PersonalAgent?, mood: MascotMood, icon: ImageVector, tile: Color, size: Dp = 30.dp) {
    val m = agent?.let { AgentMascot.of(it.mascot) }
    when {
        agent != null && m != null && agent.tint == null -> MascotAvatar(m, size, mood = mood)
        agent != null -> AgentAvatar(agent, size)
        else -> RowIconTile(icon, Color.White, tile)
    }
}

private val LETTERS = listOf("A", "B", "C", "D", "E", "F")

/**
 * An agent's question: one tap answers (A/B/C/D), or « Autre réponse » opens a field right in the card. 0.2.0 Q1: with
 * « multi » the options tick and « Valider » sends them together; Enter in the field is a new line, never a send —
 * only « Envoyer » sends. [onAnswered] (steps) takes the answer instead of the chat.
 */
@Composable
fun AgentQuestionCard(
    q: AgentQuestion,
    modifier: Modifier = Modifier,
    initialChoice: Int = -1,
    step: Pair<Int, Int>? = null,
    onAnswered: ((String) -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val haptics = rememberViewHaptics()
    // F5 (AUDIT A P1 #22 / P2 #65): the pick comes back from the chat's card answers, so the card never asks twice.
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(q.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(q.key) }
    var chosen by rememberSaveable(q.key, step) {
        mutableIntStateOf(if (initialChoice >= 0) initialChoice else if (onAnswered != null) -1 else com.jarves.mh.ui.f5.CardAnswerStore.choiceOf(answers?.get(answerKey)))
    }
    var ticked by rememberSaveable(q.key, step) { mutableStateOf(emptyList<Int>()) }
    var other by rememberSaveable(q.key, step) { mutableStateOf<String?>(null) }
    var sentOther by rememberSaveable(q.key, step) { mutableStateOf(false) }
    val done = chosen >= 0 || sentOther
    fun send(text: String): Boolean = if (onAnswered != null) { onAnswered(text); true } else handler?.onAnswer?.invoke(text) != false
    CardShell(modifier, AGENT_QUESTION_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, if (!done) MascotMood.NEEDS_YOU else MascotMood.DONE, OutlawIcons.ThoughtBubble, IosTileColors.indigo(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(
                if (agent != null) stringResource(R.string.ab2_q_asks, bidiIsolate(agent.name)) else stringResource(R.string.ab2_q_asks_plain),
                style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (step != null) Text("${step.first}/${step.second}", style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary, modifier = Modifier.testTag(AGENT_QUESTION_STEP_TAG))
        }
        Text(q.question, style = IosType.headline.forMessage(), color = c.textPrimary)
        // 0.2.3 (x-refs/videos/grokbot-onboarding, « Which AI tools have you used before? »): the options are plain rows
        // separated by hairlines inside the card, the chosen one marked by an emerald ✓ at the end — no letter tiles,
        // no tinted pills. The letter stays in the spoken label.
        Column {
            q.options.forEachIndexed { i, opt ->
                val sel = if (q.multi) i in ticked else chosen == i
                val dim = done && !sel
                val letter = LETTERS[i]
                val a11y = stringResource(R.string.ab2_q_option_a11y, letter, opt)
                if (i > 0) Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.border))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(enabled = !done, role = if (q.multi) Role.Checkbox else Role.Button) {
                            haptics.perform(if (q.multi) HapticEvent.Tick else HapticEvent.Confirm, explicitTap = true)
                            if (q.multi) ticked = if (i in ticked) ticked - i else (ticked + i).sorted()
                            else if (send(opt)) {
                                chosen = i
                                if (onAnswered == null) answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(i))
                            }
                        }
                        .semantics { contentDescription = a11y; selected = sel }
                        .padding(vertical = 10.dp)
                        .testTag(AGENT_QUESTION_OPTION_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(opt, style = IosType.callout.copy(fontWeight = if (sel) FontWeight.W600 else FontWeight.Normal).forMessage(), color = if (dim) c.textTertiary else c.textPrimary, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        if (sel) Icon(OutlawIcons.Check, null, tint = c.accentText, modifier = Modifier.size(20.dp))
                        else if (q.multi && !done) Box(Modifier.size(20.dp).border(1.dp, c.borderStrong, androidx.compose.foundation.shape.CircleShape))
                    }
                }
            }
        }
        if (q.multi && !done && ticked.isNotEmpty()) {
            CardCapsule(stringResource(R.string.v020_q_validate, ticked.size), filled = true, modifier = Modifier.fillMaxWidth().testTag(AGENT_QUESTION_VALIDATE_TAG)) {
                haptics.perform(HapticEvent.Confirm, explicitTap = true)
                if (send(ticked.joinToString(", ") { q.options[it] })) chosen = MULTI_SENT
            }
        }
        if (!done) {
            val o = other
            if (o == null) Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(ContinuousCornerShape(14.dp))
                    .clickable(role = Role.Button) { other = "" }
                    .padding(horizontal = 10.dp)
                    .testTag(AGENT_QUESTION_WRITE_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(OutlawIcons.Pencil, null, tint = c.textSecondary, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.v020_q_other), style = IosType.callout.copy(fontWeight = FontWeight.W500), color = c.textSecondary)
            } else {
                // Enter is a new line here (no IME send action, no key handler): only « Envoyer » sends.
                androidx.compose.material3.OutlinedTextField(
                    value = o, onValueChange = { other = it.take(2_000) },
                    placeholder = { Text(stringResource(R.string.v020_q_other), color = c.textTertiary) },
                    minLines = 1, maxLines = 5,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Default),
                    modifier = Modifier.fillMaxWidth().testTag(AGENT_QUESTION_OTHER_FIELD_TAG),
                )
                CardCapsule(stringResource(R.string.v020_q_send), filled = o.isNotBlank(), modifier = Modifier.fillMaxWidth().testTag(AGENT_QUESTION_OTHER_SEND_TAG)) {
                    if (o.isNotBlank() && send(o.trim())) { sentOther = true; haptics.perform(HapticEvent.Confirm, explicitTap = true) }
                }
            }
        } else if (onAnswered == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(OutlawIcons.CheckCircle, null, tint = IosTileColors.green(c.isDark), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.ab2_q_answered), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
            }
        }
    }
}

private const val MULTI_SENT = 99
const val AGENT_IDEA_CARD_TAG = "v020-idea-card"
const val AGENT_IDEA_YES_TAG = "v020-idea-yes"

/**
 * 0.2.0 S1/S3: the agent's one proposal, with what it saw. « Pas maintenant » folds it; the action button (« Répondre »,
 * « Payer »…) only SENDS the person's yes — the agent then asks through its usual approval card. Nothing acts by itself.
 * Hidden when the person said « stop les idées ».
 */
@Composable
fun AgentIdeaCard(idea: com.jarves.mh.outlaw.agents.AgentIdea, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    if (remember { com.jarves.mh.outlaw.agents.Ideas.level(context) } == com.jarves.mh.outlaw.agents.Ideas.Level.STOP) return
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(idea.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(idea.key) }
    var state by rememberSaveable(idea.key) { mutableIntStateOf(com.jarves.mh.ui.f5.CardAnswerStore.choiceOf(answers?.get(answerKey))) }
    val yesWords = stringResource(R.string.v020_idea_yes_message, idea.title)
    CardShell(modifier, AGENT_IDEA_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, MascotMood.NEEDS_YOU, OutlawIcons.Wand, IosTileColors.indigo(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(idea.title, style = IosType.headline.forMessage(), color = c.textPrimary, modifier = Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.04f)).padding(12.dp)) {
            Text(idea.why, style = IosType.callout.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary)
        }
        when (state) {
            -1 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardCapsule(stringResource(R.string.v020_idea_later), filled = false, modifier = Modifier.weight(1f)) {
                    state = 1; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(1))
                }
                CardCapsule(idea.action ?: stringResource(R.string.v020_idea_go), filled = true, modifier = Modifier.weight(1f).testTag(AGENT_IDEA_YES_TAG)) {
                    if (handler?.onAnswer?.invoke(yesWords) != false) { state = 0; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0)) }
                }
            }
            else -> Text(stringResource(if (state == 0) R.string.v020_idea_said_yes else R.string.v020_idea_postponed), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
        }
    }
}

const val AGENT_ASK_CARD_TAG = "v025-ask-card"
const val AGENT_ASK_SEND_TAG = "v025-ask-send"
const val AGENT_ASK_LATER_TAG = "v025-ask-later"
const val AGENT_ASK_OTHER_TAG = "v025-ask-other"
const val AGENT_ASK_DONE_TAG = "v025-ask-done"

/**
 * 0.2.5 item 6 (threebot Ask card, MIT): one exact step in one line, what it will cause, then « Envoyer » · « Pas encore »
 * · « Autre chose » (the composer, for the person's own words). Once answered it folds to one line.
 */
@Composable
fun AgentAskCard(ask: com.jarves.mh.outlaw.agents.AgentAsk, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(ask.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(ask.key) }
    var state by rememberSaveable(ask.key) { mutableIntStateOf(com.jarves.mh.ui.f5.CardAnswerStore.choiceOf(answers?.get(answerKey))) }
    val sendLabel = ask.action ?: stringResource(R.string.v025_ask_send)
    val yesWords = stringResource(R.string.v025_ask_yes_message, ask.question)
    val laterWords = stringResource(R.string.v025_ask_later_message)
    if (state >= 0) {
        val label = when (state) { 0 -> stringResource(R.string.v025_ask_done_sent, sendLabel); 1 -> stringResource(R.string.v025_ask_done_later); else -> stringResource(R.string.v025_ask_done_other) }
        Row(
            modifier.padding(vertical = 2.dp).clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.05f)).padding(horizontal = 12.dp, vertical = 8.dp).testTag(AGENT_ASK_DONE_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (state == 0) OutlawIcons.Check else OutlawIcons.Clock, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(com.jarves.mh.ui.design.joinParts(label, bidiIsolate(ask.question)), style = IosType.footnote.forMessage(), color = c.textSecondary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        return
    }
    CardShell(modifier, AGENT_ASK_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, MascotMood.NEEDS_YOU, OutlawIcons.Send, IosTileColors.blue(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(ask.question, style = IosType.headline.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary, modifier = Modifier.weight(1f))
        }
        if (ask.consequence.isNotBlank()) Text(
            "→ " + ask.consequence, style = IosType.callout.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary,
        )
        CardCapsule(sendLabel, filled = true, modifier = Modifier.fillMaxWidth().testTag(AGENT_ASK_SEND_TAG)) {
            if (handler?.onAnswer?.invoke(yesWords) != false) { state = 0; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CardCapsule(stringResource(R.string.v025_ask_later), filled = false, modifier = Modifier.weight(1f).testTag(AGENT_ASK_LATER_TAG)) {
                if (handler?.onAnswer?.invoke(laterWords) != false) { state = 1; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(1)) }
            }
            CardCapsule(stringResource(R.string.v025_ask_other), filled = false, modifier = Modifier.weight(1f).testTag(AGENT_ASK_OTHER_TAG)) {
                state = 2; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(2)); handler?.onWriteOwn?.invoke()
            }
        }
    }
}

const val AGENT_FORM_CARD_TAG = "v020-form-card"
const val AGENT_FORM_FIELD_TAG = "v020-form-field"
const val AGENT_FORM_SEND_TAG = "v020-form-send"

/** 0.2.0 Q2: the agent's pre-filled form — every field editable, nothing leaves before « Envoyer ». */
@Composable
fun AgentFormCard(form: com.jarves.mh.outlaw.agents.AgentForm, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val haptics = rememberViewHaptics()
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(form.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(form.key) }
    var values by rememberSaveable(form.key) { mutableStateOf(form.fields.map { it.second }) }
    var sent by rememberSaveable(form.key) { mutableStateOf(answers?.get(answerKey) != null) }
    CardShell(modifier, AGENT_FORM_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, if (sent) MascotMood.DONE else MascotMood.NEEDS_YOU, OutlawIcons.Pencil, IosTileColors.indigo(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(form.title, style = IosType.headline.forMessage(), color = c.textPrimary, modifier = Modifier.weight(1f))
        }
        form.fields.forEachIndexed { i, (label, _) ->
            androidx.compose.material3.OutlinedTextField(
                value = values[i], onValueChange = { v -> values = values.toMutableList().also { it[i] = v.take(500) } },
                label = { Text(label, style = androidx.compose.ui.text.TextStyle.Default.forMessage()) }, enabled = !sent, maxLines = 3,
                modifier = Modifier.fillMaxWidth().testTag(AGENT_FORM_FIELD_TAG),
            )
        }
        if (!sent) CardCapsule(stringResource(R.string.v020_q_send), filled = true, modifier = Modifier.fillMaxWidth().testTag(AGENT_FORM_SEND_TAG)) {
            haptics.perform(HapticEvent.Confirm, explicitTap = true)
            if (handler?.onAnswer?.invoke(form.answerText(values)) != false) { sent = true; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0)) }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.CheckCircle, null, tint = IosTileColors.green(c.isDark), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.ab2_q_answered), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
        }
    }
}
const val AGENT_QUESTION_STEP_TAG = "v020-question-step"
const val AGENT_QUESTION_VALIDATE_TAG = "v020-question-validate"
const val AGENT_QUESTION_OTHER_FIELD_TAG = "v020-question-other-field"
const val AGENT_QUESTION_OTHER_SEND_TAG = "v020-question-other-send"

/** 0.2.0 Q1: questions one after the other (« 2/3 »); the answers leave together after the last one. */
@Composable
fun AgentQuestionsCard(qs: com.jarves.mh.outlaw.agents.AgentQuestions, modifier: Modifier = Modifier) {
    val handler = LocalAgentCardHandler.current
    val store = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val storeKey = remember(qs.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(qs.key) }
    var got by rememberSaveable(qs.key) { mutableStateOf(emptyList<String>()) }
    var finished by rememberSaveable(qs.key) { mutableStateOf(store?.get(storeKey) != null) }
    if (finished || got.size >= qs.items.size) {
        val c = OutlawTheme.colors
        CardShell(modifier, AGENT_QUESTION_CARD_TAG) {
            qs.items.zip(got).forEach { (q, a) ->
                Text(q.question, style = IosType.footnote.forMessage(), color = c.textSecondary)
                Text(a, style = IosType.callout.forMessage(), color = c.textPrimary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(OutlawIcons.CheckCircle, null, tint = IosTileColors.green(c.isDark), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.ab2_q_answered), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
            }
        }
        return
    }
    val k = got.size
    AgentQuestionCard(qs.items[k], modifier, step = (k + 1) to qs.items.size) { a ->
        val next = got + a
        got = next
        if (next.size == qs.items.size) {
            if (handler?.onAnswer?.invoke(qs.answerText(next)) != false) {
                finished = true
                store?.put(storeKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0))
            } else got = got.dropLast(1)
        }
    }
}

/** Overlapping heads (the recipients), each ringed in the card's colour so they read apart. */
@Composable
fun StackedHeads(agents: List<PersonalAgent?>, size: Dp = 26.dp, max: Int = 4) {
    val c = OutlawTheme.colors
    val ring = if (c.isDark) Color(0xFF1C1C21) else Color.White
    val shown = agents.take(max)
    Box(Modifier.width(size + (size * 0.62f) * (shown.size - 1).coerceAtLeast(0)).height(size)) {
        shown.forEachIndexed { i, a ->
            Box(
                Modifier.offset(x = size * 0.62f * i).size(size).clip(CircleShape).background(ring).padding(1.5.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (a != null) AgentAvatar(a, size - 3.dp)
                else Box(Modifier.size(size - 3.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                    Icon(OutlawIcons.Bot, null, tint = c.textSecondary, modifier = Modifier.size(size * 0.5f))
                }
            }
        }
    }
}

/**
 * The main agent wrote to other agents (« A écrit à N agents »): stacked heads, the message, and the sheet listing who got
 * it and what each answered. Nothing leaves before « Transmettre »; each recipient then works in its own chat (a real run).
 */
@Composable
fun AgentDelegationCard(d: AgentDelegation, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val haptics = rememberViewHaptics()
    var tick by remember { mutableIntStateOf(0) }
    val people = remember(d, tick, handler) { (handler?.delegates ?: { x: AgentDelegation -> x.to.map { DelegateeUi(it, null, DelegateeState.NOT_SENT) } }).invoke(d) }
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(d.key) { com.jarves.mh.ui.f5.CardAnswerStore.delegationKey(d.key) }
    var later by rememberSaveable(d.key) { mutableStateOf(answers?.get(answerKey) == com.jarves.mh.ui.f5.CardAnswerStore.LATER) }
    var sheet by rememberSaveable(d.key) { mutableStateOf(false) }
    val sent = people.any { it.state == DelegateeState.SENT || it.state == DelegateeState.REPLIED }
    val from = agent?.name ?: stringResource(R.string.ab2_d_main)
    val n = d.to.size
    val title = when {
        sent && n == 1 -> stringResource(R.string.ab2_d_wrote_one, from)
        sent -> stringResource(R.string.ab2_d_wrote, from, n)
        n == 1 -> stringResource(R.string.ab2_d_wants_one, from)
        else -> stringResource(R.string.ab2_d_wants, from, n)
    }
    val talk = androidx.compose.ui.platform.LocalContext.current.let { remember(it) { com.jarves.mh.outlaw.agents.AgentTalk.enabled(it) } }
    CardShell(modifier, AGENT_DELEGATION_CARD_TAG) {
        // 0.2.0 Y4: with the setting off, the card says so (nothing is sent).
        if (!talk && !sent) Text(stringResource(R.string.v020_team_off), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.testTag(AGENT_TEAM_OFF_TAG))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ContinuousCornerShape(12.dp)).clickable(role = Role.Button) { tick++; sheet = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StackedHeads(people.map { it.agent })
            Spacer(Modifier.width(10.dp))
            Text(title, style = IosType.subheadline.copy(fontWeight = FontWeight.W600).forMessage(), color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.size(16.dp))
        }
        // 0.2.0 O1: once every recipient answered, the card folds — the message hides, one « Todd · fini » line each.
        val allDone = sent && people.isNotEmpty() && people.all { it.state == DelegateeState.REPLIED }
        if (!allDone) Box(Modifier.fillMaxWidth().clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.04f)).padding(12.dp)) {
            Text(d.message, style = IosType.callout.forMessage(), color = c.textPrimary, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        // 0.2.0 O1: the relay, per recipient — « Jules demande à Todd… » while it works, then « Todd · fini ».
        if (sent) people.filter { it.state == DelegateeState.SENT || it.state == DelegateeState.REPLIED }.forEach { p ->
            RelayPill(from, p) { if (p.projectId != null && p.chatId != null) handler?.onOpenChat?.invoke(p.projectId, p.chatId) }
        }
        val state = if (sent) 1 else if (later) 2 else 0
        val spec = cardFade()
        AnimatedContent(targetState = state, transitionSpec = { fadeIn(spec) togetherWith fadeOut(spec) }, label = "delegation-state") { s ->
            when (s) {
                0 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CardCapsule(stringResource(R.string.ab2_d_later), filled = false, modifier = Modifier.weight(1f)) {
                        later = true; haptics.perform(HapticEvent.Tick, explicitTap = true)
                        answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.LATER)
                    }
                    CardCapsule(stringResource(R.string.ab2_d_send), filled = true, modifier = Modifier.weight(1f)) {
                        haptics.perform(HapticEvent.Confirm, explicitTap = true)
                        handler?.onDelegate?.invoke(agent, d)
                        tick++
                    }
                }
                1 -> CardLink(stringResource(R.string.ab2_d_see), OutlawIcons.Users) { tick++; sheet = true }
                else -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 44.dp)) {
                    Icon(OutlawIcons.Clock, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ab2_d_postponed), style = IosType.callout.copy(fontWeight = FontWeight.W500), color = c.textSecondary)
                }
            }
        }
    }
    if (sheet) {
        OutlawSheet(onDismiss = { sheet = false }) {
            DelegationSheetContent(from, d, people, onOpen = { p, ch -> sheet = false; handler?.onOpenChat?.invoke(p, ch) })
        }
    }
}

const val RELAY_PILL_TAG = "v020-relay-pill"

/** 0.2.0 O1: one agent's relay line — a quiet pill, its mascot, « Jules demande à Todd… » or « Todd · fini » with a check. */
@Composable
internal fun RelayPill(from: String, p: DelegateeUi, onOpen: () -> Unit) {
    val c = OutlawTheme.colors
    val done = p.state == DelegateeState.REPLIED
    Row(
        Modifier.heightIn(min = 40.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(50)).background(c.textPrimary.copy(alpha = 0.05f)).clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp).testTag(RELAY_PILL_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (p.agent != null) AgentAvatar(p.agent, 24.dp) else Spacer(Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            if (done) stringResource(R.string.v020_relay_done, bidiIsolate(p.name)) else stringResource(R.string.v020_relay_asking, bidiIsolate(from), bidiIsolate(p.name)),
            style = IosType.footnote, color = if (done) c.textPrimary else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (done) { Spacer(Modifier.width(6.dp)); Icon(OutlawIcons.Check, null, tint = c.success, modifier = Modifier.size(14.dp)) }
    }
}

/** The sheet's body (drawable alone for the review shots). */
@Composable
fun DelegationSheetContent(from: String, d: AgentDelegation, people: List<DelegateeUi>, onOpen: (String, String) -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
        Text(stringResource(R.string.ab2_d_sheet_title, from), style = IosType.title3, color = c.textPrimary, modifier = Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(8.dp))
        Text(d.message, style = IosType.callout.forMessage(), color = c.textSecondary, maxLines = 8, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(6.dp))
        InsetGroupedSection(header = stringResource(R.string.ab2_d_recipients)) {
            people.forEachIndexed { i, p ->
                val sub = when (p.state) {
                    DelegateeState.NOT_SENT -> stringResource(R.string.ab2_d_not_sent)
                    // F5 (AUDIT A P2 #64): SENT only means « a task was recorded, no reply read yet » — not « at work ».
                    DelegateeState.SENT -> stringResource(R.string.f5_d_sent)
                    DelegateeState.REPLIED -> p.reply.orEmpty()
                    DelegateeState.UNKNOWN_AGENT -> stringResource(R.string.ab2_d_unknown)
                }
                val proj = p.projectId
                val chat = p.chatId
                val canOpen = proj != null && chat != null
                val openLabel = stringResource(R.string.ab2_d_open)
                val openColor = IosTileColors.blue(c.isDark)
                val trailing: (@Composable () -> Unit)? = if (canOpen) { { Text(openLabel, style = IosType.callout.forMessage(), color = openColor) } } else null
                InsetGroupedRow(
                    title = p.agent?.name ?: p.name,
                    value = sub,
                    leading = {
                        if (p.agent != null) AgentAvatar(p.agent, 36.dp)
                        else Box(Modifier.size(36.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Icon(OutlawIcons.Bot, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    },
                    trailing = trailing,
                    divider = i < people.lastIndex,
                    onClick = if (proj != null && chat != null) { { onOpen(proj, chat) } } else null,
                )
            }
        }
    }
}

/** A task the agent is doing or did: status pill, then « Voir » (the detail, inline) and « Ouvrir » (its web page). */
@Composable
fun AgentTaskCardView(t: AgentTaskCard, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val uri = LocalUriHandler.current
    var open by rememberSaveable(t.title, t.detail) { mutableStateOf(false) }
    CardShell(modifier, AGENT_TASK_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIconTile(OutlawIcons.ListChecks, Color.White, IosTileColors.indigo(c.isDark))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ab2_t_task), style = IosType.footnote, color = c.textSecondary, maxLines = 1)
                Text(t.title, style = IosType.headline.forMessage(), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            when (t.state) {
                AgentTaskState.RUNNING -> StatusPill(stringResource(R.string.ab2_t_running), IosTileColors.blue(c.isDark))
                // F5 (AUDIT A #28): the agent's own word, not a checked fact — neutral, « selon l’agent ».
                AgentTaskState.DONE -> StatusPill(stringResource(R.string.f5_t_done_claim), c.textSecondary)
                AgentTaskState.FAILED -> StatusPill(stringResource(R.string.ab2_t_failed), IosTileColors.red(c.isDark))
            }
        }
        val detail = t.detail
        if (detail != null) {
            Text(detail, style = IosType.callout.forMessage(), color = c.textSecondary, maxLines = if (open) 40 else 2, overflow = TextOverflow.Ellipsis)
        }
        if (detail != null || t.url != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (detail != null) CardCapsule(stringResource(if (open) R.string.ab2_t_hide else R.string.ab2_t_view), filled = false, modifier = Modifier.weight(1f)) { open = !open }
                t.url?.let { u -> CardCapsule(stringResource(R.string.ab2_t_open), filled = true, modifier = Modifier.weight(1f)) { runCatching { uri.openUri(u) } } }
            }
        }
    }
}

/** A payment the agent reports (display only: Outlaw itself never pays). */
@Composable
fun AgentPaymentCardView(p: AgentPaymentCard, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    CardShell(modifier, "ab2-payment-card") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIconTile(OutlawIcons.Shield, Color.White, IosTileColors.green(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(p.title.ifBlank { stringResource(R.string.ab2_p_payment) }, style = IosType.headline.forMessage(), color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            // F5 (AUDIT A #28): Outlaw never saw the payment — the agent says so; never a green « Payé ».
            if (p.paid) StatusPill(stringResource(R.string.f5_p_paid_claim), c.textSecondary) else StatusPill(stringResource(R.string.ab2_p_pending), c.textSecondary)
        }
        Text(listOfNotNull(p.amount, p.currency).joinToString("\u00A0"), style = IosType.largeTitle.forMessage(), color = c.textPrimary)
        p.to?.let { Text(stringResource(R.string.ab2_p_to, it), style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** A few figures side by side (two per row), each with its change. */
@Composable
fun AgentMetricsCardView(m: AgentMetricsCard, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    CardShell(modifier, "ab2-metrics-card") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIconTile(OutlawIcons.ChartColumn, Color.White, IosTileColors.orange(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(m.title, style = IosType.headline.forMessage(), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        m.items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { it2 ->
                    Column(Modifier.weight(1f).clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.04f)).padding(12.dp)) {
                        Text(it2.label, style = IosType.footnote.forMessage(), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(it2.value, style = IosType.title2.forMessage(), color = c.textPrimary, maxLines = 1)
                        it2.delta?.let { dl ->
                            val down = dl.trim().startsWith("-") || dl.trim().startsWith("\u2212")
                            Text(dl, style = IosType.footnote.copy(fontWeight = FontWeight.W600).forMessage(), color = if (down) IosTileColors.red(c.isDark) else c.accentText, maxLines = 1)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A booking the agent made or prepared (display only). */
@Composable
fun AgentBookingCardView(b: AgentBookingCard, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    CardShell(modifier, "ab2-booking-card") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIconTile(OutlawIcons.Clock, Color.White, IosTileColors.pink(c.isDark))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ab2_b_booking), style = IosType.footnote, color = c.textSecondary, maxLines = 1)
                Text(b.title, style = IosType.headline.forMessage(), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            // F5 (AUDIT A #28): the agent's claim, never a green « Confirmée ».
            if (b.confirmed) StatusPill(stringResource(R.string.f5_b_confirmed_claim), c.textSecondary) else StatusPill(stringResource(R.string.ab2_p_pending), c.textSecondary)
        }
        val lines = listOfNotNull(b.whenText, b.place, b.people?.let { stringResource(R.string.ab2_b_people, it) })
        lines.forEach { Text(it, style = IosType.callout.forMessage(), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
fun StatusPill(text: String, color: Color) {
    Box(Modifier.clip(CircleShape).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, style = IosType.footnote.copy(fontWeight = FontWeight.W600).forMessage(), color = color, maxLines = 1)
    }
}

@Composable
internal fun CardCapsule(text: String, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        modifier
            .heightIn(min = 48.dp) // F5 (AUDIT A P2): 48 dp like every other answer
            .clip(ContinuousCornerShape(22.dp))
            // Gauntlet R1 (design S1): one action colour — a card's main button is emerald, like « Payer ».
            .background(if (filled) c.accent else c.textPrimary.copy(alpha = 0.07f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = IosType.headline.copy(fontSize = IosType.callout.fontSize).forMessage(), color = if (filled) c.onAccent else c.textPrimary,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun CardLink(text: String, icon: ImageVector, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ContinuousCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = IosTileColors.blue(c.isDark), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = IosType.callout.copy(fontWeight = FontWeight.W500).forMessage(), color = IosTileColors.blue(c.isDark))
    }
}

@Composable
private fun cardFade(): androidx.compose.animation.core.FiniteAnimationSpec<Float> =
    if (LocalReducedMotion.current) OutlawSprings.crossfadeReduced() else OutlawSprings.fade()

const val AGENT_RULE_CARD_TAG = "v020-rule-card"
const val AGENT_RULE_YES_TAG = "v020-rule-yes"

/**
 * 0.2.0 AA2: the agent proposes a rule — what changes, before → after, and why. Nothing is applied before « Oui »; « Non »
 * leaves the rules as they are. A rule can only make the agent ask or refuse (never allow).
 */
@Composable
fun AgentRuleCard(rule: com.jarves.mh.outlaw.agents.AgentRule, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(rule.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(rule.key) }
    var state by rememberSaveable(rule.key) { mutableIntStateOf(com.jarves.mh.ui.f5.CardAnswerStore.choiceOf(answers?.get(answerKey))) }
    val rules by com.jarves.mh.outlaw.tool.HumanRules.state.collectAsState()
    val before = rules.decisionOf(rule.action)
    val phrase = rule.action.rulePhrase()
    val afterLabel = rule.decision.ruleLabel()
    val beforeLabel = before?.ruleLabel() ?: stringResource(R.string.v020_rule_none)
    val when_ = stringResource(R.string.v020_rules_when, phrase)
    val yesWords = stringResource(R.string.v020_rule_added, when_ + " → " + afterLabel)
    val noWords = stringResource(R.string.v020_rule_declined)
    var full by remember { mutableStateOf(false) }
    CardShell(modifier, AGENT_RULE_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, MascotMood.NEEDS_YOU, OutlawIcons.Shield, IosTileColors.blue(c.isDark))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.v020_rule_card_title), style = IosType.footnote, color = c.textSecondary)
                Text(when_, style = IosType.headline.forMessage(), color = c.textPrimary)
            }
        }
        Column(
            Modifier.fillMaxWidth().clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.04f)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.v020_rule_before), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.width(64.dp))
                Text(beforeLabel, style = IosType.callout.forMessage(), color = c.textSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.v020_rule_after), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.width(64.dp))
                Text(afterLabel, style = IosType.callout.copy(fontWeight = FontWeight.W600).forMessage(), color = c.textPrimary)
            }
            if (rule.why.isNotBlank()) Text(rule.why, style = IosType.footnote.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary)
        }
        if (full) Text(stringResource(R.string.v020_rules_full), style = IosType.footnote, color = c.danger)
        when (state) {
            -1 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardCapsule(stringResource(R.string.v020_rule_no), filled = false, modifier = Modifier.weight(1f)) {
                    if (handler?.onAnswer?.invoke(noWords) != false) { state = 1; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(1)) }
                }
                CardCapsule(stringResource(R.string.v020_rule_yes), filled = true, modifier = Modifier.weight(1f).testTag(AGENT_RULE_YES_TAG)) {
                    if (!com.jarves.mh.outlaw.tool.HumanRules.set(rule.action, rule.decision)) { full = true; return@CardCapsule }
                    handler?.onAnswer?.invoke(yesWords)
                    state = 0; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0))
                }
            }
            else -> Text(stringResource(if (state == 0) R.string.v020_rule_applied else R.string.v020_rule_declined), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
        }
    }
}


/** 0.2.0 Y2: where an accepted look change is written (the chat's agent in the agent store; null = previews). */
val LocalAgentLookApply = androidx.compose.runtime.staticCompositionLocalOf<((String, com.jarves.mh.outlaw.agents.AgentLookChange) -> Unit)?> { null }

const val AGENT_TEAM_OFF_TAG = "v020-agent-team-off"
const val AGENT_LOOK_CARD_TAG = "v020-agent-look-card"
const val AGENT_LOOK_YES_TAG = "v020-agent-look-yes"

/**
 * 0.2.0 Y2: the agent proposes a new name, mascot or colour — its face now → its face after, « Non » / « Oui »;
 * nothing changes before « Oui ».
 */
@Composable
fun AgentLookCard(change: com.jarves.mh.outlaw.agents.AgentLookChange, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current ?: return
    val apply = LocalAgentLookApply.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(change.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(change.key) }
    var state by rememberSaveable(change.key) { mutableIntStateOf(com.jarves.mh.ui.f5.CardAnswerStore.choiceOf(answers?.get(answerKey))) }
    val after = remember(agent, change) { change.applyTo(agent) }
    val yesWords = stringResource(R.string.v020_look_yes_words)
    val noWords = stringResource(R.string.v020_look_no_words)
    CardShell(modifier, AGENT_LOOK_CARD_TAG) {
        Text(stringResource(R.string.v020_look_title, agent.name), style = IosType.headline, color = c.textPrimary)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                AgentAvatar(agent, 56.dp)
                Spacer(Modifier.height(6.dp))
                Text(agent.name, style = IosType.footnote.forMessage(), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.size(20.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                AgentAvatar(after, 56.dp)
                Spacer(Modifier.height(6.dp))
                Text(after.name, style = IosType.footnote.copy(fontWeight = FontWeight.W600).forMessage(), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (change.why.isNotBlank()) Text(change.why, style = IosType.footnote.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary)
        when (state) {
            -1 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardCapsule(stringResource(R.string.v020_rule_no), filled = false, modifier = Modifier.weight(1f)) {
                    if (handler?.onAnswer?.invoke(noWords) != false) { state = 1; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(1)) }
                }
                CardCapsule(stringResource(R.string.v020_rule_yes), filled = true, modifier = Modifier.weight(1f).testTag(AGENT_LOOK_YES_TAG)) {
                    apply?.invoke(agent.id, change)
                    handler?.onAnswer?.invoke(yesWords)
                    state = 0; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0))
                }
            }
            else -> Text(stringResource(if (state == 0) R.string.v020_look_done else R.string.v020_rule_declined), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
        }
    }
}
