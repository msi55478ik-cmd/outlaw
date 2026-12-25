package com.jarves.mh.ui.picker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.outlaw.agent.OutlawKeySource
import com.jarves.mh.outlaw.agent.OutlawTierState
import com.jarves.mh.outlaw.provider.Preset
import com.jarves.mh.outlaw.provider.Presets
import com.jarves.mh.outlaw.provider.ProviderKey

/** F8: the level's name in the phone's language. */
internal fun tierLabelRes(p: Preset): Int = when (p.id) {
    Presets.ECO.id -> R.string.f8_tier_eco
    Presets.MAX.id -> R.string.f8_tier_max
    else -> R.string.f8_tier_normal
}

/**
 * F8 (beta 4): « Niveau » in the Outlaw picker — Éco, Normal, Max. A tap keeps the level ([OutlawTierState]) and the
 * engine resolves it at once; the chosen row shows the model that level really took (its key still present), nothing
 * before a run or the wiring has resolved it.
 */
@Composable
internal fun OutlawTierSection(
    keys: List<ProviderKey>,
    state: OutlawTierState = OutlawTierState.app,
    /** v23-int (F8 NIT-6): Antigravity's shared Gemini key is a candidate only while it is saved. */
    sharedGemini: Boolean = true,
) {
    val context = LocalContext.current
    val tier by state.tier.collectAsState()
    val taken by state.taken.collectAsState()
    val aliases = keys.map { it.alias }.toSet() + listOfNotNull(OutlawKeySource.SHARED_GEMINI_ALIAS.takeIf { sharedGemini })
    PickerSection(stringResource(R.string.f8_tier_title))
    PickerGroup {
        Presets.ALL.forEachIndexed { i, p ->
            val selected = p.id == tier.id
            ChoiceLine(
                title = stringResource(tierLabelRes(p)),
                detail = if (selected) state.modelFor(p, aliases, taken) else null,
                selected = selected,
                tag = "picker_tier_${p.id}",
                onClick = { if (!selected) state.set(OutlawTierState.SharedPrefs(context), p) },
                divider = i < Presets.ALL.lastIndex,
                detailIsId = true,
            )
        }
    }
}
