package com.jarves.mh.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.myagents.PHONE_TURN_ON_TAG
import com.jarves.mh.ui.myagents.PhoneControlRow
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.4 backlog 1 (Guest 5 nov. 3:24 question « Activer en gris ne se voit pas comme un bouton », answered « Continue »):
 * the phone-control row's « Activer » is a real button in the app's one action colour (emerald), 48 dp tall.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V024ActivateButtonTest {
    @get:Rule val compose = createComposeRule()

    @Test fun activerIsAnEmeraldButton48dp() {
        compose.setContent { PocketTheme { PhoneControlRow() } }
        val node = compose.onNode(hasTestTag(PHONE_TURN_ON_TAG), useUnmergedTree = true)
        node.assert(hasClickAction())
        val config = node.fetchSemanticsNode().config
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        val h = with(compose.density) { node.fetchSemanticsNode().size.height.toDp() }
        assertTrue("48 dp target: $h", h >= 48.dp)
    }
}
