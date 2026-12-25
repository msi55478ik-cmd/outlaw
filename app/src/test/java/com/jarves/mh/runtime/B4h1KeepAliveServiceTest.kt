package com.jarves.mh.runtime

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

/**
 * b4h1 (Guest 2026-10-28 20:29:57 → 20:30:00: a dropped agy turn, then « network is unreachable » 3 s later): the
 * foreground service and its wake lock outlive one turn's end until the automatic resume has taken over, and end
 * together once nothing runs. The ongoing notification says « Outlaw » and the agent with its phase, nothing else.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class B4h1KeepAliveServiceTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private var startId = 1

    private fun intent(action: String) = Intent(ctx, RuntimeExecutionService::class.java).setAction(action)
    private fun turnStart() = intent(RuntimeExecutionService.ACTION_START)
        .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, "boutique")
        .putExtra(RuntimeExecutionService.EXTRA_AGENT, "Antigravity")
    private fun hold(waitingNetwork: Boolean) = intent(RuntimeExecutionService.ACTION_HOLD)
        .putExtra(RuntimeExecutionService.EXTRA_HOLD_KEY, "resume:c1")
        .putExtra(RuntimeExecutionService.EXTRA_AGENT, "Antigravity")
        .putExtra(RuntimeExecutionService.EXTRA_WAITING_NETWORK, waitingNetwork)
    private fun release() = intent(RuntimeExecutionService.ACTION_RELEASE).putExtra(RuntimeExecutionService.EXTRA_HOLD_KEY, "resume:c1")

    private fun started(): ServiceController<RuntimeExecutionService> =
        Robolectric.buildService(RuntimeExecutionService::class.java, turnStart()).create().startCommand(0, startId++)
    private fun ServiceController<RuntimeExecutionService>.send(i: Intent) { get().onStartCommand(i, 0, startId++) }
    private fun ServiceController<RuntimeExecutionService>.shadow() = shadowOf(get())
    private fun ServiceController<RuntimeExecutionService>.text() =
        shadow().lastForegroundNotification?.extras?.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()
    private fun ServiceController<RuntimeExecutionService>.foreground() =
        !shadow().isForegroundStopped && shadow().lastForegroundNotification != null && !shadow().isStoppedBySelf
    private fun wakeHeld() = ShadowPowerManager.getLatestWakeLock()?.isHeld == true
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun aRunningTurnIsForeground_titledOutlaw_withTheAgentAndItsPhase() {
        val c = started()
        assertTrue(c.foreground())
        assertTrue("partial wake lock while the turn runs", wakeHeld())
        val n = c.shadow().lastForegroundNotification!!
        assertEquals("Outlaw", n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
        assertEquals("Antigravity · running", c.text())
        assertTrue("ongoing", n.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
    }

    @Test fun aCompletedTurnEndsForegroundAndWakeLockAtOnce() {
        val c = started()
        c.send(intent(RuntimeExecutionService.ACTION_COMPLETE))
        assertTrue(c.shadow().isStoppedBySelf)
        assertTrue(c.shadow().isForegroundStopped)
        assertFalse(wakeHeld())
    }

    @Test fun aFailedTurnKeepsTheServiceAShortGrace_thenLetsGoWhenNoResumeCame() {
        val c = started()
        c.send(intent(RuntimeExecutionService.ACTION_FAILED))
        assertTrue("still foreground right after the drop", c.foreground())
        assertTrue(wakeHeld())
        idle(RuntimeExecutionService.RESUME_LINGER_MS + 1_000)
        assertTrue(c.shadow().isStoppedBySelf)
        assertTrue(c.shadow().isForegroundStopped)
        assertFalse("wake lock released", wakeHeld())
    }

    @Test fun aResumeHoldBridgesTheGap_waitingForTheNetworkAsLongAsItTakes() {
        val c = started()
        c.send(intent(RuntimeExecutionService.ACTION_FAILED))
        c.send(hold(waitingNetwork = true))
        assertEquals("Antigravity · waiting for network", c.text())
        idle(10 * 60_000L)
        assertTrue("held through a 10 min outage", c.foreground())
        assertTrue(wakeHeld())
        c.send(turnStart())
        assertEquals("Antigravity · running", c.text())
        c.send(release())
        idle(RuntimeExecutionService.RESUME_LINGER_MS + 1_000)
        assertTrue("the resumed turn still runs", c.foreground())
        c.send(intent(RuntimeExecutionService.ACTION_COMPLETE))
        assertTrue(c.shadow().isStoppedBySelf)
        assertFalse(wakeHeld())
    }

    @Test fun aReleasedHoldWithNoTurnLetsGoAfterTheGrace() {
        val c = started()
        c.send(intent(RuntimeExecutionService.ACTION_FAILED))
        c.send(hold(waitingNetwork = false))
        assertEquals("Antigravity · resuming", c.text())
        c.send(release())
        assertTrue("grace for the resumed turn's own start", c.foreground())
        idle(RuntimeExecutionService.RESUME_LINGER_MS + 1_000)
        assertTrue(c.shadow().isStoppedBySelf)
        assertFalse(wakeHeld())
    }
}
