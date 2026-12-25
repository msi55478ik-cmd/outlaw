package com.jarves.mh.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.obsidian.StudioProbe
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v2arch.EvidenceReviewCard
import com.jarves.mh.ui.v2arch.ReviewFile
import com.jarves.mh.ui.v2arch.StudioRrsiLedger
import com.jarves.mh.ui.v2arch.TelemetryGauge
import com.jarves.mh.v2arch.harness2.FileChange
import com.jarves.mh.v2arch.harness2.Harness2Loop
import com.jarves.mh.v2arch.harness2.LedgerEntry
import com.jarves.mh.v2arch.telemetry.TelemetrySnapshot
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Outlaw 2.0 architecture pieces (v2b), LIGHT and DARK review shots: v2_<theme>_<screen>.png under build/outputs/roborazzi.
 * Real composables with fixture data; the parent places them in the chat / Studio screens.
 */
abstract class V2ArchShots(private val theme: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "v2_${theme}_$name"

    @Composable private fun Page(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
    }

    @Composable private fun Caption(text: String) = Text(text, style = IosType.footnote, color = OutlawTheme.colors.textSecondary)

    @Test fun telemetryGauge() = shot(n("telemetry_gauge"), dark) {
        Page {
            Caption("Contexte · tok/s")
            TelemetryGauge(TelemetrySnapshot("s1", "gemini-3-pro", 420_000, 1_250, 38.4, 41_000, 1_048_576, contextTokens = 421_250, estimated = false, running = true))
            TelemetryGauge(TelemetrySnapshot("s2", "claude-sonnet", 160_000, 2_400, 6.2, 90_000, 200_000, contextTokens = 162_400, estimated = false, running = true))
            TelemetryGauge(TelemetrySnapshot("s3", "deepseek-v4-flash", 122_000, 3_900, 21.0, 120_000, 128_000, contextTokens = 125_900, estimated = false, running = false), showTokens = true)
            TelemetryGauge(null)
        }
    }

    @Test fun reviewCard() = shot(n("review_card"), dark) {
        val img = javaClass.getResourceAsStream("/obsidian/accueil.png")?.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
        Page {
            EvidenceReviewCard(
                title = "Écran Paramètres en listes groupées",
                media = img,
                files = listOf(ReviewFile("ui/SettingsScreen.kt", 184, 92), ReviewFile("res/values-fr/strings.xml", 12, 3), ReviewFile("ui/design/ios/Lists.kt", 40, 0)),
                checksPassed = true,
                onOpen = {},
            )
        }
    }

    @Test fun studioRrsiLedger() = shot(n("studio_rrsi_ledger"), dark) {
        val cand = Harness2Loop.Candidate(
            1L, "Prompt système plus court",
            listOf(FileChange("system_prompt.md", "# Harness\n\nTravaille par petites étapes vérifiées.\nLis avant d’éditer.\n", "# Harness\n\nPetites étapes vérifiées.\nLis avant d’éditer.\nLance les vérifications avant de dire fini.\n")),
        )
        val ledger = listOf(
            LedgerEntry(1, "skills", "Skill de revue de diff", "skills/review/SKILL.md +14 −0", "applied", -40),
            LedgerEntry(2, "tool_guidance.md", "Lectures groupées avec outlaw-batch", "tool_guidance.md +3 −1", "pass", -120),
            LedgerEntry(3, "guardrails.yaml", "Interdire git push --force", "guardrails.yaml +2 −0", "fail", 15),
            LedgerEntry(4, "system_prompt.md", "Mentionner /workspace/outlaw", "refusé : chemin de projet", "rejected", null),
            LedgerEntry(5, "system_prompt.md", "Prompt système plus court", "system_prompt.md +2 −1", "pending", null),
        )
        Page { StudioRrsiLedger(cand, StudioProbe(passed = true, tokenDelta = -12), ledger, onApply = {}, onRollback = {}) }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V2ArchShotsLight : V2ArchShots("light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V2ArchShotsDark : V2ArchShots("dark", true)
