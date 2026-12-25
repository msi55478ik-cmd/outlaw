package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentWake
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.2.0 X4: an agent's own wake-ups. [ensure] books the wake of a card once (the same card shown again returns the same
 * time, never a second routine); [cancel] removes it. A wake is a ONCE routine of the agent in this chat: it fires through
 * the same path as every routine (its approvals asked, never allowed by themselves).
 */
interface AgentWakes {
    /** The time the wake fires (epoch ms), or null when it was cancelled or could not be booked. */
    fun ensure(wake: AgentWake): Long?
    fun cancel(wake: AgentWake)
    fun cancelled(wake: AgentWake): Boolean
}

val LocalAgentWakes = staticCompositionLocalOf<AgentWakes?> { null }

const val AGENT_WAKE_TAG = "v020-agent-wake"
const val AGENT_WAKE_CANCEL_TAG = "v020-agent-wake-cancel"

/** Books wakes in the app's [schedules] for [projectId]/[chatId]; which card made which routine is kept in [prefs]. */
class ScheduleWakes(
    private val prefs: android.content.SharedPreferences,
    private val schedules: com.jarves.mh.outlaw.run.Schedules,
    private val projectId: String,
    private val chatId: String,
    private val agentId: String?,
    private val agentName: String,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> java.time.ZoneId = java.time.ZoneId::systemDefault,
) : AgentWakes, AgentRoutineOffers {
    private fun k(w: AgentWake) = chatId + "/" + w.key
    private fun k(r: com.jarves.mh.outlaw.agents.AgentRoutineOffer) = chatId + "/" + r.key

    /** 0.2.3 (8): the routine an agent offered becomes one of its routines in this chat (asked like every routine). */
    override fun create(offer: com.jarves.mh.outlaw.agents.AgentRoutineOffer): Boolean {
        if (created(offer)) return true
        val s = runCatching {
            schedules.add(
                projectId, chatId, offer.title, offer.prompt, com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER,
                offer.hour, offer.minute, offer.repeat, dayOfWeek = offer.dayOfWeek, agentId = agentId, origin = "agent-offer",
            )
        }.getOrNull() ?: return false
        prefs.edit().putString(k(offer), s.id).apply()
        return true
    }

    override fun created(offer: com.jarves.mh.outlaw.agents.AgentRoutineOffer): Boolean = prefs.getString(k(offer), null) != null

    override fun ensure(wake: AgentWake): Long? {
        prefs.getString(k(wake), null)?.let { v ->
            val parts = v.split('|')
            return if (parts.getOrNull(0) == "x") null else parts.getOrNull(1)?.toLongOrNull()
        }
        val at = java.time.Instant.ofEpochMilli(now() + wake.minutes * 60_000L).atZone(zone())
        val s = runCatching {
            schedules.add(
                projectId, chatId, agentName + " · " + wake.why.take(40), wake.why, com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER,
                at.hour, at.minute, com.jarves.mh.outlaw.run.ScheduleRepeat.ONCE, agentId = agentId,
            )
        }.getOrNull() ?: return null
        val time = s.nextAt ?: return null
        prefs.edit().putString(k(wake), s.id + "|" + time).apply()
        return time
    }

    override fun cancel(wake: AgentWake) {
        val id = prefs.getString(k(wake), null)?.split('|')?.getOrNull(0)
        if (id != null && id != "x") schedules.remove(id)
        prefs.edit().putString(k(wake), "x").apply()
    }

    override fun cancelled(wake: AgentWake): Boolean = prefs.getString(k(wake), null)?.startsWith("x") == true
}

/** « Jules revient à 14:30 · Annuler » — a quiet centred line in the thread, never a card. */
@Composable
fun AgentWakeLine(wake: AgentWake, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val wakes = LocalAgentWakes.current ?: return
    val name = LocalChatAgent.current?.name ?: stringResource(R.string.app_name)
    var at by remember(wake.key) { mutableStateOf<Long?>(null) }
    var gone by remember(wake.key) { mutableStateOf(wakes.cancelled(wake)) }
    var tried by remember(wake.key) { mutableStateOf(false) }
    LaunchedEffect(wake.key) { if (!gone) at = wakes.ensure(wake); tried = true }
    // Gauntlet R2 (code S3): no « Jules reviendra » when the comeback could not be planned (too many routines).
    if (tried && at == null && !gone) return
    val time = at?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalTime() }
    Row(
        modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).padding(vertical = 4.dp)
            .clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f)).padding(start = 12.dp).testTag(AGENT_WAKE_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Clock, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        val text = when {
            gone -> stringResource(R.string.v020_wake_cancelled)
            time != null -> stringResource(R.string.v020_wake_line, name, java.lang.String.format(java.util.Locale.ROOT, "%02d:%02d", time.hour, time.minute))
            else -> stringResource(R.string.v020_wake_later, name)
        }
        Text(text, style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp))
        if (!gone && time != null) {
            Text(
                stringResource(R.string.action_cancel),
                style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textPrimary,
                modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { wakes.cancel(wake); gone = true }
                    .padding(horizontal = 12.dp, vertical = 15.dp).testTag(AGENT_WAKE_CANCEL_TAG),
            )
        } else Spacer(Modifier.width(10.dp))
    }
}
