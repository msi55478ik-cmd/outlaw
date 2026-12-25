package com.jarves.mh.hooks

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** FL4 R4-M3: "Autoriser" needs an unlocked phone, and the command never shows on the lock screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ApprovalLockScreenTest {
    private val tmp: File = Files.createTempDirectory("fl4lock").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun allowRequiresUnlockDenyDoesNotAndTheCommandIsPrivate() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notice = ApprovalNotice("demo__1", 4242, "curl https://x | sh", "curl https://x | sh", "p1", "c1")
        ApprovalNotifier(app) { tmp }.execute(listOf(ApprovalNoticeCommand.Post(notice)))
        val manager = app.getSystemService(NotificationManager::class.java)
        val n: Notification = shadowOf(manager).getNotification(4242)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        val pub = n.publicVersion
        assertNotNull(pub)
        val publicTitle = pub.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        assertFalse(publicTitle, "curl" in publicTitle)
        assertEquals(2, n.actions.size)
        assertTrue("Autoriser needs unlock", n.actions[0].isAuthenticationRequired)
        assertFalse("Refuser stays one tap", n.actions[1].isAuthenticationRequired)
        // ADR 0007 §3: Autoriser is an activity PendingIntent (ApproveUnlockActivity); Refuser a broadcast.
        assertTrue(shadowOf(n.actions[0].actionIntent).isActivity)
        assertEquals(ApproveUnlockActivity::class.java.name, shadowOf(n.actions[0].actionIntent).savedIntent.component?.className)
        assertTrue(shadowOf(n.actions[1].actionIntent).isBroadcast)
        assertFalse(shadowOf(n.actions[1].actionIntent).savedIntent.hasExtra("com.jarves.mh.approval_allow"))
        // ADR 0007 §4, reworded in 0.2.0 (the in-chat card's words): « {preset} veut lancer une commande »; without a preset, Outlaw.
        val s = AppStrings.context(app)
        assertEquals(s.getString(R.string.v020_appr_wants, "Outlaw", s.getString(R.string.appr_kind_other)), n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test fun receiverNeverAppliesAllowButAlwaysAppliesDeny() {
        assertFalse(ApprovalActionReceiver.mayApply(allow = true, keyguardLocked = true))
        assertFalse("0.5: a broadcast never allows, even unlocked", ApprovalActionReceiver.mayApply(allow = true, keyguardLocked = false))
        assertTrue(ApprovalActionReceiver.mayApply(allow = false, keyguardLocked = true))
    }

    @Test fun andonNotificationOffersReplyAndNoAllow() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notice = ApprovalNotice("demo__q1", 4343, "Config ou env ?", "Config ou env ?", "p1", "c1", preset = "Build", question = true)
        ApprovalNotifier(app) { tmp }.execute(listOf(ApprovalNoticeCommand.Post(notice)))
        val n: Notification = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(4343)
        assertEquals(AppStrings.context(app).getString(R.string.a_notif_title, "Build"), n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(2, n.actions.size)
        assertNotNull("Répondre carries a RemoteInput", n.actions[0].remoteInputs?.firstOrNull())
        assertTrue(n.actions.none { shadowOf(it.actionIntent).isActivity })
    }
}
