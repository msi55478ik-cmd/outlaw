package com.jarves.mh.ui.design.ios


import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme

/** The iOS grabber: 36 × 5 dp capsule, 5 dp from the sheet's top edge. */
@Composable
fun SheetGrabber(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(top = 5.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp, 5.dp).background(OutlawTheme.colors.textTertiary.copy(alpha = 0.5f), CircleShape))
    }
}

/**
 * The sheet's own surface (iOS grouped sheet material, 28 dp top corners, grabber); drawable alone for goldens.
 * DR-DSLEAD MUST-A: the sheet paints [IosColors.groupedSheetBackground] and provides [LocalIosElevated], so grouped
 * cards inside it use [IosColors.groupedCellElevated] and stay visible (ΔL >= 8 in both themes; was 1 / 5 on thick glass).
 */
@Composable
fun OutlawSheetSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().background(IosColors.groupedSheetBackground(OutlawTheme.colors), RoundedCornerShape(topStart = IosMetrics.sheetRadius, topEnd = IosMetrics.sheetRadius)),
    ) {
        SheetGrabber()
        CompositionLocalProvider(LocalIosElevated provides true) { content() }
    }
}

/**
 * iOS sheet with detents: [mediumDetent] true opens at half height first (drag up = large), false = large only.
 * Wraps the platform modal sheet for its gesture/back handling; every visible part is the Outlaw design.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutlawSheet(
    onDismiss: () -> Unit,
    mediumDetent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = !mediumDetent),
        shape = RoundedCornerShape(topStart = IosMetrics.sheetRadius, topEnd = IosMetrics.sheetRadius),
        containerColor = IosColors.groupedSheetBackground(OutlawTheme.colors),
        contentColor = OutlawTheme.colors.textPrimary,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.32f),
        dragHandle = { SheetGrabber() },
        content = { CompositionLocalProvider(LocalIosElevated provides true) { content() } },
    )
}
