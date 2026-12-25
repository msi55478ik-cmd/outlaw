package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.ProjectAgentSettings
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.runtime.antigravityCommand
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * RV_UXB1 MUSTs (code review of 61bfa9e9..de5cb356). Real MainViewModel, real store, real agy command line.
 * M1: a free chat never runs agy in Auto (`--dangerously-skip-permissions`): not through the mode chip, not through an
 * old quick project stored Auto by 1.3.0, not through a one-turn override.
 * M3: the first message is only the free chat’s display name, never its folder slug (/workspace/<slug>, guest -w).
 * SHOULD: the 40-character title cut never splits an emoji or an accent.
 * RED on ef4bb220 (ChatSession.agyTurnMode stubbed with the de5cb356 expression): chip Auto stuck, slug from the
 * message, lone surrogate in the title.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class UxBFreeChatRvMustsRedTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun freeChat(vm: MainViewModel, brief: String): Project {
        val before = vm.state.value.projects.map { it.id }.toSet()
        assertTrue(vm.startFreeChat(brief))
        idle()
        val p = vm.state.value.projects.single { it.id !in before }
        assertEquals(ProjectKind.QUICK_PROJECT, p.kind)
        return p
    }

    @Test fun aFreeChatNeverRunsAgyInAuto() {
        val vm = MainViewModel(app)
        idle()
        val p = freeChat(vm, "Une question rapide sur les coroutines")
        vm._state.update { it.copy(agentKind = AgentKind.ANTIGRAVITY) }
        vm.setAntigravityMode(AgyMode.AUTO)
        idle()
        assertNotEquals("the chip cannot move a free chat to Auto", AgyMode.AUTO, vm.state.value.antigravityMode)
        assertNotEquals("nothing Auto stored for it", AgyMode.AUTO, ProjectAgentSettings.decode(vm.preferences.projectAgentSettings(p.id))?.mode)
        // An old quick project saved Auto by 1.3.0 (a writer with no free-chat guard).
        ProjectSettingsRepository(vm.preferences).save(p.id, ProjectAgentSettings(mode = AgyMode.AUTO, actMode = AgyMode.AUTO, actModeChosenAt = 1L))
        val read = ProjectAgentSettings.decode(vm.projectSettings.raw(p.id))
        assertNotEquals("an old stored Auto reads « Demander »", AgyMode.AUTO, read?.mode)
        assertNotEquals(AgyMode.AUTO, vm.projectSettings.load(p.id)?.mode)
        val session = checkNotNull(vm.activeSession)
        assertEquals(p.id, session.project.id)
        for (override in listOf(null, AgyMode.AUTO)) {
            val mode = session.agyTurnMode(AgentKind.ANTIGRAVITY, AgyMode.AUTO, override)
            val argv = antigravityCommand("m", "medium", null, mode)
            assertFalse("override=$override: $argv", argv.contains("--dangerously-skip-permissions"))
        }
    }

    @Test fun theFirstMessageIsNeverTheFolder() {
        val vm = MainViewModel(app)
        idle()
        val p = freeChat(vm, "Explique-moi motsecret les coroutines")
        assertTrue("display name from the message: ${p.name}", p.name.startsWith("Explique-moi"))
        for (word in listOf("explique", "motsecret", "coroutines")) {
            assertFalse("slug ${p.slug} carries « $word »", p.slug.contains(word, ignoreCase = true))
        }
    }

    @Test fun theTitleCutNeverSplitsAnEmojiOrAnAccent() {
        val emoji = quickProjectName("a".repeat(39) + "😀😀😀 et la suite du message")
        assertEquals("no lone surrogate: $emoji", emoji, String(emoji.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
        val accent = quickProjectName("a".repeat(39) + "e\u0301 et la suite du message")
        assertFalse("accent kept with its letter: $accent", Regex("e(?!\u0301)").containsMatchIn(accent))
        assertEquals("short text unchanged", "Bonjour 👋🏽", quickProjectName("Bonjour 👋🏽"))
    }
}
