package com.jarves.mh.ui.sheets

import com.jarves.mh.ui.design.OutlawIcons
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Lane S3 « Feuilles »: the project's tools (Fichiers, Terminal, Revue, Aperçu, OpenCode web, Build Android, Serveurs
 * MCP) open as Outlaw sheets OVER the Fil instead of replacing it. The Fil stays composed underneath (its run keeps
 * streaming, its scroll and draft are kept); a scrim tap, the sheet's « Fermer » or system back closes the sheet.
 * In-composition (not a window): WebView, terminal input and the IME behave like the rest of the screen, and the
 * whole sheet is in the screen's screenshot.
 */
enum class OutlawSheetKind(@param:StringRes val titleRes: Int, val icon: ImageVector) {
    FILES(R.string.n_tool_files, Icons.Outlined.Folder),
    TERMINAL(R.string.n_tool_terminal, Icons.Outlined.Terminal),
    REVIEW(R.string.n_tool_review, Icons.Outlined.AccountTree),
    PREVIEW(R.string.n_tool_preview, OutlawIcons.Globe),
    OPENCODE(R.string.s3_sheet_opencode, Icons.Outlined.Code),
    ANDROID(R.string.n_tool_android, Icons.Outlined.Android),
    // v22-mcp: the chat menu's « Serveurs MCP » is « Connecteurs » (the one page for MCP and connectors).
    MCP(R.string.cb2_connectors_title, com.jarves.mh.ui.design.OutlawIcons.Plug),
}

/** True inside an Outlaw sheet: tool top bars show « Fermer » (×) instead of a back arrow and drop the status-bar inset. */
val LocalInOutlawSheet = staticCompositionLocalOf { false }

/** The sheet's height: the top of the Fil stays visible above it (so the person sees where they are). */
const val OUTLAW_SHEET_FRACTION: Float = 0.94f

/**
 * The scrim + the sheet, animated with the motion tokens' `sheet` spring (a crossfade under reduced motion).
 * Call it LAST in the screen's root Box so it draws over the Fil.
 */
@Composable
fun OutlawSheetHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduced = LocalReducedMotion.current
    BackHandler(enabled = visible, onBack = onDismiss)
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(visible = visible, enter = fadeIn(motionSpec(OutlawSprings.fxFast, reduced)), exit = fadeOut(motionSpec(OutlawSprings.fxFast, reduced))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = SCRIM_ALPHA))
                    .clickable(interactionSource = remember0(), indication = null, onClick = onDismiss)
                    // Tap-outside for touch only; TalkBack closes with the sheet's « Fermer » or back (no unlabeled control).
                    .clearAndSetSemantics { },
            )
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (reduced) fadeIn(motionSpec(OutlawSprings.fxFast, true)) else slideInVertically(motionSpec(OutlawSprings.sheet, false, IntOffset.VisibilityThreshold)) { it },
            exit = if (reduced) fadeOut(motionSpec(OutlawSprings.fxFast, true)) else slideOutVertically(motionSpec(OutlawSprings.dismiss, false, IntOffset.VisibilityThreshold)) { it },
        ) {
            OutlawToolSheetSurface(content = content)
        }
    }
}

private const val SCRIM_ALPHA = 0.42f

@Composable
private fun remember0(): MutableInteractionSource = androidx.compose.runtime.remember { MutableInteractionSource() }

/** The in-composition tool sheet (renamed from OutlawSheetSurface, P20 S1: one OutlawSheetSurface name, in design/ios). Rounded top, grabber, Outlaw background; a Material Surface, so taps never reach the scrim/Fil behind it); rendered bare in the goldens. */
@Composable
fun OutlawToolSheetSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = OutlawTheme.colors
    Surface(
        modifier
            .fillMaxWidth()
            .fillMaxHeight(OUTLAW_SHEET_FRACTION)
            .testTag(SHEET_TAG),
        shape = RoundedCornerShape(topStart = com.jarves.mh.ui.design.ios.IosMetrics.sheetRadius, topEnd = com.jarves.mh.ui.design.ios.IosMetrics.sheetRadius),
        // P20 S1 (DSP-C §10): the same sheet colour as the iOS OutlawSheet, so grouped cards stay visible on it.
        color = com.jarves.mh.ui.design.ios.IosColors.groupedSheetBackground(c),
        contentColor = c.textPrimary,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.statusBars).navigationBarsPadding().imePadding()) {
            // P20 S1 (DSP-C3 §10): one sheet look — the iOS grabber and radius of design/ios OutlawSheet.
            com.jarves.mh.ui.design.ios.SheetGrabber()
            CompositionLocalProvider(LocalInOutlawSheet provides true, com.jarves.mh.ui.design.ios.LocalIosElevated provides true) { content() }
        }
    }
}

const val SHEET_TAG = "outlaw_sheet"

/** Header of a tool sheet: the tool's icon tile, its name, the project (or cwd) and « Fermer ». */
@Composable
fun OutlawSheetHeader(
    title: String,
    icon: ImageVector,
    onClose: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Space.screen, end = Space.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).background(com.jarves.mh.ui.design.ios.IosColors.groupedCellElevated(c), Radius.shapeS), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(Space.s3))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = c.textPrimary,
                maxLines = if (isLargeText()) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textTertiary,
                    maxLines = if (isLargeText()) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
        SheetCloseButton(onClose)
    }
}

/**
 * UXA DS-E #44 (DESIGN_AUDIT #44): the one sheet close button, always the last thing on the right of a sheet header
 * (Git, Android, MCP, Fichiers, Aperçu, Terminal used to put it left or right). A 30 dp round chip with the Outlaw × (16 dp)
 * inside a 48 dp touch target.
 */
@Composable
fun SheetCloseButton(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val c = com.jarves.mh.ui.theme.OutlawTheme.colors
    IconButton(onClick = onClose, modifier = modifier) {
        Box(
            Modifier.size(30.dp).background(c.textPrimary.copy(alpha = 0.08f), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                com.jarves.mh.ui.design.OutlawIcons.Close,
                contentDescription = stringResource(R.string.s3_sheet_close),
                tint = c.textSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** A tool sheet's frame: [OutlawSheetHeader] for [kind] over the tool's own content. */
@Composable
fun OutlawToolSheet(
    kind: OutlawSheetKind,
    onClose: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        OutlawSheetHeader(stringResource(kind.titleRes), kind.icon, onClose, subtitle, actions)
        // UXA DS-E #45: what sits under a tool-sheet header is in a sheet (also when the sheet is drawn bare, as in the
        // goldens), so the Files list does not repeat « Fichiers » under the sheet's own title.
        CompositionLocalProvider(LocalInOutlawSheet provides true) {
            Box(Modifier.fillMaxWidth().weight(1f), content = content)
        }
    }
}
