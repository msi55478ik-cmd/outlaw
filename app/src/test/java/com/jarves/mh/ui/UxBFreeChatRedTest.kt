package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.ui.poste.PosteComposer
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * UX-B S1 (chat-first): Poste's composer works with no project. The brief starts a free chat: one quick project named
 * after the message (not « Bright Turing »), holding exactly one chat, opened. Real MainViewModel and real composer.
 * RED on 3c423b97 (composer disabled with no project; no free chat).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class UxBFreeChatRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun aBriefWithNoProjectStartsOneFreeChat() {
        val vm = MainViewModel(app)
        idle()
        val before = vm.state.value.projects.map { it.id }.toSet()
        val brief = "Explique-moi les coroutines Kotlin avec un exemple simple et très court"
        assertTrue("the brief left", vm.startFreeChat(brief))
        idle()
        val created = vm.state.value.projects.filter { it.id !in before }
        assertEquals("exactly one container", 1, created.size)
        val p = created.single()
        assertEquals(ProjectKind.QUICK_PROJECT, p.kind)
        assertTrue(p.name, p.name.startsWith("Explique-moi les coroutines"))
        assertTrue("short name: ${p.name}", p.name.length <= 41)
        assertEquals("opened", p.id, vm.state.value.activeProject?.id)
        assertEquals("one chat, no extra empty one", 1, vm.preferences.loadProjectChats(p.id).size)
    }

    @Test fun aBlankBriefCreatesNothing() {
        val vm = MainViewModel(app)
        idle()
        val before = vm.state.value.projects.size
        assertFalse(vm.startFreeChat("   "))
        idle()
        assertEquals(before, vm.state.value.projects.size)
    }

    @Test fun anotherRunHoldingTheGuestRefusesOutLoudAndCreatesNothing() {
        val vm = MainViewModel(app)
        idle()
        vm._state.update { it.copy(projectTerminalRunning = true, toastMessage = null) }
        val before = vm.state.value.projects.size
        assertFalse("refused: the composer keeps the text", vm.startFreeChat("Bonjour"))
        idle()
        assertEquals("no empty container left behind", before, vm.state.value.projects.size)
        assertNotNull("the person is told why", vm.state.value.toastMessage)
    }

    @Test fun theComposerSendsWithNoProject() {
        var sent: String? = null
        compose.setContent { ScreenshotFrame(false) { PosteComposer(projectName = null, onSend = { sent = it; true }) } }
        compose.onNode(hasSetTextAction()).performTextInput("Bonjour")
        // Guest 2026-10-24: the home uses the chat's own composer — its send disc says « Envoyer ».
        compose.onNodeWithContentDescription(app.getString(R.string.chat_send)).performClick()
        compose.waitForIdle()
        assertEquals("Bonjour", sent)
    }

    @Test fun theNoProjectHintInvitesToAsk() =
        assertEquals("Message", app.getString(R.string.n_composer_hint_none))
}
