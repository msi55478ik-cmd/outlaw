package com.jarves.mh.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Minor 3: generated chat titles. */
class ChatTitlesTest {
    @Test fun cleansTolerantly() {
        assertEquals("Page de connexion Firebase", ChatTitles.clean("\"Page de connexion Firebase\"\n"))
        assertEquals("Corriger le bug du panier", ChatTitles.clean("Titre : **Corriger le bug du panier.**"))
        assertEquals("Fix login crash", ChatTitles.clean("\n\n# fix login crash\nbecause the user asked"))
        assertNull(ChatTitles.clean("   \n  "))
        assertNull(ChatTitles.clean("\"\""))
    }

    @Test fun longAnswersAreCut() {
        val t = ChatTitles.clean("This is a very long title that the model wrote despite being asked for five words")!!
        assertEquals("This is a very long", t)
        val long = ChatTitles.clean("Supercalifragilisticexpialidocious-extra-long-identifier-name-here")!!
        assertTrue(long.length <= ChatTitles.MAX_CHARS)
    }

    @Test fun promptAsksForTheLanguage() {
        assertTrue(ChatTitles.prompt("crée une page", "Voici", french = true).contains("in French"))
        assertTrue(ChatTitles.prompt("x".repeat(5_000), "y", french = false).length < 2_700)
    }
}
