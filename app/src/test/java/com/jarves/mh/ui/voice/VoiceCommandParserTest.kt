package com.jarves.mh.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** V1: the four commands and their close variants match; anything else — including near-misses — is not a command. */
class VoiceCommandParserTest {
    @Test fun frenchVariantsAccentAndCaseInsensitive() {
        listOf("autorise", "Autorise", "AUTORISE.", "Autorisé", "autoriser", "J'autorise", "j’autorise !", "oui, autorise", "autorise-le", "  autorise  ")
            .forEach { assertEquals(it, VoiceCommand.ALLOW, VoiceCommandParser.parse(it)) }
        listOf("refuse", "Refusé", "refuser", "Je refuse", "refuse-la", "non refuse")
            .forEach { assertEquals(it, VoiceCommand.DENY, VoiceCommandParser.parse(it)) }
        listOf("stop", "Stop !", "arrête", "Arrêter", "arrête-toi", "stoppe")
            .forEach { assertEquals(it, VoiceCommand.STOP, VoiceCommandParser.parse(it)) }
        listOf("reprends", "Reprend", "reprendre", "continue", "Continuez")
            .forEach { assertEquals(it, VoiceCommand.RESUME, VoiceCommandParser.parse(it)) }
    }

    @Test fun nearMissesAreNotCommands() {
        listOf(
            "autorise toujours", "toujours autoriser", "autorise tout", "n'autorise pas", "je n'autorise pas",
            "autorisation", "autorise la commande rm -rf", "ne refuse pas", "refuse pas", "mode auto", "passe en auto",
            "passe en mode auto", "stop pas", "ne t'arrête pas", "arrête de refuser", "autorise et continue",
            "autorisé ?? peut-être", "résume", "résumé", "auto", "oui", "ok", "d'accord", "vas-y", "", "   ",
            "Peux-tu autoriser l'accès réseau pour npm install ?",
        ).forEach { assertNull(it, VoiceCommandParser.parse(it)) }
    }

    @Test fun resumeIsEnglishOnlyBecauseResumeMeansSummariseInFrench() {
        assertNull(VoiceCommandParser.parse("résume", frenchUi = true))
        assertEquals(VoiceCommand.RESUME, VoiceCommandParser.parse("resume", frenchUi = false))
        assertEquals(VoiceCommand.ALLOW, VoiceCommandParser.parse("Allow", frenchUi = false))
        assertEquals(VoiceCommand.DENY, VoiceCommandParser.parse("deny", frenchUi = false))
    }

    @Test fun normalize() {
        assertEquals("j autorise", VoiceCommandParser.normalize("  J’Autorisé  "))
        assertEquals("arrete toi", VoiceCommandParser.normalize("Arrête-toi !"))
    }
}
