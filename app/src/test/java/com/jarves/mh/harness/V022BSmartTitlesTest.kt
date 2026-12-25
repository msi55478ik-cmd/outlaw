package com.jarves.mh.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.2 E: greetings never name a conversation (7 languages); the first real request does, in ≤ 6 words. */
class V022BSmartTitlesTest {
    @Test fun greetingsInEveryLanguage() {
        for (g in listOf("Salut", "salut ça va ?", "Bonjour !", "coucou 👋", "Hello", "hi there", "hey, how are you?", "good morning",
            "Hola", "¿qué tal?", "buenos días", "مرحبا", "السلام عليكم", "أهلاً!", "नमस्ते", "आप कैसे हो?", "Привет!", "Здравствуйте", "как дела?",
            "你好", "您好！", "嗨", "在吗？", "")) assertTrue("« $g »", SmartTitles.isGreeting(g))
    }

    @Test fun requestsAreNotGreetings() {
        for (r in listOf("Salut, fais-moi une appli de recettes", "hi can you fix the login bug", "Crée un site pour mon resto", "帮我写一个登录页面",
            "Привет, исправь сборку", "مرحبا، أصلح الخطأ")) assertFalse("« $r »", SmartTitles.isGreeting(r))
    }

    @Test fun aTitleFromTheFirstRealRequest() {
        assertNull(SmartTitles.fromPrompt("Salut !"))
        assertEquals("Fais-moi une appli de recettes", SmartTitles.fromPrompt("Salut ! Fais-moi une appli de recettes"))
        assertEquals("Corriger le bug de connexion", SmartTitles.fromPrompt("Peux-tu corriger le bug de connexion ?"))
        assertEquals("Fix the login crash on Android…", SmartTitles.fromPrompt("hi, can you fix the login crash on Android 15 please"))
        val t = SmartTitles.fromPrompt("Ajoute un mode sombre à toutes les pages de l'application et vérifie le contraste")!!
        assertTrue(t, t.removeSuffix("…").split(' ').size <= SmartTitles.MAX_WORDS)
    }

    @Test fun theHiddenFenceNamesItOnceAndIsStripped() {
        val answer = "Voilà le plan.\n```outlaw-title\nAppli de recettes Compose\n```"
        assertEquals("Appli de recettes Compose", SmartTitles.fromFence(answer))
        assertEquals("Voilà le plan.", SmartTitles.strip(answer))
        assertNull("a greeting title from the agent is ignored", SmartTitles.fromFence("```outlaw-title\nBonjour\n```"))
        assertTrue(SmartTitles.LANG in com.jarves.mh.outlaw.smartui.SmartUi.NOTE_ALL)
    }

    @Test fun theChatIsRetitledFromAGreetingAndTheFenceIsHidden() {
        val host = java.io.File("src/main/java/com/jarves/mh/ui/VmSessionHost.kt").readText()
        assertTrue("SmartTitles.fromPrompt(prompt)" in host && "greetingTitled" in host)
        val md = java.io.File("src/main/java/com/jarves/mh/ui/MarkdownText.kt").readText()
        assertTrue("the fence is never drawn", "SmartTitles.LANG" in md)
    }
}
