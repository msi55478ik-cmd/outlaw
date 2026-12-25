package com.jarves.mh.ui.design

import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.layout.fillMaxHeight

/*
 * Outlaw component kit: the ONE set of rows, groups, buttons and headers every screen uses.
 * Flat surfaces, hairline borders, 20 dp line icons in the secondary text colour, no tinted tiles,
 * no shadows (cheap on the itel's Mali-G57), 48 dp minimum targets.
 */

/** Screen header: 18 sp title (ChatGPT/Claude weight), optional subtitle, navigation and actions. */
@Composable
fun OutlawTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = OutlawTheme.colors
    if (navigation != null) {
        CenteredTitleTopBar(title, subtitle, modifier, navigation, actions)
        return
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(Space.s3))
        Column(Modifier.weight(1f).padding(horizontal = Space.s1)) {
            Text(
                title,
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                color = c.textPrimary,
                maxLines = if (isLargeText()) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }, // D8 a11y: TalkBack heading navigation
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = c.textTertiary,
                    maxLines = if (isLargeText()) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/**
 * DRFIX8 (DR-DRFIX6 M2): a pushed page's bar, the chat header's model — back link at the start, actions at the end, the title
 * (and its subtitle) centred on the SCREEN, not after the back link, so « ‹ Retour » and « Serveurs MCP » never read as one
 * phrase. When the sides leave the centred title less than a third of the bar, it falls back to the space between them.
 */
@Composable
private fun CenteredTitleTopBar(
    title: String,
    subtitle: String?,
    modifier: Modifier,
    navigation: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    val large = isLargeText()
    androidx.compose.ui.layout.Layout(
        content = {
            Box(contentAlignment = Alignment.CenterStart) { navigation() }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.testTag(CENTERED_TITLE_TAG)) {
                Text(
                    title,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = c.textPrimary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = if (large) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = c.textTertiary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = if (large) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        },
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.s1),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val nav = measurables[0].measure(loose)
        val act = measurables[2].measure(loose.copy(maxWidth = (width - nav.width).coerceAtLeast(0)))
        val side = maxOf(nav.width, act.width)
        val gap = Space.s1.roundToPx()
        val centredWidth = (width - 2 * (side + gap)).coerceAtLeast(0)
        val centred = centredWidth >= width / 3
        val titleMax = if (centred) centredWidth else (width - nav.width - act.width - 2 * gap).coerceAtLeast(0)
        val titleBox = measurables[1].measure(loose.copy(maxWidth = titleMax))
        val height = maxOf(constraints.minHeight, nav.height, act.height, titleBox.height)
        layout(width, height) {
            nav.placeRelative(0, (height - nav.height) / 2)
            act.placeRelative(width - act.width, (height - act.height) / 2)
            val x = if (centred) (width - titleBox.width) / 2 else nav.width + gap
            titleBox.placeRelative(x, (height - titleBox.height) / 2)
        }
    }
}

/** Test tag of the centred title block of a pushed page's bar (DRFIX8). */
internal const val CENTERED_TITLE_TAG = "centered_top_bar_title"

/** Small section label above a group (« Projets », « Apparence »). DS11 (DR-DSPOLISH S2): the ONE section-header style —
 *  sentence case, footnote, secondary colour — the same type and colour as [com.jarves.mh.ui.design.ios.InsetGroupedSection]'s
 *  header (its paddings are SectionLabel's own). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, flat: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    // FX111b (DR-DS11 SHOULD-1 / NICE-1): in a flat sheet (chips and fields, no inset-grouped card below) the header starts on
    // the content edge — the 4 dp inset only reads as alignment above a card — and gets a larger top gap so sections read at a
    // glance now that headers and field labels share one style.
    Row(
        modifier.fillMaxWidth().padding(start = if (flat) 0.dp else Space.s1, end = Space.s1, top = if (flat) Space.s6 else Space.s5, bottom = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // No caps, no tracking (the grouped pages' header style; also safe for Arabic joining).
        Text(
            text,
            style = com.jarves.mh.ui.design.ios.IosType.footnote,
            color = OutlawTheme.colors.textSecondary,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        trailing?.invoke()
    }
}

/** A group of rows on one flat surface with hairline dividers between rows. */
@Composable
fun RowGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = OutlawTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Radius.shapeM,
        color = c.surface,
        contentColor = c.textPrimary,
        border = BorderStroke(1.dp, c.border),
    ) { Column(content = content) }
}

