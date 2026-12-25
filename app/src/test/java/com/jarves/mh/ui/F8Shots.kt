package com.jarves.mh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.agent.OutlawTierState
import com.jarves.mh.outlaw.agent.ResolvedKey
import com.jarves.mh.outlaw.provider.Presets
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.runtime.ClaudeSignIn
import com.jarves.mh.runtime.ClaudeSignInState
import com.jarves.mh.ui.engines.ClaudeSignInRows
import com.jarves.mh.ui.picker.OutlawTierSection
import com.jarves.mh.ui.picker.pickerKeysSample
import org.junit.Test
import org.robolectric.annotation.Config

/** F8 (beta 4): « Niveau » (Éco / Normal / Max) in the Outlaw picker, and Claude's « Se connecter » row. */
abstract class F8Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun golden(name: String, content: @Composable () -> Unit) {
        val n = "${prefix}_f8_$name"
        shot(n, dark, content = content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }

    /** Max chosen; the run took Claude Opus on the sample's first key. */
    @Test fun tierMax() = golden("tier_max") {
        val state = OutlawTierState()
        val key = pickerKeysSample.first()
        state.set(object : OutlawTierState.Prefs { override fun read(): String? = null; override fun write(id: String) = Unit }, Presets.MAX)
        state.record(Presets.MAX, ResolvedKey(ProviderConfig(key.provider, "claude-opus-4-1-20250805", key.alias), key.label))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { OutlawTierSection(pickerKeysSample, state) }
    }

    @Test fun signInWaiting() = golden("signin_waiting") {
        Column(Modifier.padding(16.dp)) {
            ClaudeSignInRows(ClaudeSignInState.Waiting("https://claude.com/cai/oauth/authorize?code=true"), {}, {})
        }
    }

    @Test fun signInRefused() = golden("signin_refused") {
        Column(Modifier.padding(16.dp)) { ClaudeSignInRows(ClaudeSignInState.Failed(ClaudeSignIn.Reason.CODE_REFUSED), {}, {}) }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F8ShotsFrLight : F8Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F8ShotsFrDark : F8Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class F8ShotsArLight : F8Shots("ar_light", false)
