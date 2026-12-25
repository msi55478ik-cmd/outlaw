package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.run.RunHostImpl
import com.jarves.mh.outlaw.run.RunService
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Code critic B1 R5 S3: Supprimer (archiveAgent) stops the agent's running chat BEFORE the archive is written; other chats run on. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgentArchiveStopsB1R5Test {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val project = Project(id = "p-b1r5", name = "B1", description = "", language = "Kotlin", slug = "b1r5")
    private val agentChat = ProjectChat(id = "c-agent", title = "Agent")
    private val otherChat = ProjectChat(id = "c-other", title = "Autre")

    @After fun tearDown() {
        AppViewModels.resetForTest()
        RunService.resetForTest()
        RunHostImpl.resetForTest()
        File(app.filesDir, "runs").deleteRecursively()
        File(app.filesDir, "outlaw-agents").deleteRecursively()
    }

    private fun settle(until: () -> Boolean): Boolean {
        repeat(240) {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) return true
            Thread.sleep(25)
        }
        return until()
    }

    @Test fun archivingAnAgentStopsItsRunningChatOnly() {
        AppViewModels.resetForTest()
        AppPreferences(app).apply { saveProjects(listOf(project)); saveProjectChats(project.id, listOf(agentChat, otherChat)) }
        val store = com.jarves.mh.ui.myagents.agentStore(app.filesDir)
        val agent = store.create(name = "Todd", role = "Tests", glyph = AgentGlyph.entries.first(), hue = AgentHue.entries.first())
        store.recordTask(agent.id, AgentTask(project.id, agentChat.id, "Tests", 1L))
        val vm = AppViewModels.main(app)
        shadowOf(Looper.getMainLooper()).idle()
        val mine = vm.sessions.open(project, agentChat.id, emptyList())
        mine.update { it.copy(isRunning = true) }
        vm.sessions.onTurnStarted(mine)
        val other = vm.sessions.open(project, otherChat.id, emptyList())
        other.update { it.copy(isRunning = true) }
        vm.sessions.onTurnStarted(other)

        val stopped = mutableListOf<String>()
        val archivedAtStop = mutableListOf<Boolean>()
        var done = false
        vm.archiveAgentWith(agent.id, stop = { s -> stopped += s.chatId; archivedAtStop += store.archived().any { it.id == agent.id } }) { done = true }
        assertTrue("archive finished", settle { done })
        assertEquals("only the agent's chat is stopped", listOf(agentChat.id), stopped)
        assertEquals("it was stopped before the archive was written", listOf(false), archivedAtStop)
        assertTrue("the agent is archived", store.archived().any { it.id == agent.id })
        assertTrue("another chat keeps running", other.state.value.isRunning)
    }
}
