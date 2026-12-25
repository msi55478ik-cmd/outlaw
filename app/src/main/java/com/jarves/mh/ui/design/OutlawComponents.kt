// Outlaw 0.5 design components (lane T). Public API = the contract lanes M, A, N, F1, P, S build on.
// Graphite: inverted-neutral primary, tonal secondary, one accent for state only (needs-you dot, busy cursor,
// pending border). Disabled labels use textTertiary (>= 4.5:1, readable in sunlight on the itel), the missing
// fill is the disabled cue; textDisabled is for glyph-only decoration. Every control has a 48 dp hit area; nothing under 12 sp; at fontScale >= 1.3 rows grow
// instead of truncating and button pairs stack with the primary on top (tokens.json components.buttonOrder).
package com.jarves.mh.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawColors
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.ui.theme.OutlawSpacing
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType
import com.jarves.mh.ui.design.ios.OutlawSwitch

// ---------------------------------------------------------------------------------------------
// Buttons
// ---------------------------------------------------------------------------------------------

/**
 * Primary = inverted neutral fill; Secondary = tonal (overlay) fill; Quiet = text only; Danger = danger text on tonal;
 * Accent = the one action colour (emerald) — the agent side's cards (gauntlet R3: no ink-black action next to emerald).
 */
enum class ButtonKind { Primary, Secondary, Quiet, Danger, Accent }

/** One button of a pair or an action row, as data (immutable UI state). */
@Immutable
data class ButtonSpec(
    val text: String,
    val onClick: () -> Unit,
    val kind: ButtonKind = ButtonKind.Primary,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
)

internal data class ButtonColors(val container: Color, val content: Color)

internal fun buttonColors(c: OutlawColors, kind: ButtonKind, enabled: Boolean): ButtonColors = when {
    !enabled && kind == ButtonKind.Quiet -> ButtonColors(Color.Transparent, c.textTertiary)
    !enabled -> ButtonColors(c.surfaceRaised, c.textTertiary)
    kind == ButtonKind.Primary -> ButtonColors(c.primary, c.onPrimary)
    kind == ButtonKind.Accent -> ButtonColors(c.accent, c.onAccent)
    kind == ButtonKind.Secondary -> ButtonColors(c.surfaceOverlay, c.textPrimary)
    kind == ButtonKind.Danger -> ButtonColors(c.surfaceOverlay, c.danger)
    else -> ButtonColors(Color.Transparent, c.textPrimary)
}

/**
 * 48 dp min pill button, label 14/600 (tokens.json components.buttonPrimary / buttonSecondary). Labels wrap to 2 lines;
 * at fontScale >= 1.3 they wrap without a line limit and the button grows in height (never under 48 dp).
 */
@Composable
fun OutlawButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = buttonColors(OutlawTheme.colors, kind, enabled)
    val shape = RoundedCornerShape(OutlawTheme.radius.button)
    val largeText = isLargeText()
    Row(
        modifier
            .heightIn(min = OutlawSizes.button)
            .clip(shape)
            .background(colors.container, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (kind == ButtonKind.Quiet) OutlawSpacing.x3 else OutlawSpacing.x5, vertical = OutlawSpacing.x2),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(OutlawSizes.iconSmall + 2.dp), tint = colors.content)
            Spacer(Modifier.width(OutlawSpacing.x2))
        }
        Text(
            text,
            style = OutlawType.labelLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W600),
            color = colors.content,
            // At fontScale >= 1.3 the label wraps freely and the pill grows (no cut words at 1.5x); below, 2 lines.
            maxLines = if (largeText) Int.MAX_VALUE else 2,
            overflow = if (largeText) TextOverflow.Clip else TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun OutlawButton(spec: ButtonSpec, modifier: Modifier = Modifier) =
    OutlawButton(spec.text, spec.onClick, modifier, spec.kind, spec.icon, spec.enabled)

/**
 * A primary + secondary pair: secondary left, primary right, equal width; stacked full width with the
 * primary on top at fontScale >= 1.3 (tokens.json components.buttonOrder).
 */
@Composable
fun OutlawButtonPair(primary: ButtonSpec, secondary: ButtonSpec, modifier: Modifier = Modifier) {
    if (isLargeText()) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
            OutlawButton(primary, Modifier.fillMaxWidth())
            OutlawButton(secondary, Modifier.fillMaxWidth())
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
            OutlawButton(secondary, Modifier.weight(1f))
            OutlawButton(primary, Modifier.weight(1f))
        }
    }
}

