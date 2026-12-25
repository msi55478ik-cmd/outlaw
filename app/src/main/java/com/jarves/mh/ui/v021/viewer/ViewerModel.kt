package com.jarves.mh.ui.v021.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import java.io.File

/**
 * OUTLAW 0.2.1 n°18, 19, 24 (lane V, « Résultats »): what Antigravity shows in its side panel, on a phone a full-screen
 * viewer over the conversation — a whole reply rendered, a PDF read in the app, a web page opened from the thread, a chart
 * drawn big. Images keep the thread's own lightbox (one media plan, TurnMediaRegistry), which gains « Commenter » (n°23).
 */
sealed interface ViewerContent {
    /** One reply of the agent, rendered (Markdown, tables, code), with « Partager » and « Exporter en PDF ». */
    data class Reply(val markdown: String) : ViewerContent

    /** A PDF read in the app (pages one under the other), « Partager » and « Ouvrir avec une autre app ». */
    data class Pdf(val file: File, val name: String) : ViewerContent

    /** A web address tapped in the thread, in the built-in browser. */
    data class Web(val url: String) : ViewerContent

    /** An ```outlaw-chart``` block, drawn big with its values listed. */
    data class Chart(val spec: ChartSpec) : ViewerContent
}

/** The one viewer of a conversation: [current] is what is open (null: closed). */
class ResultViewerState {
    var current: ViewerContent? by mutableStateOf(null)
        private set

    fun open(content: ViewerContent) { current = content }

    fun close() { current = null }
}

/** Provided by [V021ViewerHost]; null outside a conversation (then nothing offers to open full screen). */
val LocalResultViewer = staticCompositionLocalOf<ResultViewerState?> { null }

/**
 * n°23: puts a quote in the conversation's composer WITHOUT sending it and without stopping the agent (the person reads
 * it, adds to it, sends when they want). Provided by [V021ViewerHost]; null when there is no composer to write into.
 */
typealias ComposerQuote = (String) -> Unit

val LocalComposerQuote = staticCompositionLocalOf<ComposerQuote?> { null }

/** How a quote joins what the person already typed: after it, on its own paragraph. */
object ComposerQuotes {
    fun insert(draft: String, quote: String): String {
        val q = quote.trim()
        if (q.isEmpty()) return draft
        val d = draft.trimEnd()
        return if (d.isEmpty()) "$q\n" else "$d\n\n$q\n"
    }
}

/** Which viewer a file opens in (null: as before — an image its lightbox, anything else another app). */
object ViewerRouting {
    fun forFile(file: File, name: String = file.name): ViewerContent? = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> ViewerContent.Pdf(file, name)
        else -> null
    }
}
