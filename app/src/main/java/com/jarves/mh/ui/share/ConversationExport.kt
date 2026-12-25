package com.jarves.mh.ui.share

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.context.SecretRedaction

/**
 * B4.4 gap #10 (GAPS.md: « CLI chats cannot be exported »): a conversation as readable text, Markdown or a PDF, the same
 * for every engine. Only what was said is kept, in order: the person's messages and the agent's answers, who spoke on
 * every turn. Left out: the welcome line, Outlaw's own automatic lines and empty answers. Keys and secret-looking values
 * are masked ([SecretRedaction]). Pure, so every shape is pinned on the JVM; the PDF and the share sheet are
 * [ConversationShare]'s.
 */
object ConversationExport {
    enum class Format(val extension: String, val mime: String) {
        TEXT("txt", "text/plain"),
        MARKDOWN("md", "text/markdown"),
        PDF("pdf", "application/pdf"),
    }

    /** Who spoke, in the person's language; [speaker] writes a plain-text speaker line (« Toi : » with its NBSP in French). */
    data class Labels(val you: String, val agent: String, val speaker: (String) -> String = { "$it:" }, val untitled: String = "Conversation")

    data class Line(val fromUser: Boolean, val author: String, val text: String)

    private const val MAX_NAME = 80

    fun lines(messages: List<ChatMessage>, labels: Labels): List<Line> = messages
        .filter { !it.welcome && !it.auto && it.text.isNotBlank() }
        .map { m -> Line(m.fromUser, if (m.fromUser) labels.you else labels.agent, SecretRedaction.redact(readable(com.jarves.mh.outlaw.smartui.SmartUi.stripAnswerHead(m.text)).trim())) }

    /** The message as it reads in an export: an agent's ```outlaw-ui block reads as its text, never as raw JSON (B4.4 D). */
    internal fun readable(text: String): String = com.jarves.mh.outlaw.smartui.SmartUi.asText(text)

    fun markdown(title: String, lines: List<Line>, labels: Labels? = null): String = buildString {
        append("# ").append(title.trim().ifEmpty { labels?.untitled ?: "Conversation" }).append('\n')
        for (l in lines) {
            append('\n').append("**").append(l.author).append("**").append("\n\n")
            append(l.text).append('\n')
        }
    }

    fun text(title: String, lines: List<Line>, labels: Labels? = null): String = buildString {
        append(title.trim().ifEmpty { labels?.untitled ?: "Conversation" }).append('\n')
        val speaker = labels?.speaker ?: { s: String -> "$s :".replace(" :", "\u00A0:") }
        for (l in lines) {
            append('\n').append(speaker(l.author)).append('\n')
            append(plain(l.text)).append('\n')
        }
    }

    /** Markdown marks dropped for plain text (bold, headings, fences); the words and the code itself stay. */
    internal fun plain(md: String): String = md.lines().filterNot { it.trimStart().startsWith("```") }.joinToString("\n") { line ->
        line.replace(Regex("^#{1,6}\\s+"), "").replace("**", "").replace("__", "")
    }

    /** A file name for [title] in [format]: letters, digits, spaces turned into dashes; « conversation » when empty. */
    fun fileName(title: String, format: Format): String {
        val base = title.trim().map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else ' ' }.joinToString("")
            .trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString("-").take(MAX_NAME).trim('-')
        return "${base.ifEmpty { "conversation" }}.${format.extension}"
    }
}
