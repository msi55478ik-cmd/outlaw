package com.jarves.mh.ui.approval

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Poste notice after the one-time move to « Demander »: per-project « Remettre Auto », « Compris », agy line. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ModeMigrationNoticeTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun show(port: FakeModeMigrationPort) {
        compose.setContent {
            ScreenshotFrame(false) { ModeMigrationNotice(port.notice.collectAsState().value, port.actions) }
        }
    }

    @Test fun restoreOneThenAcknowledge() {
        val port = FakeModeMigrationPort()
        show(port)
        compose.onNodeWithTag("mode_migration_restore_momo-api").performClick()
        compose.onNodeWithTag("mode_migration_row_momo-api").assertDoesNotExist()
        compose.onNodeWithTag("mode_migration_row_boutique").assertExists()
        compose.onNodeWithText("Compris").performClick()
        assertEquals(listOf("restore:momo-api", "ack"), port.calls)
        compose.onNodeWithTag("mode_migration_notice").assertDoesNotExist()
        assertNull(port.notice.value)
    }

    @Test fun restoreEverywhere() {
        val port = FakeModeMigrationPort()
        show(port)
        compose.onNodeWithText("Tout repasser en Auto").performClick()
        assertEquals(listOf("restoreAll"), port.calls)
        compose.onNodeWithTag("mode_migration_notice").assertDoesNotExist()
    }

    // F5 (AUDIT A P1 #16): a project the old Auto moved to Libre says so, with its one-tap way back.
    @Test fun anOldAutoProjectSaysItIsNowLibre() {
        val port = FakeModeMigrationPort(ModeMigrationUiState(listOf(ModeMigrationUiState.MovedProject("shop", "boutique", nowLibre = true)), agyKept = false))
        show(port)
        compose.onNodeWithTag("mode_migration_notice").assertExists()
        compose.onNodeWithText("Maintenant en Libre", substring = true).assertExists()
        compose.onNodeWithText("Repasser en Auto").performClick()
        assertEquals(listOf("restore:shop"), port.calls)
    }

    @Test fun noAgyLineWhenAgyMoved() {
        show(FakeModeMigrationPort(FakeModeMigrationPort.SAMPLE))
        compose.onNodeWithText("mode inchangé", substring = true).assertDoesNotExist()
    }

    /** 2.2 copy cut (« Enlève les petites phrases »): no explanatory sentence when agy projects kept their mode either —
     *  the notice lists only the projects that moved. */
    @Test fun noAgyLineWhenAgyKept() {
        show(FakeModeMigrationPort(FakeModeMigrationPort.SAMPLE.copy(agyKept = true)))
        compose.onNodeWithText("Les projets Antigravity", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("mode_migration_notice").assertExists()
    }

    /**
     * beta-4 F3 (CRITIC_COPY_R2 MUST-R2-1): when Antigravity projects kept their mode the card must not read as if every
     * project moved to « Demander ». No sentence (the cut stays): one value line « Antigravity · mode inchangé ».
     */
    @Test fun agyKeptIsStatedAsAValueLine() {
        show(FakeModeMigrationPort(FakeModeMigrationPort.SAMPLE.copy(agyKept = true)))
        compose.onNodeWithTag("mode_migration_agy_kept", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Antigravity · mode inchangé").assertExists()
    }

    @Test fun agyKeptLineAloneWhenNothingMoved() {
        show(FakeModeMigrationPort(FakeModeMigrationPort.SAMPLE.copy(moved = emptyList(), agyKept = true)))
        compose.onNodeWithText("Antigravity · mode inchangé").assertExists()
    }

    @Test fun noAgyKeptLineWhenAgyMovedToo() {
        show(FakeModeMigrationPort(FakeModeMigrationPort.SAMPLE.copy(agyKept = false)))
        compose.onNodeWithTag("mode_migration_agy_kept", useUnmergedTree = true).assertDoesNotExist()
    }
}
