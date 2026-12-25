package com.jarves.mh.ui.myagents

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentAction
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.RowIconTile
import com.jarves.mh.ui.haptics.HapticEvent
import com.jarves.mh.ui.haptics.rememberViewHaptics
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.launch

const val AGENT_ACTION_CARD_TAG = "v2-agent-action-card"

/**
 * What the chat does when the person answers an agent's action card: true = « Envoyer » (the agent is told to go on;
 * its tool calls still go through the approvals — « Demander » still asks), false = « Pas maintenant ». Null outside a chat.
 * F5 (AUDIT A P1 #22): returns whether the chat took it — a refused « Envoyer » (busy, moving, no engine) leaves the card
 * asking instead of showing « Validé ».
 */
val LocalAgentActionHandler = staticCompositionLocalOf<((AgentAction, Boolean) -> Boolean)?> { null }

/** 2.0.0-beta2: the agent whose chat is on screen (its mascot signs its answers and its action cards); null elsewhere. */
val LocalChatAgent = staticCompositionLocalOf<com.jarves.mh.outlaw.agents.PersonalAgent?> { null }

private fun kindIcon(kind: String): ImageVector = when (kind) {
    "email", "mail", "message" -> OutlawIcons.Mail
    "payment", "paiement" -> OutlawIcons.Shield
    "summary", "resume", "résumé" -> OutlawIcons.FileText
    "build" -> OutlawIcons.Hammer
    "test", "tests" -> OutlawIcons.Flask
    else -> OutlawIcons.Bot
}

private fun kindTile(kind: String, dark: Boolean): Color = when (kind) {
    "email", "mail", "message" -> IosTileColors.blue(dark)
    "payment", "paiement" -> IosTileColors.green(dark)
    "summary", "resume", "résumé" -> IosTileColors.orange(dark)
    else -> IosTileColors.indigo(dark)
}

/** 0 = waiting for an answer, 1 = sent (or « go on »), 2 = not now; email cards also 3 = sending, 4 = failed, 5 = unverified. */
private const val PENDING = 0
private const val SENT = 1
private const val LATER = 2
private const val SENDING = 3
private const val FAILED = 4
private const val UNVERIFIED = 5
/** A minted email card whose agent has no mailbox: nothing was sent, the agent was told to go on (never « Envoyé »). */
private const val HANDED = 6

/** The card's tag while its e-mail is sending, and its « Réessayer » capsule (tests). */
const val AGENT_ACTION_SENDING_TAG = "v2-agent-action-sending"
const val AGENT_ACTION_FAILED_TAG = "v2-agent-action-failed"
const val AGENT_ACTION_RETRY_TAG = "v2-agent-action-retry"
const val AGENT_ACTION_SEND_TAG = "v2-agent-action-send"
const val AGENT_ACTION_LATER_TAG = "v2-agent-action-later"
const val AGENT_ACTION_UNVERIFIED_TAG = "v2-agent-action-unverified"
const val AGENT_ACTION_TO_TAG = "v2-agent-action-to"
const val AGENT_ACTION_BODY_TAG = "v2-agent-action-body"
/** v21: the mailbox's own words under « Détails » on a failed send (tests). */
const val AGENT_ACTION_DETAIL_TAG = "v2-agent-action-detail"

/**
 * An agent's proposed action, as a card in the chat (Guest's refs: the email card with « Envoyer » / « Pas maintenant »):
 * a colour tile for the kind, the title, the recipient, the body (6 lines), and the two answers as capsules. Once answered,
 * the buttons give way to a one-line state, so the card never asks twice.
 */
