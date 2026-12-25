package com.jarves.mh.boot

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.MainActivity
import com.jarves.mh.OutlawApplication
import com.jarves.mh.ui.boot.BOOT_RECOVERY_SAFE_TAG
import com.jarves.mh.ui.boot.BOOT_RECOVERY_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/**
 * 0.2.5.1 (Guest 7 nov. 16:04, itel P55+ updated over 0.2.4: splash, then the app closes, every launch). The launch with
 * the data 0.2.4 leaves behind and with « Garder MausBot actif » / Herdr turned on never closes the app.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class V0251UpgradeBootTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: Context get() = ApplicationProvider.getApplicationContext()

    @After fun tearDown() {
        BootGuard.safeMode = false
        BootGuard.current = null
    }

    /** What a 0.2.4 phone has: onboarding done, MausBot on and kept active, Herdr on, and new-format files it never wrote. */
    private fun seedAsAn024Phone() {
        app.getSharedPreferences("pocket_preferences", Context.MODE_PRIVATE).edit()
            .putBoolean("onboarding_complete", true).putBoolean("runtime_setup_complete", true).commit()
        app.getSharedPreferences("outlaw_engm", Context.MODE_PRIVATE).edit()
            .putBoolean("mausbot_enabled", true).putBoolean("mausbot_background", true).commit()
        app.getSharedPreferences("outlaw_herdr", Context.MODE_PRIVATE).edit().putBoolean("on", true).commit()
        val outlaw = File(app.filesDir, "outlaw").apply { mkdirs() }
        File(outlaw, "scopes.json").writeText("{half a file")
        File(outlaw, "agent_budget_days.tsv").writeText("a1\tnot-a-day\n\u0000\u0000")
        File(outlaw, "budget_caps.tsv").writeText("p1\tx\ty\n")
        File(app.filesDir, "outlaw-agents").mkdirs()
    }

    @Test fun theLaunchNoLongerStartsTheOptionalServicesItself() {
        val src = listOf(File("src/main/java/com/jarves/mh/OutlawApplication.kt"), File("app/src/main/java/com/jarves/mh/OutlawApplication.kt"))
            .first { it.isFile }.readText()
        val onCreate = src.substringAfter("override fun onCreate()").substringBefore("fun startOptionalServices()")
        assertFalse("MausBot is started inside onCreate", onCreate.contains("MausBotController.start("))
        assertFalse("Herdr is started inside onCreate", onCreate.contains("HerdrRuntime.start("))
        assertTrue(src.contains("BootGuard.begin("))
    }

    @Test fun optionalServicesWithKeepAliveAndHerdrOnNeverThrowAndStaySilentInSafeMode() {
        seedAsAn024Phone()
        val a = app as OutlawApplication
        BootGuard.safeMode = true
        a.startOptionalServices()
        BootGuard.safeMode = false
        a.startOptionalServices()
        a.startOptionalServices() // idempotent
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun aLaunchAfterACrashShowsTheRecoveryScreenThenOpensInSafeMode() {
        seedAsAn024Phone()
        BootGuard.current = BootGuard.Launch(1, 1_000L, "FATAL EXCEPTION: main\nProcess: ci.outlaw.harness")
        BootGuard.safeMode = true
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.onNodeWithTag(BOOT_RECOVERY_TAG).assertExists()
        compose.onNodeWithTag(BOOT_RECOVERY_SAFE_TAG).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertTrue(BootGuard.safeMode)
        compose.onNodeWithTag(BOOT_RECOVERY_TAG).assertDoesNotExist()
        controller.pause().stop().destroy()
    }

    @Test fun anUpgradedPhoneOpensAndTheLaunchCountsAsGood() {
        seedAsAn024Phone()
        val bootDir = File(app.filesDir, BootGuard.DIR)
        BootGuard.begin(bootDir, "0.2.5.1", System.currentTimeMillis()) { null }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(12))
        assertFalse("the launch mark is still there after the screen stayed up", File(bootDir, BootGuard.LAUNCHING).exists())
        assertEquals("0", File(bootDir, BootGuard.STRIKES).readText())
        controller.pause().stop().destroy()
    }
}
