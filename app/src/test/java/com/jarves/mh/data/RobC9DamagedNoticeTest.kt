package com.jarves.mh.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** C9: an unreadable chat file is announced once (« Discussion endommagée ») and marks the project as holding damaged data. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RobC9DamagedNoticeTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = AppPreferences(app)
    private val project = "p-c9n"
    private val dir = File(app.filesDir, "chats/$project")

    @After fun done() { dir.deleteRecursively() }

    @Test fun theNoticeIsSaidOnceAndTheProjectIsMarked() {
        dir.mkdirs()
        File(dir, "c1.json").writeText("[{\"id\":")
        prefs.loadRecentMessages(project, "c1")
        assertTrue(prefs.hasDamagedChatData(project))
        assertTrue(prefs.takeDamagedNotice(project, "c1"))
        assertFalse(prefs.takeDamagedNotice(project, "c1"))
    }

    @Test fun aGoodChatRaisesNothing() {
        prefs.saveMessages(project, "c2", listOf(ChatMessage(id = "m1", fromUser = true, text = "salut")))
        prefs.loadRecentMessages(project, "c2")
        assertFalse(prefs.hasDamagedChatData(project))
        assertFalse(prefs.takeDamagedNotice(project, "c2"))
    }

    @Test fun aDamagedIndexMarksTheProjectToo() {
        dir.mkdirs()
        File(dir, "index.json").writeText("[{")
        prefs.loadProjectChats(project)
        assertTrue(prefs.hasDamagedChatData(project))
    }
}
