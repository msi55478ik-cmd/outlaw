package com.jarves.mh.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * ARCH-4: a project's chat index that no longer parses (kill or full disk mid-write in an older build) is not erased
 * by the next save; its bytes are kept aside. Old public APIs only: RED on b71660fc (the index was overwritten).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArchHIndexCorruptKeptTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun aBrokenIndexIsKeptAsideBeforeTheNextSave() {
        val prefs = AppPreferences(app)
        val dir = File(app.filesDir, "chats/archh-p1").apply { mkdirs() }
        val broken = "[{\"id\":\"c1\",\"title\":\"Mon projet\""
        File(dir, "index.json").writeText(broken)
        assertEquals(emptyList<Any>(), prefs.loadProjectChats("archh-p1"))
        prefs.saveProjectChats("archh-p1", emptyList())
        val kept = dir.listFiles().orEmpty().filter { it.name.startsWith("index.json.corrupt-") }
        assertEquals("one copy of the broken index", 1, kept.size)
        assertEquals(broken, kept.single().readText())
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }
}