/** Hairline between two rows of a [RowGroup], inset to the text column when the rows have icons. */
@Composable
fun RowDivider(inset: Boolean = true) {
    // 2.1 finesse: the search shows matching rows without hairlines between them.
    if (LocalSettingsFilter.current?.active == true) return
    // 2.0: on a grouped page the hairline is the iOS 0.5 dp, inset to the text column (2.1: after the thin 20 dp glyph,
    // 16 + 20 + 14 = 50 dp; it was 57 dp after 2.0's 29 dp tile).
    val tiles = LocalRowIconTiles.current
    HorizontalDivider(
        Modifier.padding(start = if (inset) (if (tiles) 50.dp else 52.dp) else Space.s4),
        thickness = if (tiles) 0.5.dp else 1.dp,
        color = if (tiles) com.jarves.mh.ui.design.ios.IosColors.separator(OutlawTheme.colors) else OutlawTheme.colors.border,
    )
}

/**
 * 2.0 (Guest 2026-10-25, « il doit paraître sortir d’Apple »): true on grouped Réglages-style pages
 * ([com.jarves.mh.ui.design.ios.LargeTitleScaffold] grouped = true) — a [ListRow] icon then sits on a colour tile.
 */
val LocalRowIconTiles = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * The tile colours of a Réglages row: the iOS system hues (public HIG values, light / dark variants), picked from what the
 * glyph means (network blue, tools grey, Linux orange, MCP indigo, look pink, keys grey, danger red). Unknown glyphs get a
 * stable hue from their name, so a row never changes colour between runs.
 */
object IosTileColors {
    /** Outlaw 0.1.1: the « blue » action tiles and links are the one accent, emerald (Guest 2026-10-31). */
    fun blue(dark: Boolean) = com.jarves.mh.ui.theme.Spatial.accent(dark)
    fun green(dark: Boolean) = if (dark) Color(0xFF30D158) else Color(0xFF34C759)
    fun orange(dark: Boolean) = if (dark) Color(0xFFFF9F0A) else Color(0xFFFF9500)
    fun red(dark: Boolean) = if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    fun indigo(dark: Boolean) = if (dark) Color(0xFF5E5CE6) else Color(0xFF5856D6)
    fun purple(dark: Boolean) = if (dark) Color(0xFFBF5AF2) else Color(0xFFAF52DE)
    fun pink(dark: Boolean) = if (dark) Color(0xFFFF375F) else Color(0xFFFF2D55)
    fun teal(dark: Boolean) = if (dark) Color(0xFF40C8E0) else Color(0xFF30B0C7)
    fun gray(dark: Boolean) = if (dark) Color(0xFF8E8E93) else Color(0xFF8E8E93)
    fun emerald(dark: Boolean) = if (dark) Color(0xFF2FBF8A) else Color(0xFF1F9D6E)

    fun forName(name: String, dark: Boolean): Color {
        val n = name.lowercase()
        return when {
            listOf("verified", "shield", "security", "approval").any { it in n } -> blue(dark)
            listOf("hub", "mcp", "extension", "plug").any { it in n } -> indigo(dark)
            listOf("server", "linux", "dns", "storage", "dataset").any { it in n } -> orange(dark)
            listOf("palette", "brush", "style", "glass", "sparkle", "autoawesome").any { it in n } -> pink(dark)
            listOf("lock", "key", "vault", "password").any { it in n } -> gray(dark)
            listOf("code", "terminal", "build", "devel", "tool").any { it in n } -> gray(dark)
            listOf("globe", "language", "translate", "wifi", "network", "cloud", "signal", "public").any { it in n } -> blue(dark)
            listOf("delete", "sweep", "trash", "folder", "file", "save").any { it in n } -> gray(dark)
            listOf("notification", "alert", "warning", "error").any { it in n } -> red(dark)
            listOf("psychology", "memory", "brain", "smart", "agent", "robot").any { it in n } -> purple(dark)
            listOf("battery", "bolt", "speed", "power", "eco").any { it in n } -> green(dark)
            listOf("info", "help", "about", "update", "download", "history", "schedule").any { it in n } -> gray(dark)
            listOf("image", "photo", "camera", "visibility", "contrast", "text", "format", "brightness", "theme").any { it in n } -> blue(dark)
            else -> listOf(blue(dark), indigo(dark), teal(dark), orange(dark), purple(dark), emerald(dark))[(n.hashCode() and 0x7fffffff) % 6]
        }
    }

    fun forIcon(icon: ImageVector, dark: Boolean): Color = forName(icon.name, dark)
}

/** A grouped row's thin leading glyph (2.1 finesse; tests find it by this tag). */
const val ROW_THIN_ICON_TAG = "row-thin-icon"

