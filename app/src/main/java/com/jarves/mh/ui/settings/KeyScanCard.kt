package com.jarves.mh.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.KeyScan
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme

const val KEYSCAN_SEARCH_TAG = "v020-keyscan-search"
const val KEYSCAN_RESULT_TAG = "v020-keyscan-result"
const val KEYSCAN_STORE_TAG = "v020-keyscan-store-"

/** Where the person's key search is: not asked yet, running, or what it found. */
sealed interface KeyScanUi {
    data object Idle : KeyScanUi
    data object Searching : KeyScanUi
    data class Done(val found: List<KeyScan.Found>, val stored: Set<Int> = emptySet()) : KeyScanUi
}

/**
 * OUTLAW 0.2.0 lot I1: « Chercher mes clés dans l'Ubuntu » in the Coffre, then « Trouvé dans l'Ubuntu : OpenAI, GitHub »
 * with one row per key — the brand, ••••1234, where it is — and its own « Ranger ». Only on the person's tap; values are
 * never on screen; nothing goes to the Coffre without its « Ranger ».
 */
@Composable
fun KeyScanSection(state: KeyScanUi, onSearch: () -> Unit, onStore: (Int) -> Unit) {
    val c = OutlawTheme.colors
    InsetGroupedSection {
        when (state) {
            KeyScanUi.Idle -> InsetGroupedRow(
                title = stringResource(R.string.v020_keys_search), divider = false, chevron = true,
                modifier = Modifier.testTag(KEYSCAN_SEARCH_TAG), onClick = onSearch,
            )
            KeyScanUi.Searching -> InsetGroupedRow(title = stringResource(R.string.v020_keys_searching), divider = false)
            is KeyScanUi.Done -> if (state.found.isEmpty()) {
                InsetGroupedRow(title = stringResource(R.string.v020_keys_none), divider = false, modifier = Modifier.testTag(KEYSCAN_RESULT_TAG))
            } else {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag(KEYSCAN_RESULT_TAG)) {
                    Text(
                        stringResource(R.string.v020_keys_found, state.found.map { it.brand }.distinct().joinToString(", ")),
                        style = ObsidianType.row, color = c.textPrimary,
                    )
                    Text(stringResource(R.string.v020_keys_found_body), style = ObsidianType.caption, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
                }
                state.found.forEachIndexed { i, f ->
                    InsetGroupedRow(
                        title = f.brand + " ••••" + f.last4,
                        value = f.path,
                        trailing = {
                            if (i in state.stored) Text(stringResource(R.string.v020_keys_stored), style = ObsidianType.caption, color = c.success)
                            else TextButton(onClick = { onStore(i) }, modifier = Modifier.testTag(KEYSCAN_STORE_TAG + i)) {
                                Text(stringResource(R.string.v020_keys_store), color = c.accentText)
                            }
                        },
                        divider = i < state.found.lastIndex,
                    )
                }
            }
        }
    }
}
