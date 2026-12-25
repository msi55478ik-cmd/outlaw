package com.jarves.mh.ui.firstrun

import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * F4 (audit B #30): « Fiabilité en arrière-plan » opens Android's direct dialog for Outlaw, not the general battery list
 * where the person has to find the app. Red on 7e937c75 (the first intent was the list, and the manifest did not
 * declare the permission the dialog needs).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BatteryDirectRequestTest {
    @Test fun theDirectRequestForThisAppComesFirst() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        openBatterySettings(app)
        val started: Intent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, started.action)
        assertEquals("package:${app.packageName}", started.dataString)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun fallbacksStayInOrder() {
        val actions = batteryIntents("ci.outlaw.harness").map { it.action }
        assertEquals(
            listOf(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            actions,
        )
    }

    @Test fun aPlayBuildKeepsTheList() {
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, batteryIntents("ci.outlaw.harness", direct = false).first().action)
    }

    @Test fun theManifestDeclaresThePermissionTheDialogNeeds() {
        // The merged manifest of this (sideload) build carries it.
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val info = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions.orEmpty().contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    /** Critic F4 S9: the permission lives in src/sideload, which a Play build never merges. */
    @Test fun aPlayBuildDoesNotDeclareIt() {
        val app = listOf(File("."), File("app")).first { File(it, "src/main/AndroidManifest.xml").isFile }
        val perm = "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
        assertFalse("main must not declare it", File(app, "src/main/AndroidManifest.xml").readText().contains("\"$perm\""))
        assertTrue(File(app, "src/sideload/AndroidManifest.xml").readText().contains("\"$perm\""))
        val gradle = File(app, "build.gradle.kts").readText()
        assertTrue("only a non-Play build merges src/sideload", Regex("""if \(!playBuild\)[^\n]*src/sideload/AndroidManifest.xml""").containsMatchIn(gradle))
        val code = File(app, "src/main/java/com/jarves/mh/ui/firstrun/MissionBackgroundAsk.kt").readText()
        assertTrue("a Play build does not fire the direct request", "direct = !com.jarves.mh.BuildConfig.IS_PLAY_BUILD" in code)
    }
}
