package com.jarves.mh.ui.approval

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.A11yAudit
import com.jarves.mh.ui.ScreenshotBase
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane A goldens (WORK_BREAKDOWN §3 A): the Te demande states `ask_file, ask_shell, ask_network, ask_trust,
 * ask_mcp_data, ask_andon, ask_expired`, plus the « Toujours autoriser » confirmation (MI-13) and the collapsed
 * answered rows (MI-11), × dark/light × 1.0/1.5× in FR, and AR (RTL). Goldens live in src/test/screenshots/a_*.png
 * (lane A owns them); every shot passes the 48 dp / label audit and the legibility check.
 */
abstract class TeDemandeShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val port = FakeApprovalPort()

    private fun aShot(state: String, requireHeading: Boolean = true, content: @Composable () -> Unit) {
        val name = "a_${prefix}_$state"
        compose.setContent {
            ScreenshotFrame(dark) {
                Column(
                    Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { content() }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
        val a11y = A11yAudit.violations(compose, requireHeading = requireHeading)
        assertTrue("$name: accessibility audit: $a11y", A11yAudit.enforced(name, a11y).isEmpty())
        val problems = legibilityProblems(name)
        assertTrue("$name: illegible text: $problems", problems.isEmpty())
    }

    private fun card(s: TeDemandeUiState) = aShot(s.kind.stateName) { TeDemandeCard(s, port, reduceMotion = true) }

    @Test fun askFile() = card(TeDemandeSamples.file)
    @Test fun askShell() = card(TeDemandeSamples.shell)
    @Test fun askNetwork() = card(TeDemandeSamples.network)
    @Test fun askTrust() = card(TeDemandeSamples.trust)
    @Test fun askMcpData() = card(TeDemandeSamples.mcpData)
    @Test fun askAndon() = card(TeDemandeSamples.andon)
    @Test fun askExpired() = card(TeDemandeSamples.expired)

    @Test fun migrationNotice() = aShot("migration") {
        ModeMigrationNotice(FakeModeMigrationPort.SAMPLE, FakeModeMigrationPort())
    }
    @Test fun migrationNoticeAgyKept() = aShot("migration_agy_kept") {
        ModeMigrationNotice(FakeModeMigrationPort.SAMPLE.copy(agyKept = true), FakeModeMigrationPort())
    }

    // Collapsed rows only: no heading on this fragment (the Fil around it carries one).
    @Test fun answered() = aShot("answered", requireHeading = false) {
        TeDemandeCard(TeDemandeSamples.shell.withPhase(AskPhase.Answered(true)), port)
        TeDemandeCard(TeDemandeSamples.network.withPhase(AskPhase.Answered(false)), port)
        TeDemandeCard(TeDemandeSamples.andon.withPhase(AskPhase.Answered(true)), port)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class TeDemandeShotsFrLight : TeDemandeShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class TeDemandeShotsFrDark : TeDemandeShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class TeDemandeShotsFrLightLargeFont : TeDemandeShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class TeDemandeShotsFrDarkLargeFont : TeDemandeShots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class TeDemandeShotsArDark : TeDemandeShots("ar_dark", true)