/**
 * The standard list row: optional 20 dp line icon, title, optional short [value], optional trailing slot.
 * 2.2 copy cut: a row is one line. [value] is a state (« Activé », « 3 serveurs »), at most 4 words with no final period
 * (CopyRulesTest); it sits at the row end, or under the title when a trailing control holds the end or text is large.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    value: String? = null,
    titleMaxLines: Int = 1,
    danger: Boolean = false,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** A short tag ("Recommandé"): beside the title, or on its own line under the text at large text (FD4 R4-M7). */
    badge: (@Composable () -> Unit)? = null,
    /** beta-4 F3: words Réglages' search also finds this row by; never drawn (the copy cut removed the subtitles). */
    searchTerms: String? = null,
) {
    val c = OutlawTheme.colors
    // 2.1 finesse: Réglages' search — under an active query, a row that does not match draws nothing.
    val filter = LocalSettingsFilter.current
    if (filter != null && filter.active) {
        if (!filter.matches(title, value, searchTerms)) return
        SettingsFilterHit(filter)
    }
    // FD4 R4-M7: at 150 % text a row grows instead of cutting its words ("Antigr…", "Abonnement Cl…").
    val large = isLargeText()
    // Same rule as InsetGroupedRow: a long value goes under the title, so the title never breaks mid-word.
    val valueBelow = value != null && (trailing != null || large || value.length > com.jarves.mh.ui.design.ios.INSET_ROW_END_VALUE_MAX_CHARS)
    val clickMod = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    // 2.0: on a grouped (Réglages-style) page the row is iOS-dense — 48 dp floor, colour tile, regular-weight title.
    val tiles = LocalRowIconTiles.current
    Row(
        modifier.fillMaxWidth().then(clickMod).heightIn(min = if (tiles) 48.dp else 56.dp).padding(horizontal = Space.s4, vertical = if (tiles) 10.dp else Space.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            leading != null -> { leading(); Spacer(Modifier.width(Space.s4)) }
            icon != null && tiles -> {
                // 2.1 finesse (Guest 2026-10-25 15:51Z, ChatGPT's settings as the reference): a thin 20 dp outline glyph
                // in the text colour, no colour tile (2.0's iOS tile was too heavy beside ChatGPT).
                Icon(icon, null, Modifier.size(20.dp).testTag(ROW_THIN_ICON_TAG), tint = if (danger) c.danger else c.textPrimary)
                Spacer(Modifier.width(14.dp))
            }
            icon != null -> {
                Icon(icon, null, Modifier.size(20.dp), tint = if (danger) c.danger else c.textSecondary)
                Spacer(Modifier.width(Space.s4))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (badge != null && !large) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                        fontWeight = if (tiles) FontWeight.Normal else FontWeight.Medium,
                        color = if (danger) c.danger else c.textPrimary,
                        maxLines = titleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(Space.s2))
                    badge()
                }
            } else Text(
                title,
                style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                fontWeight = if (tiles) FontWeight.Normal else FontWeight.Medium,
                color = if (danger) c.danger else c.textPrimary,
                maxLines = if (large) Int.MAX_VALUE else titleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (value != null && valueBelow) {
                Text(
                    value,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                    // At 150 % a value wraps once rather than lose its end (« Aucun projet pour l’in… », v4).
                    maxLines = if (large) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (badge != null && large) badge()
        }
        if (value != null && !valueBelow) {
            Spacer(Modifier.width(Space.s3))
            Text(
                value,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp),
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.s3))
            trailing()
        }
    }
}

