package com.jarves.mh.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/**
 * OUTLAW 0.2.0 lot G1 « mode sombre aligné » (Guest's own Muse dark captures muse-17/18/19 — agent side only, Guest 11:55):
 * an agent's or a group's chat in dark is pure black, its label under the mascot #181818, the agent's bubble #303030, the
 * header's round buttons #2A2A2A. The secondary and tertiary text step up to #9A9AA3 there so the hours and captions stay
 * AA on the #303030 bubble (4.7:1). The person's bubble keeps the agent's full colour. The main and code chats keep
 * Cosmic Carbon; the light palette is untouched.
 */
object AgentDark {
    // Design loop r15 (judge r14: two blacks — #000000 in the agent chat and the room, #0A0A0C everywhere else): one
    // near-black page for the whole app.
    val BACKGROUND = Color(0xFF0A0A0C)
    val LABEL = Color(0xFF181818)
    val BUBBLE = Color(0xFF303030)
    val ROUND_BUTTON = Color(0xFF2A2A2A)
    val TEXT_SECONDARY = Color(0xFF9A9AA3)

    /** The palette of an agent's chat: [base] itself in light, the black page and its greys in dark. */
    fun colors(base: OutlawColors): OutlawColors = if (!base.isDark) base else base.copy(
        background = BACKGROUND,
        textSecondary = TEXT_SECONDARY,
        textTertiary = TEXT_SECONDARY,
        info = TEXT_SECONDARY,
        codeBackground = Color(0xFF0E0E0E),
        sidebar = Color(0xFF111111),
    )
}

/** Gives [content] the agent chat's palette when [active] (an agent's or a group's chat) and the app is dark. */
@Composable
fun AgentChatPalette(active: Boolean, content: @Composable () -> Unit) {
    val base = OutlawTheme.colors
    if (!active || !base.isDark) {
        content()
        return
    }
    val c = remember(base) { AgentDark.colors(base) }
    CompositionLocalProvider(LocalOutlawColors provides c) {
        MaterialTheme(colorScheme = remember(c) { c.toM3() }, content = content)
    }
}
