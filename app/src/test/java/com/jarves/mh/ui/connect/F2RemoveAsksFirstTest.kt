package com.jarves.mh.ui.connect

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.ConnectorStatus
import com.jarves.mh.outlaw.connect.CustomConnector
import com.jarves.mh.outlaw.connect.MailAccount
import com.jarves.mh.outlaw.connect.MailPreset
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 / audit B #13 (P1): « Déconnecter » (a key, a mailbox, an MCP server) and « Supprimer » (a custom connector) erased
 * the secret on one tap. Each now asks first, naming the service; « Annuler » erases nothing.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F2RemoveAsksFirstTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private class Rec : ConnectorActions by ConnectorActions.None {
        val calls = mutableListOf<String>()
        override fun disconnect(id: ConnectorId) { calls += "key:" + id.name }
        override fun removeMail(accountId: String) { calls += "mail:$accountId" }
        override fun removeMcp(name: String) { calls += "mcp:$name" }
    }

    private val ctx get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun disconnectTitle(name: String) = ctx.getString(com.jarves.mh.R.string.f2_confirm_disconnect_title, name)

    private fun confirmShown(title: String) {
        assertTrue("the question names it: $title", compose.onAllNodes(hasText(title), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
    private fun tap(tag: String) { compose.onNode(hasTestTag(tag), useUnmergedTree = true).performClick(); compose.waitForIdle() }

    private fun askedThenErased(tapErase: () -> Unit, title: String, calls: () -> List<String>, expected: String) {
        tapErase()
        assertEquals("one tap erases nothing", emptyList<String>(), calls())
        confirmShown(title)
        tap(REMOVE_CONFIRM_CANCEL_TAG)
        assertEquals("« Annuler » erases nothing", emptyList<String>(), calls())
        assertEquals(0, compose.onAllNodes(hasTestTag(REMOVE_CONFIRM_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        tapErase()
        tap(REMOVE_CONFIRM_OK_TAG)
        assertEquals(listOf(expected), calls())
    }

    @Test fun disconnectingAKeyAsksFirst() {
        val rec = Rec()
        compose.setContent { ScreenshotFrame(true) { ConnectorDetailScreen(ConnectorId.NOTION, ConnectorStatus(true), ConnectorsUi(statuses = mapOf(ConnectorId.NOTION to ConnectorStatus(true))), rec, onBack = {}) } }
        compose.waitForIdle()
        askedThenErased({ compose.onNodeWithTag("connector_disconnect").performScrollTo().performClick(); compose.waitForIdle() }, disconnectTitle("Notion"), { rec.calls }, "key:NOTION")
    }

    @Test fun disconnectingAMailboxAsksFirst() {
        val rec = Rec()
        val mail = MailAccount("m1", "Gmail", "guest.outlaw@gmail.com", "Guest", "guest.outlaw@gmail.com", "imap.gmail.com", smtpHost = "smtp.gmail.com", passwordRef = "vault:connect/mail-m1", provider = MailPreset.GMAIL)
        compose.setContent { ScreenshotFrame(true) { ConnectorDetailScreen(ConnectorId.MAIL, null, ConnectorsUi(mailAccounts = listOf(mail)), rec, onBack = {}) } }
        compose.waitForIdle()
        askedThenErased({
            compose.onAllNodes(hasText("Déconnecter"), useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
            compose.onAllNodes(hasText("Déconnecter"), useUnmergedTree = true)[0].performScrollTo().performClick(); compose.waitForIdle()
        }, disconnectTitle("guest.outlaw@gmail.com"), { rec.calls }, "mail:m1")
    }

    @Test fun removingAnMcpServerAsksFirst() {
        val rec = Rec()
        compose.setContent { ScreenshotFrame(true) { ConnectorDetailScreen(ConnectorId.MCP_SERVER, null, ConnectorsUi(mcpServers = listOf("context7" to true)), rec, onBack = {}) } }
        compose.waitForIdle()
        askedThenErased({ compose.onAllNodes(hasText("Déconnecter"), useUnmergedTree = true)[0].performScrollTo().performClick(); compose.waitForIdle() },
            disconnectTitle("context7"), { rec.calls }, "mcp:context7")
    }

    @Test fun deletingACustomConnectorAsksFirst() {
        val removed = mutableListOf<String>()
        val x = CustomConnector("api-example-com", "Factures", "https://api.example.com", "X-Api-Key", "", 0L)
        compose.setContent { ScreenshotFrame(true) { CustomConnectorPage(listOf(x), busy = false, message = null, onSave = {}, onTest = {}, onRemove = { removed += "custom:" + it.slug }, onBack = {}) } }
        compose.waitForIdle()
        askedThenErased({ compose.onNodeWithTag("custom_delete_api-example-com").performScrollTo().performClick(); compose.waitForIdle() },
            ctx.getString(com.jarves.mh.R.string.f2_confirm_delete_title, "Factures"), { removed }, "custom:api-example-com")
    }
}
