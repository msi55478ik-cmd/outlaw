package com.jarves.mh.ui

import androidx.annotation.StringRes
import com.jarves.mh.R
import com.jarves.mh.hooks.AgyDemanderGate
import com.jarves.mh.model.AgentKind

/**
 * L6: the sign-in mode note, per engine. Claude Code and the ACP engines (Cursor, Copilot) start new projects in
 * « Demander »; agy starts in Auto until its ask mode is proven ([AgyDemanderGate.requestModeProven]), then the same
 * « Demander » note applies.
 */
@StringRes
internal fun signinModeNoteRes(agent: AgentKind): Int =
    if (agent == AgentKind.ANTIGRAVITY && !AgyDemanderGate.requestModeProven) R.string.d04_signin_mode_note else R.string.d04_signin_mode_note_ask