/** Trailing value text for a row ("Sombre", "0.3.0"). */
@Composable
fun RowValue(text: String) {
    Text(
        text,
        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
        color = OutlawTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The one primary button (0.5 Graphite): inverted neutral pill, 14/600 label; the accent never fills a button. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    /** v21: what TalkBack says after « double-tap to » when the visible label is a short verb (« Reprendre »). */
    onClickLabel: String? = null,
) {
    val c = OutlawTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(if (onClickLabel != null) Modifier.semantics { this.onClick(label = onClickLabel, action = { if (enabled) onClick(); enabled }) } else Modifier),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(OutlawTheme.radius.button),
        contentPadding = PaddingValues(horizontal = Space.s5, vertical = Space.s3),
        colors = ButtonDefaults.buttonColors(
            containerColor = c.primary,
            contentColor = c.onPrimary,
            disabledContainerColor = c.surfaceRaised,
            disabledContentColor = c.textTertiary,
        ),
        elevation = null,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        // Two lines before an ellipsis: French labels at 150 % text ("Télécharger Linux · 109 Mo") must stay whole.
        Text(text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** The one secondary button (0.5 Graphite): tonal pill (surfaceOverlay), no outline, primary text colour. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    /** UXA DS-E #40: a count shown as a pill after a one-line label (« Récupérer ③ ») instead of « Récupérer · 3 ». */
    count: Int? = null,
) {
    val c = OutlawTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(OutlawTheme.radius.button),
        contentPadding = PaddingValues(horizontal = if (count != null) Space.s3 else Space.s5, vertical = Space.s3),
        colors = ButtonDefaults.buttonColors(
            containerColor = c.surfaceOverlay,
            contentColor = c.textPrimary,
            disabledContainerColor = c.surfaceRaised,
            disabledContentColor = c.textTertiary,
        ),
        elevation = null,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        if (count == null) {
            Text(text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        } else {
            Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(6.dp))
            CountPill(count)
        }
    }
}

/** UXA DS-E #40: the small round count after a button label; uses the button's content colour. */
@Composable
private fun CountPill(count: Int) {
    val content = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.layout.Box(
        Modifier.defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .background(content.copy(alpha = 0.12f), androidx.compose.foundation.shape.CircleShape)
            .padding(horizontal = 6.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Text(count.toString(), fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, softWrap = false)
    }
}

/** beta2: the Light segmented control (Guest 2026-10-24): white chip, hairline, soft shadow, warm track. */
internal object SegmentLight {
    val track = androidx.compose.ui.graphics.Color(0xFFEFEFF1) // 0.2.2 0c: neutral grey track
    val chip = androidx.compose.ui.graphics.Color(0xFFFFFFFF)
    val text = androidx.compose.ui.graphics.Color(0xFF111113)
    val hairline = androidx.compose.ui.graphics.Color(0x1F000000)
    val shadow = androidx.compose.ui.graphics.Color(0x24000000)
}

/** One selection language for segmented choices: selected = raised fill + hairline + bold primary text. */
@Composable
fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    // FD4 R4-M7: at 150 % text three segments can't hold "Système" / "Local (commande)" on one line: they stack.
    val stacked = isLargeText() && options.size >= 3
    @Composable
    fun Segment(option: T, segmentModifier: Modifier) {
        val isSelected = option == selected
        // beta2 (Guest 2026-10-24): in Light the selected segment is a white chip with a 0.5 dp hairline and a soft
        // shadow on the warm #F2F0EC track, text #111113 (the raised fill alone was too faint on the light group).
        val lightChip = !c.isDark
        Box(
            segmentModifier
                .heightIn(min = 48.dp) // D8 a11y: 48 dp targets
                .then(
                    when {
                        !isSelected -> Modifier
                        lightChip -> Modifier
                            .shadow(3.dp, Radius.shapeS, ambientColor = SegmentLight.shadow, spotColor = SegmentLight.shadow)
                            .background(SegmentLight.chip, Radius.shapeS)
                            .border(0.5.dp, SegmentLight.hairline, Radius.shapeS)
                        else -> Modifier.background(c.surfaceRaised, Radius.shapeS)
                    },
                )
                .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(option) }
                .padding(horizontal = Space.s1, vertical = Space.s1),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label(option),
                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) (if (lightChip) SegmentLight.text else c.textPrimary) else c.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
    if (stacked) {
        Column(
            modifier.fillMaxWidth().background(if (c.isDark) c.surface else SegmentLight.track, Radius.shapeS).padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) { options.forEach { Segment(it, Modifier.fillMaxWidth()) } }
    } else {
        Row(
            modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).background(if (c.isDark) c.surface else SegmentLight.track, Radius.shapeS).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) { options.forEach { Segment(it, Modifier.weight(1f).fillMaxHeight()) } }
    }
}

/**
 * Loading placeholder: grey bars shaped like list rows. UXV1: they breathe (one alpha animation for the whole block —
 * no gradient shimmer, still cheap on the itel) instead of a spinner; static under « Réduire les animations ».
 */
@Composable
fun SkeletonRows(modifier: Modifier = Modifier, count: Int = 5) {
    val c = OutlawTheme.colors
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    val breath = if (reduced) 1f else {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton")
        t.animateFloat(1f, 0.5f, com.jarves.mh.ui.motion.OutlawSprings.skeletonPulse(), label = "skeleton-alpha").value
    }
    Column(modifier.fillMaxWidth().graphicsLayer { alpha = breath }.padding(horizontal = Space.screen, vertical = Space.s2), verticalArrangement = Arrangement.spacedBy(Space.s4)) {
        repeat(count) { i ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Translucent ink so the bars show on any surface (background, sheet) in both themes.
                Box(Modifier.fillMaxWidth(if (i % 2 == 0) 0.62f else 0.48f).height(14.dp).background(c.textPrimary.copy(alpha = 0.10f), Radius.shapeS))
                Box(Modifier.fillMaxWidth(0.36f).height(10.dp).background(c.textPrimary.copy(alpha = 0.06f), Radius.shapeS))
            }
        }
    }
}

