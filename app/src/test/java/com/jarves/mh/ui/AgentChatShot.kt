package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jarves.mh.ui.theme.OutlawTheme

/** 0.2.0 G1: a shot of an agent's or a group's whole chat, on the page WorkspaceScreen gives it (pure black in dark). */
@Composable
internal fun agentChatShot(content: @Composable () -> Unit) = com.jarves.mh.ui.theme.AgentChatPalette(true) {
    Box(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) { content() }
}
