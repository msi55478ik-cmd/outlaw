package com.jarves.mh.ui.boot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.PocketTheme

const val BOOT_RECOVERY_TAG = "boot_recovery"
const val BOOT_RECOVERY_SAFE_TAG = "boot_recovery_safe"
const val BOOT_RECOVERY_RETRY_TAG = "boot_recovery_retry"
const val BOOT_RECOVERY_SHARE_TAG = "boot_recovery_share"

/**
 * 0.2.5.1: the launch after one that crashed. Nothing of the app is started behind it (no engine, no run, no view model):
 * the person opens Outlaw in « mode sûr » (the optional background parts and drawn formulas stay off this time), tries
 * again normally, or sends the crash report. The shipped look (no Atelier tokens, nothing read from disk).
 */
@Composable
fun BootRecoveryScreen(
    report: String?,
    onSafeMode: () -> Unit,
    onRetry: () -> Unit,
    onShare: (String) -> Unit,
) {
    PocketTheme(tokens = com.jarves.mh.atelier.DesignTokens.DEFAULT) {
        val c = OutlawTheme.colors
        Box(Modifier.fillMaxSize().background(c.background).safeDrawingPadding().testTag(BOOT_RECOVERY_TAG)) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.v0251_boot_title), color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.v0251_boot_body), color = c.textSecondary, fontSize = 16.sp)
                if (report != null) {
                    Text(
                        report.take(REPORT_SHOWN_CHARS),
                        color = c.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                            .background(c.surfaceRaised, RoundedCornerShape(12.dp))
                            .verticalScroll(rememberScrollState()).padding(12.dp),
                    )
                }
                Button(onClick = onSafeMode, modifier = Modifier.fillMaxWidth().testTag(BOOT_RECOVERY_SAFE_TAG)) {
                    Text(stringResource(R.string.v0251_boot_safe))
                }
                OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth().testTag(BOOT_RECOVERY_RETRY_TAG)) {
                    Text(stringResource(R.string.v0251_boot_retry))
                }
                if (report != null) {
                    TextButton(onClick = { onShare(report) }, modifier = Modifier.fillMaxWidth().testTag(BOOT_RECOVERY_SHARE_TAG)) {
                        Text(stringResource(R.string.v0251_boot_share))
                    }
                }
            }
        }
    }
}

private const val REPORT_SHOWN_CHARS = 2_000