@Composable
fun AgentActionCard(action: AgentAction, modifier: Modifier = Modifier, initial: Int = PENDING, initialError: String = "", cardScope: String = "") {
    val c = OutlawTheme.colors
    val handler = LocalAgentActionHandler.current
    val haptics = rememberViewHaptics()
    // F5 (AUDIT A P1 #22): a non-mail card's answer comes back from the chat's card answers (mail cards have their own).
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(action, cardScope) { com.jarves.mh.ui.f5.CardAnswerStore.actionKey(action, cardScope) }
    val isMail = com.jarves.mh.ui.connect.AgentMailSender.isMail(action)
    var state by rememberSaveable(action.title, action.body, action.to, action.draft, cardScope) {
        val saved = if (isMail || initial != PENDING) null else answers?.get(answerKey)
        mutableIntStateOf(
            when (saved) {
                com.jarves.mh.ui.f5.CardAnswerStore.SENT -> SENT
                com.jarves.mh.ui.f5.CardAnswerStore.LATER -> LATER
                else -> initial
            },
        )
    }
    var error by rememberSaveable(action.title, action.body, action.to, action.draft, cardScope) { mutableStateOf(initialError) }
    // v21 (beta2 design R2 S2): the mailbox's own (English, technical) words, only behind « Détails ».
    var detail by rememberSaveable(action.title, action.body, action.to, action.draft, cardScope) { mutableStateOf("") }
    var detailOpen by rememberSaveable(action.title, action.body, action.to, action.draft, cardScope) { mutableStateOf(false) }
    // beta2 gauntlet M1/M2: an email card talks to the open chat's mail host — no auto-send (nothing ever sends without
    // the person's tap), its state comes back from disk (already sent, or declined: never sent), and its « Envoyer »
    // shows sending → sent | failed with « Réessayer ». Outside a chat (previews) it behaves like any other card.
    val mailHost = if (isMail) com.jarves.mh.ui.connect.LocalMailCardHost.current else null
    val scope = rememberCoroutineScope()
    val unverified = stringResource(R.string.cb2_mail_card_not_drafted)
    val badRecipient = stringResource(R.string.cb2_mail_card_bad_to)
    val expired = stringResource(R.string.cb2_mail_card_expired)
    val unknown = stringResource(R.string.cb2_mail_card_unknown)
    val failAuth = stringResource(R.string.cb2_mail_fail_auth)
    val failNetwork = stringResource(R.string.cb2_mail_fail_network)
    val failRecipient = stringResource(R.string.cb2_mail_fail_recipient)
    val failOther = stringResource(R.string.cb2_mail_fail_other)
    fun failed(r: com.jarves.mh.ui.connect.MailSendResult.Failed): Int {
        error = when (r.kind) {
            com.jarves.mh.ui.connect.MailFailKind.AUTH -> failAuth
            com.jarves.mh.ui.connect.MailFailKind.NETWORK -> failNetwork
            com.jarves.mh.ui.connect.MailFailKind.RECIPIENT -> failRecipient
            com.jarves.mh.ui.connect.MailFailKind.OTHER -> failOther
            com.jarves.mh.ui.connect.MailFailKind.UNKNOWN -> unknown
        }
        detail = r.reason
        return FAILED
    }
    fun outcome(r: com.jarves.mh.ui.connect.MailSendResult): Int = when (r) {
        is com.jarves.mh.ui.connect.MailSendResult.Sent, com.jarves.mh.ui.connect.MailSendResult.AlreadySent -> SENT
        com.jarves.mh.ui.connect.MailSendResult.NoMailbox -> HANDED
        is com.jarves.mh.ui.connect.MailSendResult.Failed -> failed(r)
        com.jarves.mh.ui.connect.MailSendResult.BadRecipient -> { error = badRecipient; detail = ""; FAILED }
        com.jarves.mh.ui.connect.MailSendResult.NotDrafted -> { error = unverified; UNVERIFIED }
        com.jarves.mh.ui.connect.MailSendResult.Expired -> { error = expired; UNVERIFIED }
        com.jarves.mh.ui.connect.MailSendResult.Declined -> LATER
        com.jarves.mh.ui.connect.MailSendResult.InFlight -> PENDING
    }
    if (mailHost != null) {
        // R2 (code M4): the send runs in the app's scope; a card that composes again (scrolled back, rotated, restarted)
        // asks how it stands and never shows a saved spinner on its own.
        LaunchedEffect(action, mailHost) {
            if (state != PENDING && state != SENDING) return@LaunchedEffect
            when (mailHost.memory(action)) {
                com.jarves.mh.ui.connect.MailCardMemory.SENT -> state = SENT
                com.jarves.mh.ui.connect.MailCardMemory.DECLINED -> state = LATER
                com.jarves.mh.ui.connect.MailCardMemory.SENDING -> { state = SENDING; state = outcome(mailHost.send(action)) }
                com.jarves.mh.ui.connect.MailCardMemory.FAILED -> state = mailHost.lastFailure(action)?.let { failed(it) } ?: run { error = failOther; FAILED }
                // v21 (beta2 R2 code S5): cut mid-send by a process death — it may have left; say so before any retry.
                com.jarves.mh.ui.connect.MailCardMemory.UNKNOWN -> { error = unknown; detail = ""; state = FAILED }
                com.jarves.mh.ui.connect.MailCardMemory.EXPIRED -> { error = expired; state = UNVERIFIED }
                com.jarves.mh.ui.connect.MailCardMemory.NONE -> if (state == SENDING) state = PENDING
            }
        }
    }
    fun send() {
        if (mailHost == null) {
            if (handler?.invoke(action, true) == false) return // F5: refused by the chat — the card still asks.
            state = SENT
            answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.SENT)
            return
        }
        if (state == SENDING) return
        state = SENDING
        scope.launch { state = outcome(mailHost.send(action)) }
    }
    fun later() {
        state = LATER
        if (mailHost != null) scope.launch { mailHost.decline(action) } else answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.LATER)
        handler?.invoke(action, false)
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(ContinuousCornerShape(20.dp))
            .background(if (c.isDark) Color(0xFF1C1C21) else Color.White)
            .border(0.5.dp, c.border, ContinuousCornerShape(20.dp))
            .padding(16.dp)
            .testTag(AGENT_ACTION_CARD_TAG),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val agent = LocalChatAgent.current
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (agent != null) {
                // The agent who proposes it, its mascot asking (needs-you) until the person answers.
                Box {
                    if (com.jarves.mh.outlaw.agents.AgentMascot.of(agent.mascot) != null) {
                        MascotAvatar(com.jarves.mh.outlaw.agents.AgentMascot.of(agent.mascot)!!, 34.dp, mood = if (state == PENDING) com.jarves.mh.ui.agents.MascotMood.NEEDS_YOU else com.jarves.mh.ui.agents.MascotMood.DONE)
                    } else {
                        AgentAvatar(agent, 34.dp)
                    }
                }
            } else {
                RowIconTile(kindIcon(action.kind), Color.White, kindTile(action.kind, c.isDark))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (agent != null) agent.name + com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.v2_action_proposed) else stringResource(R.string.v2_action_proposed),
                    style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(action.title, style = IosType.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        action.to?.let {
            if (mailHost != null) {
                // R2 (code M3): every recipient of a mail the person approves is shown, whole — none hides past an ellipsis.
                Text(stringResource(R.string.v2_action_to, it), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.testTag(AGENT_ACTION_TO_TAG))
            } else {
                Text(stringResource(R.string.v2_action_to, it), style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (action.body.isNotBlank()) {
            Box(Modifier.fillMaxWidth().clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.04f)).padding(12.dp)) {
                // R2 (code S1): the person approves the mail it sends — its whole body (≤ 2000 characters), not 6 lines.
                if (mailHost != null) {
                    Text(action.body, style = IosType.callout, color = c.textPrimary, modifier = Modifier.testTag(AGENT_ACTION_BODY_TAG))
                } else {
                    Text(action.body, style = IosType.callout, color = c.textPrimary, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        AnimatedContent(targetState = state, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "action-state") { st ->
            when (st) {
                PENDING, FAILED -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (st == FAILED) {
                        StateLine(OutlawIcons.AlertTriangle, c.danger, error, Modifier.testTag(AGENT_ACTION_FAILED_TAG), maxLines = 3)
                        if (detail.isNotBlank() && detail != error) {
                            com.jarves.mh.ui.design.DetailsToggle(
                                label = stringResource(R.string.l03_stop_details),
                                expanded = detailOpen,
                                stateOpen = stringResource(R.string.d7_state_expanded),
                                stateClosed = stringResource(R.string.d7_state_collapsed),
                                onToggle = { detailOpen = !detailOpen },
                            )
                            if (detailOpen) {
                                Text(
                                    detail,
                                    style = IosType.footnote,
                                    color = c.textSecondary,
                                    modifier = Modifier.testTag(AGENT_ACTION_DETAIL_TAG),
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Capsule(
                            // R2 (code M2): an email card's answers are the app's words — an agent cannot swap them.
                            text = (if (mailHost != null) null else action.secondary) ?: stringResource(R.string.v2_action_later),
                            filled = false,
                            modifier = Modifier.weight(1f).testTag(AGENT_ACTION_LATER_TAG),
                        ) { haptics.perform(HapticEvent.Tick, explicitTap = true); later() }
                        Capsule(
                            text = if (st == FAILED) stringResource(R.string.action_retry) else (if (mailHost != null) null else action.primary) ?: stringResource(R.string.v2_action_send),
                            filled = true,
                            modifier = Modifier.weight(1f).testTag(if (st == FAILED) AGENT_ACTION_RETRY_TAG else AGENT_ACTION_SEND_TAG),
                        ) { haptics.perform(HapticEvent.Confirm, explicitTap = true); send() }
                    }
                }
                SENDING -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 44.dp).testTag(AGENT_ACTION_SENDING_TAG)) {
                    // v21 (beta2 design R2 N1): with animations off, a still clock instead of a spinner.
                    if (com.jarves.mh.ui.motion.LocalReducedMotion.current) {
                        Icon(OutlawIcons.Clock, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                    } else {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = c.textSecondary, strokeWidth = 2.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.cb2_mail_card_sending), style = IosType.callout.copy(fontWeight = FontWeight.W500), color = c.textSecondary)
                }
                UNVERIFIED -> StateLine(OutlawIcons.Shield, c.textSecondary, error.ifBlank { unverified }, Modifier.testTag(AGENT_ACTION_UNVERIFIED_TAG))
                else -> {
                    val done = st == SENT || st == HANDED
                    val sentText = if (mailHost != null && st == SENT && action.to != null) stringResource(R.string.cb2_mail_card_sent, action.to) else stringResource(if (done) R.string.v2_action_sent else R.string.f5_action_ignored)
                    StateLine(if (done) OutlawIcons.CheckCircle else OutlawIcons.Clock, if (done) IosTileColors.green(c.isDark) else c.textSecondary, sentText)
                }
            }
        }
    }
}

/** One answered-card line: an icon in its colour, then the words (they wrap: an error is read whole). */
@Composable
private fun StateLine(icon: ImageVector, tint: Color, text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    val c = OutlawTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.heightIn(min = 44.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = IosType.callout.copy(fontWeight = FontWeight.W500), color = c.textSecondary, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Capsule(text: String, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        modifier
            // v21 (beta2 design R2 S5): a 48 dp touch target, like every other answer in the app.
            .heightIn(min = 48.dp)
            .clip(ContinuousCornerShape(24.dp))
            .background(if (filled) c.send else c.textPrimary.copy(alpha = 0.07f)) // 0.2.2: emerald, never black
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Zero truncation: a long label (« Pas maintenant » on a 360 dp phone) wraps rather than losing its end.
        Text(
            text,
            style = IosType.headline.copy(fontSize = IosType.callout.fontSize),
            color = if (filled) c.onSend else c.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** 0.2.0 O2: forgets one memory note of the open chat's agent (null outside an agent's chat). */
val LocalForgetMemory = androidx.compose.runtime.staticCompositionLocalOf<((String) -> Unit)?> { null }

/** 0.2.0 O2: removes the first exact occurrence of [note] from [memory] (and its date line when nothing else is under it). */
object MemoryForget {
    fun remove(memory: String, note: String): String {
        val n = note.trim()
        if (n.isEmpty()) return memory
        val at = memory.indexOf(n)
        if (at < 0) return memory
        var end = at + n.length
        var start = at
        if (end < memory.length && memory[end] == '\n') end++ else if (start > 0 && memory[start - 1] == '\n') start--
        var out = memory.substring(0, start) + memory.substring(end)
        // A « ## date » heading left with nothing under it goes too.
        out = out.replace(Regex("(?m)^## [^\n]*\n\\s*(?=(## |\\z))"), "")
        return out.replace(Regex("\n{3,}"), "\n\n").trim()
    }
}

const val MEMORY_NOTE_TAG = "v020-memory-note"
const val MEMORY_FORGET_TAG = "v020-memory-forget"

/**
 * An agent's ```outlaw-memory``` block (the text is also kept in the agent's memory). 0.2.0 O2: one discreet grey line,
 * « Jules a retenu : … »; a tap shows the whole note and « Oublier », which removes exactly that note from its memory.
 */
@Composable
fun AgentMemoryNote(text: String, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val name = LocalChatAgent.current?.name ?: stringResource(R.string.app_name)
    val forget = LocalForgetMemory.current
    var open by androidx.compose.runtime.saveable.rememberSaveable(text) { androidx.compose.runtime.mutableStateOf(false) }
    var forgotten by androidx.compose.runtime.saveable.rememberSaveable(text) { androidx.compose.runtime.mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag(MEMORY_NOTE_TAG)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 32.dp).clip(ContinuousCornerShape(10.dp)).clickable(enabled = !forgotten, role = androidx.compose.ui.semantics.Role.Button) { open = !open }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(OutlawIcons.Brain, null, tint = c.textTertiary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                if (forgotten) stringResource(R.string.v020_memory_forgotten, name) else stringResource(R.string.v020_memory_kept, name, text.lineSequence().first().trim()),
                style = IosType.footnote, color = c.textSecondary, maxLines = if (open) 6 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        }
        if (open && !forgotten) {
            if (text.contains('\n')) Text(text, style = IosType.footnote, color = c.textPrimary, modifier = Modifier.padding(start = 20.dp, bottom = 4.dp))
            if (forget != null) androidx.compose.material3.TextButton(
                onClick = { forget(text); forgotten = true; open = false },
                modifier = Modifier.padding(start = 12.dp).heightIn(min = 48.dp).testTag(MEMORY_FORGET_TAG),
            ) { Text(stringResource(R.string.v020_memory_forget), color = c.danger, style = IosType.footnote) }
        }
    }
}
