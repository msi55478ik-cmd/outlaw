package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage

/**
 * Design loop r15 (judges r14 + r14b: the fit traded a cut line for 82–183 dp of white — it dropped whole exchanges): the
 * thread's versions for a fitted shot, longest first, in small steps — the first message shortened sentence by sentence (its
 * start kept whole, never a word cut), then the thread opening one message later, and so on. The shot keeps the first
 * version whose top line sits whole under the header, so the white above it is at most about one sentence.
 */
internal object V027Fit {
    private val end = Regex("[.!?؟:](?=\\s|$)|\\n")

    /** The prefixes of [text] that end on a sentence, longest first (the whole text first). */
    fun shorter(text: String): List<String> {
        if (text.contains("```")) return listOf(text)
        val cuts = end.findAll(text).map { it.range.last + 1 }.filter { it < text.trimEnd().length }.toList()
        return (listOf(text) + cuts.reversed().map { text.substring(0, it).trimEnd() }).filter { it.isNotBlank() }.distinct()
    }

    fun steps(messages: List<ChatMessage>, maxDrop: Int): List<List<ChatMessage>> = buildList {
        for (d in 0..maxDrop.coerceAtMost(messages.size - 1)) {
            val rest = messages.drop(d)
            val first = rest.first()
            shorter(first.text).forEach { t -> add(listOf(first.copy(text = t)) + rest.drop(1)) }
        }
    }.distinct()
}
