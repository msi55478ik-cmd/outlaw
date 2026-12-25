package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentDraft
import com.jarves.mh.outlaw.agents.AgentRoutineOffer
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.ui.agents.MascotMood
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

const val GENUI_DRAFT_TAG = "genui-draft"
const val GENUI_DRAFT_SEND_TAG = "genui-draft-send"
const val GENUI_DRAFT_IGNORE_TAG = "genui-draft-ignore"
const val GENUI_ROUTINE_TAG = "genui-routine"
const val GENUI_ROUTINE_CREATE_TAG = "genui-routine-create"
const val GENUI_ROUTINE_LATER_TAG = "genui-routine-later"

/** Books the routine an agent offered (in the agent's chat); null outside an agent chat, where the card only displays. */
interface AgentRoutineOffers {
    /** True when the routine is booked (the same card again never books a second one). */
    fun create(offer: AgentRoutineOffer): Boolean
    fun created(offer: AgentRoutineOffer): Boolean
}

val LocalAgentRoutineOffers = staticCompositionLocalOf<AgentRoutineOffers?> { null }

/**
 * 0.2.3 (8) — the drafted e-mail / message (guest-1240/01 + 04, Grok Bot « Send / Discard »): To, subject, a few lines of
 * the body, then « Ignorer » and « Envoyer ». « Envoyer » only asks the agent to send it; its send tool asks the person
 * once more with the approval card (sends always ask, never « Toujours »). Nothing leaves from this card by itself.
 */
@Composable
fun AgentDraftCard(d: AgentDraft, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val haptics = LocalHapticFeedback.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(d.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(d.key) }
    var state by rememberSaveable(d.key) { mutableIntStateOf(com.jarves.mh.ui.f5.CardAnswerStore.choiceOf(answers?.get(answerKey))) }
    val sendWords = stringResource(R.string.v023_draft_send_message)
    CardShell(modifier, GENUI_DRAFT_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, if (state == 0) MascotMood.DONE else MascotMood.NEEDS_YOU, OutlawIcons.Mail, IosTileColors.indigo(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(
                d.subject ?: stringResource(R.string.v023_draft_title), style = IosType.headline, color = c.textPrimary,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        }
        d.to?.let { to ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.v023_draft_to), style = IosType.footnote, color = c.textSecondary)
                Spacer(Modifier.width(6.dp))
                Text(to, style = IosType.footnote.copy(textDirection = TextDirection.Content), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth().clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.04f)).padding(12.dp)) {
            Text(d.body, style = IosType.callout.copy(textDirection = TextDirection.Content), color = c.textSecondary, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        when (state) {
            -1 -> if (handler != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardCapsule(stringResource(R.string.v023_draft_ignore), filled = false, modifier = Modifier.weight(1f).testTag(GENUI_DRAFT_IGNORE_TAG)) {
                    state = 1; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(1))
                }
                CardCapsule(stringResource(R.string.v023_draft_send), filled = true, modifier = Modifier.weight(1f).testTag(GENUI_DRAFT_SEND_TAG)) {
                    if (handler.onAnswer(sendWords)) {
                        com.jarves.mh.ui.motion.OutlawHaptics.confirm(haptics)
                        state = 0; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0))
                    }
                }
            }
            else -> Text(
                stringResource(if (state == 0) R.string.v023_draft_sent else R.string.v023_draft_ignored),
                style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary,
            )
        }
    }
}

/** « En semaine · 08:30 », « Chaque jour · 08:30 », « Chaque lundi · 08:30 ». */
@Composable
fun routineCadence(r: AgentRoutineOffer): String = when (r.repeat) {
    ScheduleRepeat.WEEKDAYS -> stringResource(R.string.v023_cadence_weekdays, r.clock)
    ScheduleRepeat.WEEKLY -> stringResource(
        R.string.v023_cadence_weekly,
        java.time.DayOfWeek.of(r.dayOfWeek).getDisplayName(java.time.format.TextStyle.FULL, androidx.compose.ui.text.intl.Locale.current.platformLocale),
        r.clock,
    )
    else -> stringResource(R.string.v023_cadence_daily, r.clock)
}

/**
 * 0.2.3 (8) — the routine offer that closes the first-run (x-refs/videos/grokbot-onboarding, Hermes routines rows,
 * AGENT_SCREENS_023 #19–20): bold title, muted cadence, two lines of what it will do, « Pas maintenant » and
 * « Créer la routine ». It is booked as one of the agent's routines (its approvals asked like every routine).
 */
@Composable
fun AgentRoutineOfferCard(r: AgentRoutineOffer, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val offers = LocalAgentRoutineOffers.current
    val agent = LocalChatAgent.current
    val haptics = LocalHapticFeedback.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val answerKey = remember(r.key) { com.jarves.mh.ui.f5.CardAnswerStore.questionKey(r.key) }
    var state by rememberSaveable(r.key) {
        mutableIntStateOf(if (offers?.created(r) == true) 0 else com.jarves.mh.ui.f5.CardAnswerStore.choiceOf(answers?.get(answerKey)))
    }
    val cadence = routineCadence(r)
    CardShell(modifier, GENUI_ROUTINE_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, if (state == 0) MascotMood.DONE else MascotMood.NEEDS_YOU, OutlawIcons.Clock, IosTileColors.indigo(c.isDark))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(r.title, style = IosType.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(cadence, style = IosType.footnote, color = c.textSecondary, maxLines = 1)
            }
        }
        Text(r.prompt, style = IosType.callout.copy(textDirection = TextDirection.Content), color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when (state) {
            -1 -> if (offers != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardCapsule(stringResource(R.string.v023_routine_not_now), filled = false, modifier = Modifier.weight(1f).testTag(GENUI_ROUTINE_LATER_TAG)) {
                    state = 1; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(1))
                }
                CardCapsule(stringResource(R.string.v023_routine_create), filled = true, modifier = Modifier.weight(1f).testTag(GENUI_ROUTINE_CREATE_TAG)) {
                    if (offers.create(r)) {
                        com.jarves.mh.ui.motion.OutlawHaptics.confirm(haptics)
                        state = 0; answers?.put(answerKey, com.jarves.mh.ui.f5.CardAnswerStore.choice(0))
                    }
                }
            }
            else -> Text(
                if (state == 0) stringResource(R.string.v023_routine_created, cadence) else stringResource(R.string.v023_routine_later),
                style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary,
            )
        }
    }
}
