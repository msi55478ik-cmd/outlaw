package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import com.jarves.mh.ui.firstrun.AiPath
import com.jarves.mh.ui.firstrun.DownloadPhase
import com.jarves.mh.ui.firstrun.FirstRunAccount
import com.jarves.mh.ui.firstrun.FirstRunAiChoice
import com.jarves.mh.ui.firstrun.FirstRunLaunch
import com.jarves.mh.ui.firstrun.FirstRunUbuntu
import com.jarves.mh.ui.firstrun.FirstRunWelcome
import com.jarves.mh.ui.firstrun.Onb3KeyHelp
import com.jarves.mh.ui.firstrun.MissionBackgroundAskContent
import com.jarves.mh.ui.firstrun.Onb3Space
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.jarves.mh.ui.design.ios.OutlawSheetSurface
import com.jarves.mh.ui.firstrun.RuntimeDownloadUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Onboarding V3 goldens (Guest 2026-10-26 11:27Z « Fait un bon écran de démarrage outlaw, il est confus »): the three
 * screens before the first chat and the launch view, fr light / fr dark / ar dark RTL (goldens) + fr dark at 150 %
 * (review). [variant] goes inside the golden name, as in [FirstRunShots].
 */
abstract class FirstRunV3Shots(private val prefix: String, private val variant: String, private val dark: Boolean) : ScreenshotBase() {
    private fun name(id: String) = "${prefix}_onb3_$variant$id"
    private val mb = 1_048_576L
    private val space = Onb3Space(freeBytes = 3_100 * mb, downloadBytes = 212 * mb)
    private val key = "sk-ant-api03-" + "x".repeat(40)

    @Composable private fun ai(path: AiPath, key: String, detected: String?) =
        FirstRunAiChoice(path, {}, key, {}, detected, FirstRunAccount.CLAUDE, {}, {}, {}, {})

    /** Design loop r1: the class's own language, pinned (a long run once rendered the French welcome in Chinese). */
    private val lang get() = if (variant == "ar_") "ar" else prefix.substringBefore('_')
    @Composable private fun Pinned(content: @Composable () -> Unit) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val localized = androidx.compose.runtime.remember(lang) { com.jarves.mh.ui.LocaleHelper.applyLanguage(ctx, lang) }
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalContext provides localized,
            androidx.compose.ui.platform.LocalConfiguration provides localized.resources.configuration,
        ) { content() }
    }

    @Test fun welcome() = shot(name("welcome"), dark) { Pinned { FirstRunWelcome(lang, {}, {}) } }
    @Test fun aiKey() = shot(name("ai_key"), dark) { ai(AiPath.KEY, key, "Anthropic") }
    @Test fun aiKeyEmpty() = shot(name("ai_key_empty"), dark) { ai(AiPath.KEY, "", null) }
    @Test fun aiAccount() = shot(name("ai_account"), dark) { ai(AiPath.ACCOUNT, "", null) }
    @Test fun ubuntuStart() = shot(name("ubuntu_start"), dark) {
        FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.NOT_STARTED), space, null, false, {}, {}, {}, {})
    }
    @Test fun ubuntuDownloading() = shot(name("ubuntu_downloading"), dark) {
        FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.DOWNLOADING, 88 * mb, 212 * mb, 0.41f, bytesPerSecond = 1_200_000L), space, null, false, {}, {}, {}, null)
    }
    // Round 2 (critic M2): the raw runtime text the phone can really end on; the screen maps it to plain words in every
    // locale (so the ar golden is Arabic whatever the variant), the raw text only behind « Détails ».
    private val enospc = "java.io.IOException: write failed: ENOSPC (No space left on device)"
    private val lowSpace = Onb3Space(freeBytes = 120 * mb, downloadBytes = 212 * mb)
    @Test fun ubuntuError() = shot(name("ubuntu_error"), dark) {
        FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.INTERRUPTED, 120 * mb, 212 * mb, 0.15f), lowSpace, enospc, false, {}, {}, {}, {})
    }
    @Test fun ubuntuErrorDetails() = shot(name("ubuntu_error_details"), dark) {
        FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.INTERRUPTED, 120 * mb, 212 * mb, 0.15f), lowSpace, enospc, false, {}, {}, {}, {}, detailsInitiallyOpen = true)
    }
    @Test fun backgroundAsk() = shot(name("background_ask"), dark) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { OutlawSheetSurface { MissionBackgroundAskContent({}, {}) } }
    }
    @Test fun aiKeyHelp() = shot(name("ai_key_help"), dark) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { OutlawSheetSurface { Onb3KeyHelp() } }
    }
    @Test fun ubuntuOffline() = shot(name("ubuntu_offline"), dark) {
        FirstRunUbuntu(RuntimeDownloadUi(DownloadPhase.INTERRUPTED, 120 * mb, 212 * mb, 0.15f), space, null, true, {}, {}, {}, {})
    }
    @Test fun launch() = shot(name("launch"), dark) { FirstRunLaunch() }
    @Test fun launchSlow() = shot(name("launch_slow"), dark) { FirstRunLaunch("Démarrage…") }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class FirstRunV3ShotsFrLight : FirstRunV3Shots("fr_light", "", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FirstRunV3ShotsFrDark : FirstRunV3Shots("fr_dark", "", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class FirstRunV3ShotsArDark : FirstRunV3Shots("fr_dark", "ar_", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class FirstRunV3ShotsFrDarkLargeFont : FirstRunV3Shots("fr_dark", "font150_", true)

@Config(sdk = [35], qualifiers = "es-w360dp-h806dp-xhdpi")
class FirstRunV3ShotsEsLight : FirstRunV3Shots("es_light", "", false)

@Config(sdk = [35], qualifiers = "hi-w360dp-h806dp-xhdpi")
class FirstRunV3ShotsHiLight : FirstRunV3Shots("hi_light", "", false)

@Config(sdk = [35], qualifiers = "ru-w360dp-h806dp-xhdpi")
class FirstRunV3ShotsRuLight : FirstRunV3Shots("ru_light", "", false)

@Config(sdk = [35], qualifiers = "zh-w360dp-h806dp-xhdpi")
class FirstRunV3ShotsZhLight : FirstRunV3Shots("zh_light", "", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class FirstRunV3ShotsEnLight : FirstRunV3Shots("en_light", "", false)

/** Design loop (Nov 9): the RTL pass in Light, beside the Light / Dark French ones. */
@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class FirstRunV3ShotsArLight : FirstRunV3Shots("fr_light", "ar_", false)
