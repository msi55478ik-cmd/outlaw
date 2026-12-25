package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import com.jarves.mh.harness.AgyAccountBlock
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.runtime.AgyPin
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.ui.engines.EnginesScreen
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.onRoot
import org.junit.Test
import org.robolectric.annotation.Config

/** Lane S1 « Moteurs » goldens: the list, Antigravity's 403 card, the Outlaw engine open (dark/light × font 1.0/1.5 + AR). */
abstract class EnginesShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun golden(name: String, checkContrast: Boolean = true, content: @Composable () -> Unit) {
        val n = "${prefix}_s1_$name"
        shot(n, dark, checkContrast = checkContrast, content = content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }

    @Test fun list() = golden("engines_list") {
        EnginesUnderTest(
            readyState(dark).copy(
                agentKind = AgentKind.OUTLAW,
                installedAgentVersions = mapOf(
                    AgentKind.ANTIGRAVITY to AgyPin.VERSION,
                    AgentKind.CLAUDE_CODE to "2.1.200",
                    AgentKind.CURSOR to AcpEngines.CURSOR_VERSION,
                ),
                agentUpdates = mapOf(AgentKind.CLAUDE_CODE to AgentUpdateInfo("2.1.200", "2.1.263")),
                antigravityAccountBlock = AgyAccountBlock(url = null, raw = "403 VALIDATION_REQUIRED"),
                openCodeInstalled = true,
                openCodeVersion = "1.19.0",
            ),
            outlawKeys = OutlawKeyActions(keys = listOf(s1Key("gemini:1", ProviderId.GEMINI, KeyStatus.OK))),
            acpAuth = AcpAuthActions(hasToken = { it == AgentKind.CURSOR }),
            providerConfigured = { it == AgentKind.CLAUDE_CODE },
            initiallyOpen = false,
        )
    }

    @Test fun antigravity403() = golden("engines_agy_403") {
        EnginesUnderTest(
            readyState(dark).copy(
                agentKind = AgentKind.ANTIGRAVITY,
                installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to AgyPin.VERSION),
                antigravityAccountBlock = AgyAccountBlock(url = null, raw = "403 VALIDATION_REQUIRED"),
            ),
        )
    }

    // The keys card's « Enregistrer et vérifier » is disabled until a key is pasted (Material's dimmed disabled text,
    // exempt from the contrast rule); every other text of this shot is checked in engines_list / engines_agy_403.
    @Test fun outlawOpen() = golden("engines_outlaw", checkContrast = false) {
        EnginesUnderTest(
            readyState(dark).copy(agentKind = AgentKind.OUTLAW),
            outlawKeys = OutlawKeyActions(
                keys = listOf(
                    s1Key("gemini:1", ProviderId.GEMINI, KeyStatus.INVALID),
                    s1Key("deepseek:1", ProviderId.DEEPSEEK, KeyStatus.OK),
                    // LOGOS2-c: the OpenAI-compatible letter badge in a 26 dp key tile (DR/RV SHOULD: never shown before).
                    s1Key("custom:1", ProviderId.OPENAI_COMPATIBLE, KeyStatus.UNCHECKED),
                ),
            ),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class EnginesShotsFrLight : EnginesShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class EnginesShotsFrDark : EnginesShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class EnginesShotsFrLightLargeFont : EnginesShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class EnginesShotsFrDarkLargeFont : EnginesShots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class EnginesShotsArLight : EnginesShots("ar_light", false)
