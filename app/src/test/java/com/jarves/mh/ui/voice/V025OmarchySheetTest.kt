package com.jarves.mh.ui.voice

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.5 ROOT STEER 5 — the scope's « Ajouter » field shows a neutral example (« exemple.com »), never a site already in the
 * list; the offline-dictation offer (« modèle français, 43 Mo ») is one panel the sheet can show, with the dialog's words.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025OmarchySheetTest {
    @get:Rule val compose = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun theAddFieldShowsANeutralExample() {
        assertEquals("exemple.com", ctx.getString(R.string.v025_scope_host_hint))
        val src = File(main, "java/com/jarves/mh/ui/myagents/AgentScope025.kt").readText()
        assertFalse(src.contains("placeholder = \"github.com\""))
    }

    @Test fun theDictationOfferNamesTheModelAndItsSize() {
        val m = LocalDictation.modelFor(Locale.FRENCH)!!
        compose.setContent { ScreenshotFrame(false) { DictationOfferPanel(m) {} } }
        compose.onNodeWithTag(DICTATION_OFFER_TAG).assertExists()
        compose.onNodeWithText("43 Mo", substring = true).assertExists()
        compose.onNodeWithText(ctx.getString(R.string.v025_dict_offer_yes)).assertExists()
    }
}
