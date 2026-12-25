package com.jarves.mh.ui.glass

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.SegmentedControl
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * DS-LEAD: the visible « Effets de verre : Actifs / Réduits (raison) » row with its manual override
 * (Auto / Complet / Allégé). A small composable the settings screen hosts (s4 owns SettingsScreen; it places this row).
 * « Complet » is the person's override: the session governor no longer caps it (GlassPolicy.decide).
 */
@Composable
fun GlassEffectsRow(
    modifier: Modifier = Modifier,
    state: GlassUiState = LocalGlass.current,
    controller: GlassController? = LocalGlassController.current,
    /** Fixed selection for previews/goldens; null = the controller's observable choice (RV-DSLEAD MUST-1). */
    quality: GlassQuality? = null,
    onQuality: (GlassQuality) -> Unit = { q -> controller?.setQuality(q) },
) {
    val c = OutlawTheme.colors
    // Observable state, not a plain read: the thumb follows the saved choice even when the tier does not change.
    val observed = controller?.prefsState?.collectAsStateWithLifecycle()
    val selected = quality ?: observed?.value?.quality ?: GlassQuality.AUTO
    val effects = GlassStatus.effects(state.tier)
    val status = stringResource(if (effects == GlassEffects.ACTIFS) R.string.ds_glass_effects_on else R.string.ds_glass_effects_reduced)
    val reason = GlassStatus.reasonGroup(state.reason)?.let { stringResource(reasonLabel(it)) }
    val subtitle = if (effects == GlassEffects.REDUITS && reason != null) "$status${com.jarves.mh.ui.design.joinSeparator()}$reason" else status
    Column(
        modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.ds_glass_effects_title), style = OutlawTheme.type.body, color = c.textPrimary)
        Text(
            subtitle,
            style = OutlawTheme.type.bodySmall,
            color = if (effects == GlassEffects.ACTIFS) c.textSecondary else c.warning,
            modifier = Modifier.semantics { stateDescription = subtitle },
        )
        // beta2: what « Auto » does, said where the choice is made (wraps, never cut).
        SegmentedControl(
            options = listOf(
                stringResource(R.string.m_quality_auto),
                stringResource(R.string.m_quality_complet),
                stringResource(R.string.m_quality_allege),
            ),
            selectedIndex = GlassQuality.entries.indexOf(selected),
            onSelect = { i -> onQuality(GlassQuality.entries[i]) },
        )
    }
}

fun reasonLabel(group: GlassReasonGroup): Int = when (group) {
    GlassReasonGroup.POWER_SAVE -> R.string.ds_glass_reason_power_save
    GlassReasonGroup.THERMAL -> R.string.ds_glass_reason_thermal
    GlassReasonGroup.CONTRAST -> R.string.ds_glass_reason_contrast
    GlassReasonGroup.TEINTE -> R.string.ds_glass_reason_teinte
    GlassReasonGroup.OLD_ANDROID -> R.string.ds_glass_reason_old_android
    GlassReasonGroup.JANK -> R.string.ds_glass_reason_jank
    GlassReasonGroup.SETTING -> R.string.ds_glass_reason_setting
    GlassReasonGroup.BATTERY -> R.string.ds_glass_reason_battery
    GlassReasonGroup.UNAVAILABLE -> R.string.ds_glass_reason_unavailable
}
