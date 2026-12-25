package com.jarves.mh.ui.agy

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic round 2 SHOULD 2: signing out of agy forgets the /usage rows the same way it forgets the models list, so the
 * next account never sees the previous account's quota (the rows are also kept per account, AgyReportCacheTest).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgySignOutTest {
    private val prefs = AppPreferences(ApplicationProvider.getApplicationContext<Context>())

    @Test fun signOutForgetsTheUsageRowsWithTheModelsList() = runBlocking {
        val cache = AgyReportCache()
        cache.refresh("usage", "a@x") { listOf(listOf("gemini-3-pro", "42 %")) }
        prefs.antigravityModelsCache = listOf("gemini-3-pro")
        prefs.antigravityModelsFetchedAt = 123L
        forgetAgyAccount(prefs, cache)
        assertNull(cache.shown("usage", "a@x"))
        assertTrue(prefs.antigravityModelsCache.isEmpty())
        assertEquals(0L, prefs.antigravityModelsFetchedAt)
    }
}
