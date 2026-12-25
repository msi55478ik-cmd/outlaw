package com.jarves.mh.ui.v021

import androidx.compose.runtime.Composable

/**
 * OUTLAW 0.2.1: the agent's new in-thread blocks (Antigravity's cards in the conversation) drawn natively instead of as
 * code. MarkdownText asks [handles] for every closed fence before its code box; each 0.2.1 lane owns its own renderer
 * object in its own file (so three builders never edit one file), listed here once.
 */
interface FenceRenderer {
    /** True when this renderer draws the closed fence [language] / [code] (it must also be valid). */
    fun handles(language: String, code: String): Boolean

    /** Draws it; [scope] is the message id + block index (stable for the card's remembered state). */
    @Composable fun Render(language: String, code: String, scope: String?)
}

object V021Fences {
    private val renderers: List<FenceRenderer> by lazy { listOf(V021PluginFences, V021ViewerFences, V021TurnFences) }

    fun handles(language: String, code: String): Boolean = renderers.any { it.handles(language.trim().lowercase(), code) }

    @Composable
    fun Render(language: String, code: String, scope: String?) {
        val lang = language.trim().lowercase()
        renderers.firstOrNull { it.handles(lang, code) }?.Render(lang, code, scope)
    }
}
