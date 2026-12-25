package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * beta-4 F1 (critic B1 R5 S-R5-1): Arabic paths as drawn. Every ar path uses « ‏←‏ » (ArPathArrowScanTest); this golden
 * shows the arrow pointing left, from each step to the next, with Arabic steps, Latin steps (Connecteurs' help lines)
 * and numbers. fr_dark_b4_ar_paths (the appr pattern: ar shots under the fr prefixes).
 */
@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ArPathArrowShots : ScreenshotBase() {
    @Test fun paths() = shot("fr_dark_b4_ar_paths", true) {
        val c = OutlawTheme.colors
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                stringResource(R.string.f22h_delete_body),
                stringResource(R.string.cb2_key_masked_toast),
                stringResource(R.string.cb2_help_github),
                stringResource(R.string.cb2_help_slack),
                stringResource(R.string.cb2_help_calendar),
                stringResource(R.string.godot_tool_not_installed),
                stringResource(R.string.rt_diff_too_large, 1200, 800),
            ).forEach { line ->
                Text(line, style = OutlawType.body, color = c.textPrimary, modifier = Modifier.fillMaxWidth())
                HorizontalDivider(color = c.border)
            }
        }
    }
}
