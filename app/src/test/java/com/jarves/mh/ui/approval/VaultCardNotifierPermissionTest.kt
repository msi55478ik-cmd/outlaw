package com.jarves.mh.ui.approval

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.vault.SecretRequest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** MCPX-A8-a: the « clé demandée » notification is posted only with POST_NOTIFICATIONS on API 33+ (lint MissingPermission fix). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class VaultCardNotifierPermissionTest {
    private fun req() = SecretRequest(
        service = "Notion", label = "Clé Notion", purpose = "test", kind = SecretRequest.Kind.API_KEY,
        namespace = "mcp", slot = "notion", projectId = "p1", projectName = "Demo",
    )

    @Test fun deniedOnApi33PlusPostsNothing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        VaultCardNotifier.post(app, req()) { false }
        assertEquals(0, shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size)
    }

    @Test fun grantedInBackgroundPostsOneAndForegroundPostsNone() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        VaultCardNotifier.post(app, req()) { true }
        assertEquals(0, nm.allNotifications.size)
        VaultCardNotifier.post(app, req()) { false }
        assertEquals(1, nm.allNotifications.size)
    }
}
