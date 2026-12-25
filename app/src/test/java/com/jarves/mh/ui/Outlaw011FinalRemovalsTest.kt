package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * Outlaw 0.1.1 final, items 9-11 (Guest's list after vc45): no « La conversation devient longue » card in the chat, no
 * Outlaw logo at the top of Réglages, the theme thumbnails read « Auto · Clair · Sombre ». RED on 8d521352.
 */
class Outlaw011FinalRemovalsTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun code(p: String) = File(main, "java/com/jarves/mh/$p").readText()

    @Test fun noLongConversationCard() {
        assertFalse(code("ui/ChatScreen.kt").contains("CompactHintCard"))
        assertFalse(code("ui/HarnessCards.kt").contains("fun CompactHintCard"))
        File(main, "res").listFiles { f -> f.name.startsWith("values") }!!.forEach { dir ->
            dir.listFiles()!!.forEach { assertFalse("${dir.name}/${it.name}", it.readText().contains("name=\"l4_hint_title\"")) }
        }
    }

    @Test fun noLogoAtTheTopOfReglages() {
        assertFalse(code("ui/SettingsScreen.kt").contains("SettingsHeroCell"))
        assertFalse(code("ui/settings/SettingsHero.kt").contains("fun SettingsHeroCell"))
    }

    @Test fun themeThumbnailsReadAutoClairSombre() {
        val fr = File(main, "res/values-fr/strings.xml").readText()
        fun v(n: String) = Regex("<string name=\"$n\">([^<]*)</string>").find(fr)!!.groupValues[1]
        assertEquals(listOf("Auto", "Clair", "Sombre"), listOf(v("theme_system"), v("theme_light"), v("theme_dark")))
    }
}
