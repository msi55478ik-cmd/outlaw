package com.jarves.mh.ui.approval

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.ButtonSpec
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawButtonPair
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.ui.theme.OutlawSpacing
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/**
 * The Poste notice after a one-time approvals move (ADR 0020 §9; F5: the old Auto → Libre of 2026-10-26), at the top of
 * Poste (F5 wires it: it had no caller). Nothing renders when [state] is null or not visible. Each project says where it
 * stands now, with one « Repasser en Auto »; then « Tout repasser en Auto » / « Compris ». The agy line shows only while
 * H0 item 0 (b) is unproven.
 */
@Composable
fun ModeMigrationNotice(state: ModeMigrationUiState?, actions: ModeMigrationActions, modifier: Modifier = Modifier) {
    if (state == null || !state.visible) return
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.lg)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surfaceRaised, shape)
            .border(1.dp, c.border, shape)
            .padding(OutlawSpacing.cardPadding)
            .testTag("mode_migration_notice"),
        verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
    ) {
        Text(
            stringResource(R.string.f5_mig_title),
            style = OutlawType.bodyMedium,
            color = c.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        // beta-4 F3 (CRITIC_COPY_R2 MUST-R2-1): Antigravity projects kept their mode (H0 item 0 (b) unproven) — a state,
        // said as one value line, not the sentence the copy cut removed.
        if (state.agyKept) {
            Text(
                stringResource(R.string.a_mig_agy_kept_value),
                style = OutlawType.body,
                color = c.textSecondary,
                modifier = Modifier.heightIn(min = OutlawSizes.touchMin).wrapContentHeight(Alignment.CenterVertically).testTag("mode_migration_agy_kept"),
            )
        }
        val largeText = isLargeText()
        state.moved.forEach { p ->
            // F5: at fontScale >= 1.3 the button goes under the name (a side-by-side row cut the name at 150 %).
            val label: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    Text(p.name, style = OutlawType.body, color = c.textPrimary)
                    Text(
                        stringResource(if (p.nowLibre) R.string.f5_mig_now_libre else R.string.f5_mig_now_ask),
                        style = OutlawType.bodySmall,
                        color = c.textSecondary,
                        modifier = Modifier.testTag("mode_migration_state_${p.projectId}"),
                    )
                }
            }
            val button: @Composable () -> Unit = {
                OutlawButton(
                    stringResource(R.string.f5_mig_back_auto),
                    { actions.restoreAuto(p.projectId) },
                    Modifier.testTag("mode_migration_restore_${p.projectId}"),
                    kind = ButtonKind.Quiet,
                )
            }
            if (largeText) {
                Column(Modifier.fillMaxWidth().testTag("mode_migration_row_${p.projectId}")) {
                    label(Modifier.fillMaxWidth())
                    button()
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin).testTag("mode_migration_row_${p.projectId}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
                ) {
                    label(Modifier.weight(1f))
                    button()
                }
            }
        }
        OutlawButtonPair(
            primary = ButtonSpec(stringResource(R.string.a_mig_ok), actions::acknowledge),
            secondary = ButtonSpec(
                stringResource(R.string.f5_mig_all_auto),
                actions::restoreAutoEverywhere,
                ButtonKind.Secondary,
                enabled = state.moved.isNotEmpty(),
            ),
        )
    }
}
