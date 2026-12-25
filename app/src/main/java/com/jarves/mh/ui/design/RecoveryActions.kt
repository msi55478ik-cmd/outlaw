package com.jarves.mh.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * m4: the one action spec of a card that stopped (stop card, interrupted run, failed review…).
 * - [main]: the way forward. The first action is always a filled accent [PrimaryButton]
 *   (Réessayer, Reprendre); a second one (Changer de modèle) is a [SecondaryButton]. Side by side
 *   when they fit, else stacked full width (150 % text).
 * - [quiet]: Détails / Copier le journal as quiet text buttons, start-aligned, at their natural
 *   width; stacked start-aligned only when they do not fit. Their labels do not change when the
 *   details open ([DetailsToggle]), so the layout is the same collapsed and expanded.
 */
@Composable
fun RecoveryActions(main: (@Composable () -> Unit)?, quiet: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s1)) {
        if (main != null) AdaptiveActionRow(spacing = Space.s2) { main() }
        AdaptiveActionRow(spacing = 0.dp, stretchStacked = false) { quiet() }
    }
}

/** "Détails" with a chevron that turns; the label stays the same open or closed (same width). */
@Composable
fun DetailsToggle(label: String, expanded: Boolean, stateOpen: String, stateClosed: String, onToggle: () -> Unit) {
    val colors = OutlawTheme.colors
    TextButton(
        onClick = onToggle,
        modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (expanded) stateOpen else stateClosed },
    ) {
        Text(label, color = colors.textSecondary, maxLines = 1, softWrap = false)
        Spacer(Modifier.width(Space.s1))
        Icon(
            OutlawIcons.ChevronDown,
            contentDescription = null,
            modifier = Modifier.size(com.jarves.mh.ui.theme.OutlawSizes.iconCard).rotate(if (expanded) 180f else 0f),
            tint = colors.textSecondary,
        )
    }
}
