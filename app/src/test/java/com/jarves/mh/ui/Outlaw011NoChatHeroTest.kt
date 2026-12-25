package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Outlaw 0.1.1 (Guest's phone test, 31 Oct, « On ne doit pas avoir ça dans la partie agent »): an empty agent chat shows
 * nothing above the composer — no Outlaw mark, no « On construit quoi ? », no suggestion cards. The composer stays.
 * RED on e421e443 (0.1).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Outlaw011NoChatHeroTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val removed = listOf(
        "On construit quoi ?",
        "Explique ce projet",
        "Trouve et corrige un bug",
        "Ajoute une fonctionnalité",
        "Écris des tests",
    )

    private fun assertNoHero(state: AppUiState) {
        compose.setContent { ScreenshotFrame(false) { WorkspaceScreen(state = state) } }
        compose.waitForIdle()
        removed.forEach { text ->
            assertEquals("« $text » is gone from the empty chat", 0,
                compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        assertTrue("the composer stays",
            compose.onAllNodes(hasTestTag(OBSIDIAN_COMPOSER_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aChatWithOnlyTheWelcomeShowsNoHero() =
        assertNoHero(workspaceState().withChat { copy(messages = listOf(ChatMessage(fromUser = false, text = WELCOME_MESSAGE))) })

    @Test fun aChatWithNoMessageShowsNoHero() =
        assertNoHero(workspaceState().withChat { copy(messages = emptyList()) })
}
