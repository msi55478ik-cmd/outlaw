package com.jarves.mh.ui.webapp

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * Outlaw 0.2 item 4 (« Sur l'écran d'accueil »): the pinned shortcut opens the app full screen in Outlaw's own view, by
 * project id only; an id that is not one of Outlaw's app folders opens nothing. RED on fee097c7 + stub.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class WebAppShortcutTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun theShortcutOpensTheAppInOutlawsFullScreenView() {
        val id = "0b6f1c8e-2d9a-4f3b-9a51-7c2e4d6f8a10"
        File(context.filesDir, "workspaces/$id").apply { mkdirs() }.resolve("index.html").writeText("<h1>x</h1>")
        val s = WebAppShortcut.shortcutFor(context, id, "Liste de courses")
        assertNotNull("a shortcut is made", s)
        s!!
        assertEquals("webapp-$id", s.id)
        assertEquals("Liste de courses", s.shortLabel.toString())
        val intent = s.intent
        assertEquals(WebAppActivity::class.java.name, intent.component?.className)
        assertEquals(id, intent.getStringExtra(WebAppActivity.EXTRA_PROJECT))
        assertEquals(File(context.filesDir, "workspaces/$id").canonicalFile, WebAppShortcut.workspaceFor(context, id))
    }

    @Test fun onlyOutlawsOwnAppFoldersOpen() {
        assertNull(WebAppShortcut.workspaceFor(context, "../shared_prefs"))
        assertNull(WebAppShortcut.workspaceFor(context, "a/b"))
        assertNull("no such app", WebAppShortcut.workspaceFor(context, "1b6f1c8e-2d9a-4f3b-9a51-7c2e4d6f8a10"))
        val empty = "2b6f1c8e-2d9a-4f3b-9a51-7c2e4d6f8a10"
        File(context.filesDir, "workspaces/$empty").mkdirs()
        assertNull("a folder with no page", WebAppShortcut.workspaceFor(context, empty))
    }
}
