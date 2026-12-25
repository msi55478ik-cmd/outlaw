package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Outlaw 0.1.1 final, item 12 (Guest: « aucun texte d'erreur brut, nulle part »): no chat surface draws an engine's raw
 * words — not on a card, not behind « Détails », not in a step. They travel only in « Copier le journal ». RED on
 * 8d521352 (InterruptionCard's « Détails » and the account card drew AgyErrorText).
 */
class Outlaw011NoRawErrorTextTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun noChatSurfaceDrawsRawEngineWords() {
        val files = listOf("ui/ChatScreen.kt", "ui/AccountBlockCard.kt", "ui/HarnessCards.kt", "ui/ReconnectFold.kt", "ui/ChatPolishB2.kt")
        val hits = files.flatMap { f ->
            File(main, "java/com/jarves/mh/$f").readLines().mapIndexedNotNull { i, l ->
                val code = l.substringBefore("//")
                if (("AgyErrorText(" in code && "fun AgyErrorText(" !in code) || Regex("""Text\(\s*[a-zA-Z.]*\.raw\b""").containsMatchIn(code)) "$f:${i + 1}" else null
            }
        }
        assertEquals("raw engine words drawn at: $hits", emptyList<String>(), hits)
    }
}
