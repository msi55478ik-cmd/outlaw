package com.jarves.mh.ui.myagents

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.PersonalAgent
import java.text.DateFormat
import java.util.Date

const val AGENTS_MAIN_CARD_TAG = "ab2-main-agent-card"
const val AGENTS_HIDDEN_ROW_TAG = "ab2-hidden-agents"
/** 2.2 (code critic B1 R2 M3): Agents › « Archivés » (deleted agents' chats). */
const val AGENTS_ARCHIVED_ROW_TAG = "f22-archived-agents"

/** The small grey tag of an agent: its title, else the first part of a default « Spécialité · rôle ». */
fun agentTag(agent: PersonalAgent): String? =
    agent.title?.trim()?.takeIf { it.isNotEmpty() } ?: agent.role.substringBefore(" · ", "").trim().takeIf { it.isNotEmpty() && it.length <= 24 }

/** The one-line tagline of an agent: its role without the tag in front. */
fun agentTagline(agent: PersonalAgent): String =
    agent.role.let { r -> if (r.contains(" · ") && agentTag(agent) == r.substringBefore(" · ").trim()) r.substringAfter(" · ") else r }.trim()

/** The clock the agents' times read (screenshot tests pin it: a golden never drifts with the real clock). */
val LocalAgentClock = androidx.compose.runtime.staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/** 0.2.2 polish A1: « à l’instant », « 14:02 », « Hier », « mardi », « 31 oct. » ([com.jarves.mh.ui.design.RelativeTime]). */
@Composable
fun relativeTime(at: Long, now: Long = LocalAgentClock.current()): String =
    com.jarves.mh.ui.design.RelativeTime.format(at, now, com.jarves.mh.ui.design.relativeWords(), androidx.compose.ui.text.intl.Locale.current.platformLocale)
