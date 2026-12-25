package com.jarves.mh.ui

import com.jarves.mh.ui.myagents.isSmallTalk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 item 4 (Grok Bot list): a greeting is never an agent's subtitle; the last real request or the status is. */
class V022AgentsGrokTest {
    @Test fun greetingsAreSmallTalk() {
        listOf("salut", "Salut !", "bonjour", "Hello", "coucou 👋", "salut ça va ?", "merci", "привет", "你好", "مرحبا", "नमस्ते", "hey there").forEach {
            assertTrue(it, isSmallTalk(it))
        }
    }

    @Test fun realRequestsAreNot() {
        listOf("Salut, corrige le test de connexion", "Fais-moi un site pour le resto", "bonjour peux-tu lire main.py", "Résume ce PDF").forEach {
            assertFalse(it, isSmallTalk(it))
        }
    }
}
