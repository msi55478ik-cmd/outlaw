package com.jarves.mh.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * B0 (0.5): Material3 1.4 restyled OutlinedButton (label Primary → OnSurfaceVariant, outline Outline →
 * OutlineVariant, disabled label OnSurface → OnSurfaceVariant). That dims « Refuser », « Enregistrer »,
 * « Tout défaire »… below the A11y audit's floor, so the base keeps the Material3 1.3 values: same
 * signature as material3's OutlinedButton, 1.3 defaults. Lane T replaces this with the Graphite kit.
 */
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors = outlinedButtonColorsM3v13(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = outlinedButtonBorderM3v13(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.OutlinedButton(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    colors = colors,
    elevation = elevation,
    border = border,
    contentPadding = contentPadding,
    interactionSource = interactionSource,
    content = content,
)

/** Material3 1.3.x OutlinedButton colors: Primary label, OnSurface 38 % when disabled. */
@Composable
fun outlinedButtonColorsM3v13(): ButtonColors = ButtonDefaults.outlinedButtonColors(
    contentColor = MaterialTheme.colorScheme.primary,
    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
)

/** Material3 1.3.x OutlinedButton border: 1 dp Outline, 12 % when disabled. */
@Composable
fun outlinedButtonBorderM3v13(enabled: Boolean = true): BorderStroke {
    val outline = MaterialTheme.colorScheme.outline
    return BorderStroke(1.dp, if (enabled) outline else outline.copy(alpha = 0.12f))
}

/**
 * B0 (0.5): Material3 1.4 moved the disabled TextButton label from OnSurface 38 % to OnSurfaceVariant 38 %,
 * which drops « Enregistrer » (disabled) under the A11y audit's 2.3:1 floor. Same signature as material3's
 * TextButton with the 1.3 colors; lane T replaces it with the Graphite kit.
 */
@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.textShape,
    colors: ButtonColors = textButtonColorsM3v13(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.TextButton(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    colors = colors,
    elevation = elevation,
    border = border,
    contentPadding = contentPadding,
    interactionSource = interactionSource,
    content = content,
)

/** Material3 1.3.x TextButton colors: Primary label, OnSurface 38 % when disabled. */
@Composable
fun textButtonColorsM3v13(): ButtonColors = ButtonDefaults.textButtonColors(
    contentColor = MaterialTheme.colorScheme.primary,
    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
)
