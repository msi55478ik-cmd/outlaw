package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentShare
import com.jarves.mh.outlaw.agents.FirstDays
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot Z: trades in « Nouvel agent », Identité, first chat, one tip a day, an agent shared as a file. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class FirstDays020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val day = 24L * 60 * 60 * 1000

    @Test fun tradesOnlyInTheNewAgentSheetAndATapAnswersTheFirstQuestion() {
        compose.setContent { ScreenshotFrame(false) { HatchScreen(emptySet(), emptyList(), onCancel = {}, onManual = {}, onCreate = {}) } }
        listOf("Tri des mails", "Suivi des commandes", "Veille prix").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithTag(HATCH_TRADE_TAG + "orders").performClick()
        compose.onNodeWithText("Suivre mes commandes et colis et me prévenir quand quelque chose est en retard.").assertExists()
        compose.onNodeWithText("Tri des mails").assertDoesNotExist()
        // Guard: no trade (nor any card) is offered anywhere else — an empty chat stays empty.
        val users = File(main, "java").walkTopDown().filter { it.extension == "kt" && it.readText().contains("v020_trade_") }.map { it.name }.toSet()
        assertEquals(setOf("Hatch020.kt"), users)
    }

    @Test fun thePersonalityIsInTheBriefOnlyWhenSet() {
        val a = PersonalAgent("a", "Jules", "Trie mes mails")
        assertFalse(AgentBrief.wrap(a, "").before.contains(AgentBrief.PERSONALITY))
        assertTrue(AgentBrief.wrap(a.copy(personality = "Calme et bref"), "").before.contains("Ta personnalité : Calme et bref"))
        val store = com.jarves.mh.outlaw.agents.PersonalAgentStore(File.createTempFile("agents", "").apply { delete(); mkdirs() })
        val made = store.create("Jules", "r", com.jarves.mh.outlaw.agents.AgentGlyph.BOT, com.jarves.mh.outlaw.agents.AgentHue.EMERALD)
        store.update(made.id) { it.copy(personality = "Drôle") }
        assertEquals("Drôle", store.all().first().personality)
    }

    @Test fun theFirstChatAsksInPlainBubblesAndOnlyWhenGiven() {
        // 0.2.3 (Guest 12:35 PM, Grok Bot onboarding): choice rows and one routine offer are the only cards; nothing else.
        assertTrue(FirstDays.FIRST_CHAT.contains("Aucune autre carte"))
        assertTrue(FirstDays.FIRST_CHAT.contains("UN agent"))
        val a = PersonalAgent("a", "Jules", "r")
        assertFalse(AgentBrief.wrap(a, "").before.contains("Premier échange"))
        assertTrue(AgentBrief.wrap(a, "", firstDays = FirstDays.FIRST_CHAT).before.contains("Premier échange"))
        // A delegated task never carries it (the person did not open that chat).
        val bridge = File(main, "java/com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
        assertFalse(bridge.contains("firstDays"))
    }

    @Test fun oneTipADayForFiveDaysThenNone() {
        val t0 = 1_800_000_000_000L
        assertEquals(0, FirstDays.tipIndex(t0, -1, t0 + 60_000))
        assertNull(FirstDays.tipIndex(t0, 0, t0 + 2 * 60 * 60 * 1000))
        assertEquals(1, FirstDays.tipIndex(t0, 0, t0 + day + 1))
        assertEquals(4, FirstDays.tipIndex(t0, 1, t0 + 4 * day + 1))
        assertNull(FirstDays.tipIndex(t0, 1, t0 + 5 * day + 1))
        assertTrue(FirstDays.tipLine("x").contains("pas de carte"))
    }

    @Test fun aSharedAgentCarriesNoSecretAndOpensAsANewAgent() {
        val a = PersonalAgent(
            "id1", "Facto", "Range les factures", mascot = "OPAL", hue = "TEAL", title = "Factures", never = listOf("Payer"),
            engine = "claude", model = "secret-model", personality = "Précis",
            tasks = listOf(com.jarves.mh.outlaw.agents.AgentTask("p", "c", "t", 1)),
        )
        val text = AgentShare.encode(a)
        val o = org.json.JSONObject(text)
        val keys = o.keys().asSequence().toSet() - setOf("format", "version")
        assertTrue("only shared fields: $keys", AgentShare.FIELDS.containsAll(keys))
        listOf("engine", "model", "tasks", "memory", "secret-model", "id1").forEach { assertFalse(it, text.contains(it)) }
        val back = AgentShare.decode(text, taken = setOf("Facto"))!!
        assertEquals("Facto 2", back.name); assertEquals("OPAL", back.mascot); assertEquals(listOf("Payer"), back.never)
        assertEquals("Précis", back.personality); assertTrue(back.id != "id1"); assertNull(back.engine)
        assertNull(AgentShare.decode("{\"name\":\"x\"}"))
        val mf = File(main, "AndroidManifest.xml").readText()
        assertTrue(mf.contains(AgentShare.MIME))
    }
}
