package com.jarves.mh.ui.settings

import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.jarves.mh.ui.design.ios.IosColors
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.obsidian.MIN_TOUCH
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme

const val SETTINGS_SEARCH_TAG = "settings-search"
/** The whole pinned bar (fade + capsule): page text under it is occluded, not meant to be read there. */
const val SETTINGS_SEARCH_BAR_TAG = "settings-search-bar"

/**
 * 2.1 finesse: the search pinned at the foot of Réglages (ChatGPT's « Rechercher dans les paramètres »): one slim capsule
 * with a hairline, a thin search glyph, the field and, once something is typed, a clear button. Above the keyboard.
 */
@Composable
fun SettingsSearchBar(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val hint = stringResource(R.string.fin_settings_search)
    val focus = LocalFocusManager.current
    // Back clears the search first (then leaves the page as before).
    BackHandler(enabled = query.isNotEmpty()) { onQuery(""); focus.clearFocus() }
    val page = IosColors.groupedBackground(c)
    Row(
        modifier
            .fillMaxWidth()
            .testTag(SETTINGS_SEARCH_BAR_TAG)
            // 0.2.0 ST5: the page colour, solid, behind the capsule (the page's own short fade sits just above it): rows
            // scroll away under a clean edge, never through the capsule and never under a veil.
            .background(page)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = MIN_TOUCH)
            .clip(RoundedCornerShape(50))
            .background(if (c.isDark) c.surfaceRaised else c.surface)
            .border(0.5.dp, c.border, RoundedCornerShape(50))
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Search, null, Modifier.size(18.dp), tint = c.textSecondary)
        Spacer(Modifier.width(10.dp))
        // The field itself is the 48 dp target (the whole capsule height), the hint drawn inside it (A11yAudit: small target).
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            // A search, not prose: no autocorrect learning what is typed here; the action key closes the keyboard.
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false, keyboardType = KeyboardType.Text),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            textStyle = ObsidianType.quietRow.copy(color = c.textPrimary),
            cursorBrush = SolidColor(c.accent),
            modifier = Modifier.weight(1f).heightIn(min = MIN_TOUCH).semantics { contentDescription = hint }.testTag(SETTINGS_SEARCH_TAG),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            hint, style = ObsidianType.quietRow, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clearAndSetSemantics { },
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Icon(
                OutlawIcons.Close, stringResource(R.string.n_search_close),
                Modifier.size(MIN_TOUCH).clip(RoundedCornerShape(50)).clickable(role = Role.Button) { onQuery("") }.padding(15.dp),
                tint = c.textSecondary,
            )
        } else {
            Spacer(Modifier.width(16.dp))
        }
    }
}
