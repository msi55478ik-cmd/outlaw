package com.jarves.mh.ui.glass

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * RV-DSLEAD MUST-1: a tap on « Complet » must MOVE the segmented thumb even when the glass decision does not change
 * (power saver, Android 12 where Auto and Complet both give B_BLUR, Android < 12). Before the fix the row read the
 * controller's quality as a plain value and only recomposed on a tier change, so the choice was saved but the thumb
 * stayed on « Auto » (prove-fail: 3 of these 4 fail on dslead @30e379f). The API 31 / 30 cases drive the policy through
 * the device facts the controller reads (GlassEnvironment.sdk): this offline box caches Robolectric jars for API 33/35
 * only (DECISIONS DS-LEADe).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class GlassEffectsRowStateTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun tab(label: String) = hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tapCompletMovesThumb(env: GlassEnvironment) {
        val store = InMemoryGlassPrefsStore()
        val c = GlassController(FakeGlassEnvironment(env), store)
        val tierBefore = c.decisionNow.tier
        compose.setContent {
            PocketTheme(themeMode = AppThemeMode.LIGHT) {
                val s by c.state.collectAsState()
                CompositionLocalProvider(LocalGlass provides s, LocalGlassController provides c) { GlassEffectsRow() }
            }
        }
        val auto = ctx.getString(R.string.m_quality_auto)
        val complet = ctx.getString(R.string.m_quality_complet)
        compose.onNode(tab(auto)).assertIsSelected()
        compose.onNode(tab(complet)).performClick()
        compose.waitForIdle()
        println("DSLEAD-ROW env=$env tier $tierBefore -> ${c.decisionNow.tier}")
        assertEquals(GlassQuality.COMPLET, store.load().quality)
        compose.onNode(tab(complet)).assertIsSelected()
        compose.onNode(tab(auto)).assertIsNotSelected()
    }

    private val phone = FakeGlassEnvironment.ITEL_P55_PLUS

    @Test fun api33TierChangesThumbMoves() = tapCompletMovesThumb(phone)
    @Test fun api33PowerSaverThumbMoves() = tapCompletMovesThumb(phone.copy(powerSave = true))
    @Test fun api31SameTierThumbMoves() = tapCompletMovesThumb(phone.copy(sdk = 31))
    @Test fun api30OldAndroidThumbMoves() = tapCompletMovesThumb(phone.copy(sdk = 30))
}
