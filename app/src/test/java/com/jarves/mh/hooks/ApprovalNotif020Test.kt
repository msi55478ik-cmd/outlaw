package com.jarves.mh.hooks

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.0 CO « notifications d'approbation » : the background notification says what the in-chat card says —
 * « Jules veut lancer une commande » (agent name + action as a verb, never the tool id), the exact command as its body.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ApprovalNotif020Test {
    private val tmp: File = Files.createTempDirectory("co020notif").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private fun post(n: ApprovalNotice): Notification {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ApprovalNotifier(app) { tmp }.execute(listOf(ApprovalNoticeCommand.Post(n)))
        return shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(n.notificationId)
    }

    @Test fun titleNamesTheAgentAndTheActionNeverTheTool() {
        val n = post(ApprovalNotice("demo__1", 5151, "npm install", "npm install", "p1", "c1", preset = "Jules", kind = ActionKind.INSTALL_IN_PROOT))
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        assertEquals("Jules veut installer des paquets dans le projet", title)
        assertEquals("npm install", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test fun commandWithoutClassifierReadsLancerUneCommande() {
        val n = post(ApprovalNotice("demo__2", 5252, "ls -la", "ls -la", "p1", "c1", preset = "Jules"))
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        assertEquals("Jules veut lancer une commande", title)
        assertFalse(title, "run_command" in title)
    }

    @Test fun plannerCarriesTheKind() {
        val planner = ApprovalNoticePlanner()
        fun pending(id: String, kind: ApprovalKind, ask: ActionKind? = null) = ApprovalProtocol.Pending(
            ApprovalRequest(id = id, tool = "run_command", kind = kind, summary = "", commandOrPath = "x", createdAt = 1L), "demo", null, askKind = ask,
        )
        val out = planner.update(
            listOf(pending("demo__a", ApprovalKind.FILE_EDIT), pending("demo__b", ApprovalKind.COMMAND, ActionKind.NETWORK), pending("demo__c", ApprovalKind.COMMAND)),
            appVisible = false,
        ) { ApprovalTarget("p1", "c1", "Jules") }
        val kinds = out.filterIsInstance<ApprovalNoticeCommand.Post>().associate { it.notice.requestId to it.notice.kind }
        assertEquals(ActionKind.EDIT_IN_PROJECT, kinds["demo__a"])
        assertEquals(ActionKind.NETWORK, kinds["demo__b"])
        assertEquals(ActionKind.OTHER, kinds["demo__c"])
    }
}
