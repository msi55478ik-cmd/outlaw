package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.runtime.AppBuilder
import com.jarves.mh.runtime.WebStarterTemplate
import com.jarves.mh.ui.obsidian.CreateAppContent
import com.jarves.mh.ui.obsidian.ObsidianIdleHero
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Outlaw 0.2 item 3 (« Lovable dans ta poche »): one « Créer une appli » entry on the home; one field « Décris ton appli »;
 * « Créer » hands the words over (the app makes the project from the web starter and starts the agent with a builder
 * brief the person never sees). RED on fee097c7 + stub.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Outlaw02CreateAppTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theHomeOffersCreateAnApp() {
        var opened = 0
        compose.setContent { ScreenshotFrame(false) { ObsidianIdleHero(onCreateApp = { opened++ }) } }
        compose.onNodeWithText("Créer une appli").performClick()
        assertEquals(1, opened)
    }

    @Test fun oneFieldDescribesTheApp_andCreateHandsItOver() {
        val created = mutableListOf<String>()
        compose.setContent { ScreenshotFrame(false) { Column { CreateAppContent(onCreate = { created += it }) } } }
        compose.onNodeWithText("Créer").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("une liste de courses avec des cases à cocher")
        compose.onNodeWithText("Créer").assertIsEnabled().performClick()
        assertEquals(listOf("une liste de courses avec des cases à cocher"), created)
    }

    @Test fun theBuilderBriefPointsAtTheStarter_andTheTypedWordsStayTheBubble() {
        val wrap = AppBuilder.wrap()
        val sent = wrap.around("une liste de courses")
        assertTrue("the typed words reach the engine", "une liste de courses" in sent)
        assertTrue("the engine learns the starter's rules", "AGENTS.md" in wrap.before)
        assertTrue("and how to open the preview", WebStarterTemplate.SERVE_COMMAND in wrap.before)
        assertFalse("never an install", Regex("npm install [a-z]").containsMatchIn(wrap.before))
    }
}
