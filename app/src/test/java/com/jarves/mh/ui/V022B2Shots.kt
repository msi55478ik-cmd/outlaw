package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 builder B2 goldens (fr light + fr dark; Arabic RTL under the fr_dark prefix). */
internal val V022B2_GOLDEN_SHOTS = listOf("plus_sheet", "avatars", "autorisations").flatMap { listOf("_v022b2_$it", "_v022b2_ar_$it") }.toSet()

abstract class V022B2Shots(private val variant: String, private val dark: Boolean, protected val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v022b2_$tag$s"
    private fun golden(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        shot(name, dark, checkContrast = true, content = content)
        if (V022B2_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    /** Gemini / Claude « + »: three large tiles, then the list (the sheet's body; the scrim stands in for the chat). */
    @Test fun plusSheet() = golden(n("plus_sheet")) {
        val c = OutlawTheme.colors
        Box(Modifier.fillMaxSize().background(c.sidebar)) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.background, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(top = 24.dp)) {
                ComposerPlusSheetContent({}, {}, {}, listOf(
                    PlusRow(androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.obs_plus_video), Icons.Outlined.Movie, "v") {},
                    PlusRow(androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.obs_plus_audio), Icons.Outlined.GraphicEq, "a") {},
                ))
            }
        }
    }

    /** Emoji avatars in full colour on their neutral tile (hero 96, list 52, header 36), beside an existing mascot agent. */
    @Test fun avatars() = golden(n("avatars")) {
        val c = OutlawTheme.colors
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(c.background).padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
            androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                listOf("🦊", "🐙", "🧭").forEach { com.jarves.mh.ui.myagents.EmojiAvatar(it, 96.dp) }
            }
            listOf("🦉" to "Léa", "🌿" to "Max", "🚀" to "Nova").forEach { (e, name) ->
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    com.jarves.mh.ui.myagents.AgentAvatar(com.jarves.mh.outlaw.agents.PersonalAgent(id = name, name = name, role = "r", emoji = e, tint = "CORAL"), 52.dp, running = name == "Max")
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 12.dp))
                    androidx.compose.material3.Text(name, color = c.textPrimary)
                }
            }
            androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                com.jarves.mh.ui.myagents.EmojiAvatar("💡", 36.dp)
                com.jarves.mh.ui.myagents.AgentAvatar(com.jarves.mh.outlaw.agents.PersonalAgent(id = "j", name = "Jules", role = "r", mascot = com.jarves.mh.outlaw.agents.AgentMascot.JULES.name), 36.dp)
            }
        }
    }

    /** Top 20 n°4 (ChatGPT / Claude settings, Hark's history): one agent's « Autorisations ». */
    @Test fun autorisations() = golden(n("autorisations")) {
        val c = OutlawTheme.colors
        val now = 1_800_000_000_000L
        val day = 24L * 3600 * 1000
        val ar = tag == "ar_"
        val h = listOf(
            com.jarves.mh.hooks.ApprovalHistory.Entry(now - 2 * 3600_000L, "j", if (ar) "إرسال بريد إلى sara@example.com؟" else "Envoyer un e-mail à lea@example.com ?", com.jarves.mh.hooks.ApprovalHistory.Outcome.REFUSED),
            com.jarves.mh.hooks.ApprovalHistory.Entry(now - 2 * day, "j", if (ar) "تثبيت lodash؟" else "Installer lodash ?", com.jarves.mh.hooks.ApprovalHistory.Outcome.ALLOWED),
            com.jarves.mh.hooks.ApprovalHistory.Entry(now - 5 * day, "j", if (ar) "تعديل App.kt؟" else "Modifier App.kt ?", com.jarves.mh.hooks.ApprovalHistory.Outcome.ALWAYS),
        )
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(com.jarves.mh.ui.design.ios.IosColors.groupedBackground(c)).padding(top = 12.dp)) {
            com.jarves.mh.ui.approval.AutorisationsSections(listOf("./gradlew test" to 6, "src/App.kt" to 3), h, now, onRevoke = {}, onAllowRetry = {})
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022B2ShotsFrLight : V022B2Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022B2ShotsFrDark : V022B2Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022B2ShotsArDark : V022B2Shots("fr_dark", true, "ar_")
