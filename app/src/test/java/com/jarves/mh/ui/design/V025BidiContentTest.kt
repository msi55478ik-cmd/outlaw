package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 0.2.5 ROOT STEER 3 — what a person or an agent wrote keeps its own direction: in the Arabic column, a French ticket,
 * comment, « À traiter » line or agent card is laid out left to right (TextDirection.Content via [forMessage]), and a
 * line that mixes the app's words with that content isolates the content ([bidiIsolate]). Every Text whose text is not
 * the app's own string (stringResource or a literal) in these screens must say so.
 */
class V025BidiContentTest {
    private val main = listOf(File("src/main/java/com/jarves/mh"), File("app/src/main/java/com/jarves/mh")).first { it.isDirectory }

    private fun calls(src: String): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        Regex("(?<![A-Za-z_.])Text\\(").findAll(src).forEach { m ->
            var i = m.range.last + 1; var depth = 1
            while (i < src.length && depth > 0) {
                when (src[i]) {
                    '(' -> depth++
                    ')' -> depth--
                    '"' -> { i++; while (i < src.length && src[i] != '"') { if (src[i] == '\\') i++; i++ } }
                }
                i++
            }
            out += src.substring(0, m.range.first).count { it == '\n' } + 1 to src.substring(m.range.first, i)
        }
        return out
    }

    private fun offenders(rel: String, within: String? = null): List<String> {
        var src = File(main, rel).readText()
        if (within != null) src = src.substringAfter(within).substringBefore("\n}\n")
        return calls(src).filter { (_, call) ->
            val arg = call.removePrefix("Text(").trimStart()
            // An if / else between two of the app's strings is the app's words (content inside them is isolated).
            val appWords = arg.startsWith("if (") && arg.substringBefore("style =").let { a -> a.contains("stringResource(") && a.contains("else stringResource(") }
            !appWords && !arg.startsWith("stringResource(") && !arg.startsWith("\"") &&
                "forMessage()" !in call && "TextDirection.Content" !in call
        }.map { (line, call) -> "$rel:$line ${call.take(60)}" }
    }

    @Test fun teamTicketsAndCommentsKeepTheirOwnDirection() =
        assertEquals(emptyList<String>(), offenders("ui/myagents/TeamWork025.kt"))

    @Test fun agentCardsKeepTheirOwnDirection() =
        assertEquals(emptyList<String>(), offenders("ui/myagents/AgentCardsUi.kt"))

    @Test fun mausBotsToDoListKeepsItsOwnDirection() =
        assertEquals(emptyList<String>(), offenders("ui/engines/MausBotEngine.kt", within = "fun MausBotInboxList("))

    @Test fun mixedLinesIsolateTheContent() {
        val iso = bidiIsolate("J’ai fini")
        assertEquals('\u2068', iso.first())
        assertEquals('\u2069', iso.last())
        val team = File(main, "ui/myagents/TeamWork025.kt").readText()
        val cards = File(main, "ui/myagents/AgentCardsUi.kt").readText()
        assert("bidiIsolate(it.text)" in team) { "the ticket's last comment is isolated in its footnote line" }
        assert("bidiIsolate(ask.question)" in cards) { "the folded ask line isolates the agent's question" }
        assert("stringResource(R.string.ab2_q_asks, bidiIsolate(agent.name))" in cards) { "an agent's name inside the app's words is isolated" }
    }
}
