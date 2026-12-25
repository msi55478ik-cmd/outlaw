package com.jarves.mh.outlaw.connect

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.connect.CONNECTORS_NEEDED_TAG
import com.jarves.mh.ui.connect.CONNECT_MISSING_NOTE_TAG
import com.jarves.mh.ui.connect.ConnectorAssociateCard
import com.jarves.mh.ui.connect.ConnectorsNeededCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 lot V: several connectors on one card, sign-in pages, one companion, 3 apps max, expired / missing right. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Connect020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun oneCardListsSeveralConnectors() {
        val r = AgentConnectBrief.parseBlocks("""{"connectors":["mail","google_calendar","nope","mail"],"why":"Pour ton planning"}""")
        assertEquals(listOf(ConnectorId.MAIL, ConnectorId.GOOGLE_CALENDAR), r.map { it.id })
        assertEquals(1, AgentConnectBrief.parseBlocks("""{"connector":"github","why":"x"}""").size)
        compose.setContent { ScreenshotFrame(false) { ConnectorsNeededCard(r) } }
        compose.onNodeWithTag(CONNECTORS_NEEDED_TAG).assertExists()
        compose.onNodeWithText("2 services à connecter").assertExists()
    }

    @Test fun signInPageOfAKnownServiceSuggestsItsConnector() {
        assertEquals(ConnectorId.GITHUB, ConnectorHints.forPage("https://github.com/login") { false })
        assertNull(ConnectorHints.forPage("https://github.com/login") { it == ConnectorId.GITHUB })
        assertNull(ConnectorHints.forPage("https://github.com/torvalds") { false })
        assertNull(ConnectorHints.forPage("https://example.com/login") { false })
        assertTrue(ConnectorHints.hint(ConnectorId.GITHUB).contains("outlaw-connect"))
    }

    @Test fun oneCompanionAfterTheFirstConnector() {
        assertEquals(ConnectorId.GOOGLE_CALENDAR, ConnectorPairs.next(setOf(ConnectorId.MAIL)))
        assertNull(ConnectorPairs.next(emptySet()))
        assertNull(ConnectorPairs.next(setOf(ConnectorId.MAIL, ConnectorId.GITHUB)))
        val brief = AgentConnectBrief.compose(listOf(ConnectorId.GITHUB), null)
        assertTrue(brief.contains("3 applis au plus"))
    }

    @Test fun expiredSaysReconnectMissingRightSaysItWillNotBeEnough() {
        val e = AgentConnectBrief.parseBlock("""{"connector":"notion","access":"expired"}""")!!
        assertEquals(AgentConnectBrief.Access.EXPIRED, e.access)
        val m = AgentConnectBrief.parseBlock("""{"connector":"notion","access":"missing_right"}""")!!
        compose.setContent { ScreenshotFrame(false) { androidx.compose.foundation.layout.Column {
            ConnectorAssociateCard(ConnectorId.NOTION, "", access = e.access)
            ConnectorAssociateCard(ConnectorId.GITHUB, "", access = m.access)
        } } }
        compose.onNodeWithText("Reconnecter").assertExists()
        compose.onNodeWithTag(CONNECT_MISSING_NOTE_TAG).assertExists()
    }
}
