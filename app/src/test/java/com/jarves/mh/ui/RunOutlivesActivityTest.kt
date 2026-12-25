package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.isActive
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * FL4 R4-M5: the person swipes Outlaw out of Recents mid-turn. The activity finishes; the run (owned by the
 * application-scoped view model) must keep recording the transcript, and a reopened activity gets it back.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RunOutlivesActivityTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val project = Project(id = "p-run", name = "Run", description = "", language = "Kotlin", slug = "run")
    private val chat = ProjectChat(id = "c-run", title = "Tests")

    @After fun tearDown() { AppViewModels.resetForTest() }

    private fun settle(until: () -> Boolean): Boolean {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) return true
            Thread.sleep(25)
        }
        return until()
    }

    private fun savedAnswer(): String = AppPreferences(app).loadRecentMessages(project.id, chat.id).messages
        .filterNot { it.fromUser }.joinToString(" ") { it.text }

    @Test fun aRunKeepsWritingItsTranscriptAfterTheActivityFinishes() {
        AppViewModels.resetForTest()
        AppPreferences(app).apply { saveProjects(listOf(project)); saveProjectChats(project.id, listOf(chat)) }
        val vm = AppViewModels.main(app)
        shadowOf(Looper.getMainLooper()).idle()
        val session = vm.sessions.open(project, chat.id, emptyList())
        session.update { it.copy(isRunning = true) }
        vm.sessions.onTurnStarted(session)
        vm.sessions.dispatch(RuntimeEvent.SessionStarted("s1"))
        vm.sessions.dispatch(RuntimeEvent.AssistantDelta("s1", "Je lance npm test"))
        assertTrue(vm.hasLiveWork())

        // Swipe from Recents: the activity finishes while the turn runs.
        assertFalse("kept while the run is live", AppViewModels.activityFinished(vm.hasLiveWork()))
        assertTrue(vm.viewModelScope.isActive)

        // agy keeps streaming under the foreground service; the run still records it.
        vm.sessions.dispatch(RuntimeEvent.AssistantDelta("s1", " … 42 tests OK."))
        vm.sessions.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertTrue("transcript written after the activity was gone: " + savedAnswer(),
            settle { "42 tests OK" in savedAnswer() })
        assertTrue(settle { vm.sessions.running.value == null })

        // Reopening Outlaw finds the same view model, run and all.
        assertSame(vm, AppViewModels.main(app))

        // Idle again: finishing now clears it like before.
        assertTrue(settle { !vm.hasLiveWork() })
        assertTrue(AppViewModels.activityFinished(vm.hasLiveWork()))
        assertFalse(vm.viewModelScope.isActive)
        assertNotSame(vm, AppViewModels.main(app))
    }
}