/** Plain = icon only; Inner = glass inner-control fill (+, mic, secondary Stop); Filled = primary fill (send). */
enum class IconButtonStyle { Plain, Inner, Filled }

/** 40 dp visual (24 dp icon area for Plain) inside a 48 dp hit box. [contentDescription] is required (TalkBack). */
@Composable
fun OutlawIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: IconButtonStyle = IconButtonStyle.Plain,
    enabled: Boolean = true,
    active: Boolean = false,
) {
    val c = OutlawTheme.colors
    val g = OutlawTheme.glass
    val (fill, tint) = when {
        !enabled -> Color.Transparent to c.textTertiary
        style == IconButtonStyle.Filled -> c.primary to c.onPrimary
        style == IconButtonStyle.Inner -> g.innerFill to c.textPrimary
        active -> Color.Transparent to c.textPrimary
        else -> Color.Transparent to c.textSecondary
    }
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(OutlawSizes.touchMin)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(OutlawSizes.composerButton)
                .then(if (style == IconButtonStyle.Inner) Modifier.border(0.5.dp, g.innerRing, CircleShape) else Modifier)
                .background(fill, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(OutlawSizes.iconMedium), tint = tint)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Chips
// ---------------------------------------------------------------------------------------------

/** 36 dp visual chip in a 48 dp hit area, label 13/500; selected = inverted neutral (never the accent). */
@Composable
fun OutlawChip(
    label: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val c = OutlawTheme.colors
    val g = OutlawTheme.glass
    val shape = RoundedCornerShape(OutlawTheme.radius.button)
    val fill = if (selected) c.primary else g.innerFill
    val content = when {
        !enabled -> c.textTertiary
        selected -> c.onPrimary
        else -> c.textPrimary
    }
    // The 48 dp box is the clickable / semantic node (touch-target audit); the ripple stays inside the 36 dp pill.
    val interaction = remember { MutableInteractionSource() }
    val click = if (onClick != null) {
        Modifier.clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
    } else Modifier
    // click outside the min-size layout so the clickable node measures the 48 dp box, not the pill inside it.
    Box(modifier.then(click).minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .heightIn(min = OutlawSizes.chip)
                .clip(shape)
                .background(fill, shape)
                .then(if (selected) Modifier else Modifier.border(0.5.dp, g.innerRing, shape))
                .then(if (onClick != null) Modifier.indication(interaction, LocalIndication.current) else Modifier)
                .padding(horizontal = OutlawSpacing.x3, vertical = OutlawSpacing.x1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, null, Modifier.size(OutlawSizes.iconSmall), tint = content)
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = OutlawType.labelMedium, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (trailingIcon != null) {
                Spacer(Modifier.width(4.dp))
                Icon(trailingIcon, null, Modifier.size(OutlawSizes.iconSmall), tint = if (selected) content else c.textSecondary)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Rows
// ---------------------------------------------------------------------------------------------

/** Trailing part of a row, as data. */
@Immutable
sealed interface RowTrailing {
    data object None : RowTrailing
    data object Chevron : RowTrailing
    data class Value(val text: String) : RowTrailing
    data class Toggle(val checked: Boolean, val onCheckedChange: (Boolean) -> Unit) : RowTrailing
}

/**
 * List row: min 48 dp (52+ with a subtitle), 20 dp line icon in textSecondary, title 15/500, subtitle 13/400.
 * At fontScale >= 1.3 title and subtitle wrap instead of truncating.
 */
@Composable
fun OutlawRow(
    title: String,
    modifier: Modifier = Modifier,
    /** 2.2 copy cut: a short state under the title (≤ 4 words, no final period; CopyRulesTest), never a description. */
    value: String? = null,
    leadingIcon: ImageVector? = null,
    trailing: RowTrailing = RowTrailing.None,
    onClick: (() -> Unit)? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val c = OutlawTheme.colors
    val large = isLargeText()
    val titleColor = when {
        !enabled -> c.textTertiary
        danger -> c.danger
        else -> c.textPrimary
    }
    val rowClick = when {
        trailing is RowTrailing.Toggle -> Modifier.clickable(enabled = enabled, role = Role.Switch) { trailing.onCheckedChange(!trailing.checked) }
        onClick != null -> Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Row(
        modifier
            .fillMaxWidth()
            .then(rowClick)
            .heightIn(min = if (value != null) 56.dp else OutlawSpacing.rowHeight)
            .padding(horizontal = OutlawSpacing.x4, vertical = OutlawSpacing.x2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, Modifier.size(OutlawSizes.iconMedium), tint = if (danger) c.danger else c.textSecondary)
            Spacer(Modifier.width(OutlawSpacing.x4))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = OutlawType.titleSmall,
                color = titleColor,
                maxLines = if (large) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (value != null) {
                Text(
                    value,
                    style = OutlawType.bodySmall,
                    color = if (enabled) c.textSecondary else c.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when (trailing) {
            RowTrailing.None -> Unit
            RowTrailing.Chevron -> {
                Spacer(Modifier.width(OutlawSpacing.x3))
                Icon(OutlawIcons.ChevronRight, null, Modifier.size(OutlawSizes.iconMedium), tint = c.textTertiary)
            }
            is RowTrailing.Value -> {
                Spacer(Modifier.width(OutlawSpacing.x3))
                Text(
                    trailing.text,
                    style = OutlawType.bodyMedium,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 160.dp),
                )
            }
            is RowTrailing.Toggle -> {
                Spacer(Modifier.width(OutlawSpacing.x3))
                OutlawSwitch(checked = trailing.checked, onCheckedChange = null, enabled = enabled)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Pills (status)
// ---------------------------------------------------------------------------------------------

/** What a status pill says, as data. Only [NeedsYou] and [Busy] carry the accent (state only). */
@Immutable
sealed interface PillState {
    /** Amber 8 dp dot + label (« Attend ta validation ») + optional elapsed time in tabular figures. */
    data class NeedsYou(val label: String, val elapsed: String? = null) : PillState
    /** The busy cursor block (static here; lane M animates it) + the current verb. */
    data class Busy(val label: String) : PillState
    data class Neutral(val label: String, val icon: ImageVector? = null) : PillState
    /** Diff stat « +12 −3 »: the only place green and red appear (as text). */
    data class Diff(val added: Int, val removed: Int) : PillState
    /** Done: check-circle in textPrimary (no green state hue). */
    data class Done(val label: String) : PillState
}

/** 28 dp visual status pill on surfaceRaised, label 13/500; a click target only when [onClick] is set. */
@Composable
fun OutlawPill(state: PillState, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.button)
    val click = if (onClick != null) Modifier.minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(
        modifier
            .then(click)
            .heightIn(min = 28.dp)
            .clip(shape)
            .background(c.surfaceRaised, shape)
            .padding(horizontal = OutlawSpacing.x3, vertical = OutlawSpacing.x1),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val label = OutlawType.labelMedium
        when (state) {
            is PillState.NeedsYou -> {
                NeedsYouDot()
                Text(state.label, style = label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (state.elapsed != null) Text(state.elapsed, style = label.tabular(), color = c.textSecondary, maxLines = 1)
            }
            is PillState.Busy -> {
                BusyCursor()
                Text(state.label, style = label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            is PillState.Neutral -> {
                if (state.icon != null) Icon(state.icon, null, Modifier.size(OutlawSizes.iconSmall), tint = c.textSecondary)
                Text(state.label, style = label, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            is PillState.Diff -> {
                Text("+${state.added}", style = label.tabular(), color = c.success, maxLines = 1)
                Text("\u2212${state.removed}", style = label.tabular(), color = c.danger, maxLines = 1)
            }
            is PillState.Done -> {
                Icon(OutlawIcons.CheckCircle, null, Modifier.size(OutlawSizes.iconSmall), tint = c.textPrimary)
                Text(state.label, style = label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Inter tabular figures for numbers in running text (tokens.json components.numbers). */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

// ---------------------------------------------------------------------------------------------
// Inputs
// ---------------------------------------------------------------------------------------------

/**
 * Text field: 48 dp min, surface fill, 1 dp border (borderStrong; textPrimary when focused is lane MI's),
 * label above (13/500), placeholder in textSecondary (never textTertiary), supporting / error text below.
 */
/**
 * 0.2.0 ST8: the filled field's soft grey (like « Créer un agent »): a light veil of ink over whatever card it sits on —
 * 6 % black in light, 10 % white in dark — so the block shows on a grey card as on a white one.
 */
internal fun filledFieldColor(dark: Boolean): androidx.compose.ui.graphics.Color =
    if (dark) androidx.compose.ui.graphics.Color(0x1AFFFFFF) else androidx.compose.ui.graphics.Color(0x0F000000)

@Composable
fun OutlawTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    mono: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    /** e.g. PasswordVisualTransformation() for a secret that is never shown back (MCP1 keys). */
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    /** 0.2.0 ST8 (Stitch): the soft grey block of « Créer un agent », no outline (a red one only on an error). */
    filled: Boolean = false,
) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.md)
    val fieldFill = if (filled) filledFieldColor(c.isDark) else c.surface
    val style = (if (mono) OutlawType.code else OutlawType.bodyMedium).copy(color = if (enabled) c.textPrimary else c.textTertiary)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) Text(label, style = OutlawType.labelMedium, color = c.textSecondary)
        // A4 (2.1): a secret field (masked) keeps FLAG_SECURE on the window while composed.
        if (visualTransformation is androidx.compose.ui.text.input.PasswordVisualTransformation) com.jarves.mh.ui.approval.SecureWindow()
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            textStyle = style,
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = keyboardOptions,
            visualTransformation = visualTransformation,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { if (label != null) contentDescription = label },
            decorationBox = { inner ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = OutlawSizes.touchMin)
                        .background(fieldFill, shape)
                        .then(if (filled && !isError) Modifier else Modifier.border(BorderStroke(1.dp, if (isError) c.danger else c.borderStrong), shape))
                        .padding(horizontal = OutlawSpacing.x3, vertical = OutlawSpacing.x3),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && placeholder != null) {
                        Text(placeholder, style = style.copy(color = c.textSecondary), maxLines = if (singleLine) 1 else Int.MAX_VALUE)
                    }
                    inner()
                }
            },
        )
        if (supportingText != null) {
            Text(supportingText, style = OutlawType.bodySmall, color = if (isError) c.danger else c.textSecondary)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Cards
// ---------------------------------------------------------------------------------------------

/**
 * Default = surface + hairline border (content, light and dark); Raised = opaque surfaceRaised (approval card,
 * ADR 0006: never glass); Pending = Raised + 1 dp pendingBorder (the card waits for the person).
 */
enum class CardTone { Default, Raised, Pending }

@Composable
fun OutlawCard(
    modifier: Modifier = Modifier,
    tone: CardTone = CardTone.Default,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(OutlawSpacing.cardPadding),
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.lg)
    val (fill, border) = when (tone) {
        CardTone.Default -> c.surface to c.border
        CardTone.Raised -> c.surfaceRaised to c.border
        CardTone.Pending -> c.surfaceRaised to c.pendingBorder
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, border, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
        content = content,
    )
}

// ---------------------------------------------------------------------------------------------
// Badges
// ---------------------------------------------------------------------------------------------

/** The needs-you dot: 8 dp, the accent (light theme #B87A00 via needsYouDot). Decorative: the text says it. */
@Composable
fun NeedsYouDot(modifier: Modifier = Modifier) {
    Box(modifier.size(OutlawSizes.needsYouDot).background(OutlawTheme.colors.needsYouDot, CircleShape))
}

/** The busy cursor: 7×13 dp accent block, 1 dp radius, static (lane M's InviteCursor blinks it). */
@Composable
fun BusyCursor(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(OutlawSizes.busyCursorWidth, OutlawSizes.busyCursorHeight)
            .background(OutlawTheme.colors.accent, RoundedCornerShape(OutlawSizes.busyCursorRadius)),
    )
}

enum class BadgeTone { Neutral, Strong, Success, Danger }

/** Small tag (« Recommandé », « Bêta », « 3 »): 20 dp min, 12/600 label; Strong = inverted neutral. Never the accent. */
@Composable
fun OutlawBadge(text: String, modifier: Modifier = Modifier, tone: BadgeTone = BadgeTone.Neutral) {
    val c = OutlawTheme.colors
    val (fill, content) = when (tone) {
        BadgeTone.Neutral -> c.surfaceOverlay to c.textSecondary
        BadgeTone.Strong -> c.primary to c.onPrimary
        BadgeTone.Success -> c.surfaceOverlay to c.success
        BadgeTone.Danger -> c.surfaceOverlay to c.danger
    }
    Box(
        modifier
            .heightIn(min = 20.dp)
            .widthIn(min = 20.dp)
            .background(fill, RoundedCornerShape(OutlawTheme.radius.button))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = OutlawType.labelSmall.copy(letterSpacing = OutlawType.labelSmall.letterSpacing).tabular(), color = content, maxLines = 1)
    }
}
