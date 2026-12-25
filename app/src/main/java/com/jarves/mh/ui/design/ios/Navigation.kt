package com.jarves.mh.ui.design.ios


import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.glass.GlassKind
import com.jarves.mh.ui.glass.GlassSurface
import com.jarves.mh.ui.glass.LocalGlass
import com.jarves.mh.ui.glass.LocalGlassBackdrop
import com.jarves.mh.ui.glass.glassSource
import com.jarves.mh.ui.glass.rememberGlassBackdrop
import com.jarves.mh.ui.haptics.HapticEvent
import com.jarves.mh.ui.haptics.rememberViewHaptics
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.launch

/**
 * iOS large-title page (HIG « Navigation bars »): a 34 sp title that scrolls away and collapses into an inline title
 * on a Liquid Glass bar; content runs edge to edge UNDER the bar and under the floating [bottomBar]. The scaffold owns
 * the screen's glass backdrop: its list is the glass source and the bars are siblings, so the blur reads real content.
 */
/** Design loop r15: the large-title page's bar — the chat header's 56 dp (its discs at 8 dp). */
internal val LARGE_TITLE_BAR = 56.dp

@Composable
fun LargeTitleScaffold(
    title: String,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** DSP-A shell contract: defaults to the app's top-level glass tab bar ([LocalTopLevelTabBar]) when the shell provides one. */
    bottomBar: (@Composable () -> Unit)? = LocalTopLevelTabBar.current?.content,
    /** DR-DSLEAD MUST-2: Settings-style page — systemGroupedBackground behind white inset-grouped cells. */
    grouped: Boolean = false,
    /** v25 (agent page): false when the page draws its own centred title; the collapsed bar still shows [title]. */
    largeTitle: Boolean = true,
    /** 0.2.0 ST5 (Stitch): how far above the bottom bar the page fades out; Réglages passes [SHORT_BOTTOM_EDGE_FADE]. */
    bottomEdgeFade: androidx.compose.ui.unit.Dp = BOTTOM_EDGE_FADE,
    content: LazyListScope.() -> Unit,
) {
    val topLevel = LocalTopLevelTabBar.current
    if (topLevel != null && bottomBar === topLevel.content) {
        // The page draws the shell's tab bar itself (as a glass sibling of its list): the shell drops its fallback.
        DisposableEffect(topLevel) {
            topLevel.consumers++
            onDispose { topLevel.consumers-- }
        }
    }
    val c = OutlawTheme.colors
    val glass = LocalGlass.current
    val backdrop = rememberGlassBackdrop(glass.tier)
    val reduced = LocalReducedMotion.current
    val collapseAtPx = with(LocalDensity.current) { (IosMetrics.largeTitleHeight * 0.6f).toPx() }
    val collapsed by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > collapseAtPx }
    }
    val inline by animateFloatAsState(if (collapsed) 1f else 0f, motionSpec(OutlawSprings.collapse, reduced), label = "large-title-inline")
    // UXA DS-E #1 (DESIGN_AUDIT #1): no dead band under the collapsed title. A list at rest (or restored) part-way through
    // the large-title item snaps to the nearer edge: fully expanded (0, 0) or fully collapsed (1, 0).
    var titleItemPx by remember { mutableIntStateOf(0) }
    LaunchedEffect(listState, reduced) {
        // beta-4 F1 (r3i): the snap answers a finger, never a scroll sent by code. A scroll sent through the list's
        // semantics (TalkBack moving to a row, a test's scroll-to-node) brings a row just into view, often a few px; the
        // snap took it back to the top, so the Agents page's last rows could not be reached that way, and ui-test's
        // scroll-to-node scrolled again forever (the two hub tests' OOM). So a rest snaps only after a drag (its fling
        // included) or at the first read of a restored list.
        var dragged = false
        launch {
            listState.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) dragged = true }
        }
        var firstRestRead = false
        // The title height is part of the key: the first rest is often read before the title item is measured
        // (titleItemPx 0), and a restored list never scrolls again, so it must be re-read once the size lands.
        snapshotFlow { listState.isScrollInProgress to titleItemPx }.collect { (scrolling, px) ->
            if (scrolling) return@collect
            val afterDrag = dragged
            dragged = false
            val restored = !firstRestRead && px > 0
            if (px > 0) firstRestRead = true
            if (!afterDrag && !restored) return@collect
            val target = largeTitleRestTarget(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, titleItemPx)
                ?: return@collect
            // beta-4 F1: a list resting at its very end is at rest. A page only a little taller than the screen (the Agents
            // page) cannot scroll its title fully away; snapping it back to the top made its last rows unreachable. The end
            // is read from the laid-out items (the last one is drawn and nothing is left below), never from
            // canScrollForward alone, which was still false at a restored list's first rest (UxALargeTitleSnapRedTest's 40 rows).
            if (largeTitleAtListEnd(listState.layoutInfo, listState.canScrollForward)) return@collect
            if (reduced) listState.scrollToItem(target, 0) else listState.animateScrollToItem(target, 0)
            // The snap's own scroll is not a drag: its rest is final.
        }
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barDensity = androidx.compose.ui.platform.LocalDensity.current
    var bottomBarHeight by remember { androidx.compose.runtime.mutableStateOf(0.dp) }
    CompositionLocalProvider(LocalGlassBackdrop provides backdrop, LocalIosGroupedPage provides grouped, com.jarves.mh.ui.design.LocalRowIconTiles provides grouped) {
        Box(modifier.fillMaxSize().background(if (grouped) IosColors.groupedBackground(c) else c.background)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().glassSource(backdrop, glass.tier),
                contentPadding = PaddingValues(
                    top = top + LARGE_TITLE_BAR,
                    // 0.1.1 (Guest's Stitch review): the last row ends above the floating bar, measured, with 24 dp to spare.
                    bottom = if (bottomBar != null) maxOf(bottom + IosMetrics.tabBarClearance, bottomBarHeight + 24.dp) else bottom + IosMetrics.layoutMargin,
                ),
            ) {
                if (largeTitle) item(key = "ds-large-title") {
                    // UXA DS-E #31: a long title (« Outils de développement ») first shrinks 1 sp at a time down to
                    // LARGE_TITLE_MIN_SP before it wraps; maxLines 2 after that.
                    var titleSp by remember(title) { androidx.compose.runtime.mutableFloatStateOf(IosType.largeTitle.fontSize.value) }
                    Text(
                        title,
                        style = IosType.largeTitle.copy(fontSize = androidx.compose.ui.unit.TextUnit(titleSp, androidx.compose.ui.unit.TextUnitType.Sp)),
                        color = c.textPrimary,
                        // DRFIX1 (DR-UXA MUST 1, ar « المحركا / ت »): a one-word title never wraps, it only shrinks to fit
                        // (then ellipsis); a title of several words wraps at a space, after the same shrink.
                        maxLines = if (largeTitleSoftWrap(title)) 2 else 1,
                        softWrap = largeTitleSoftWrap(title),
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { r ->
                            if ((r.lineCount > 1 || r.didOverflowWidth || r.hasVisualOverflow) && titleSp > LARGE_TITLE_MIN_SP) titleSp = maxOf(LARGE_TITLE_MIN_SP, titleSp - 1f)
                        },
                        modifier = Modifier
                            // DRFIX3 (DR-UXA MUST 1): laid out at the full row width, never at its own measured width —
                            // the shaped Arabic word is a few px wider than its intrinsic width, which cut « المحركات » (wrap, then «…»).
                            .fillMaxWidth()
                            .onSizeChanged { titleItemPx = it.height }
                            .padding(horizontal = IosMetrics.layoutMargin)
                            .padding(top = 4.dp, bottom = 8.dp)
                            .graphicsLayer {
                                // UXA DS-E #1: the title fades with the scroll itself (not a timed step) and slides under the bar.
                                val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE
                                alpha = largeTitleAlpha(off, collapseAtPx)
                                translationY = if (off == Float.MAX_VALUE) 0f else -off * 0.5f
                            }
                            // C81c: exactly ONE title node in the semantics tree — the large title while expanded,
                            // the inline title once collapsed (no alpha-0 double read; pixels unchanged).
                            .then(if (collapsed) Modifier.clearAndSetSemantics {} else Modifier.semantics { heading() }),
                    )
                }
                content()
            }
            // DSP-A3 SHELL-FIX4 (C83b): once collapsed the bar is tagged, so the legibility gate treats page text lying
            // wholly under it as occluded (C81c precedent); the bar's own title/actions are still checked.
            Box(Modifier.fillMaxWidth().align(Alignment.TopCenter).then(if (collapsed) Modifier.testTag(COLLAPSED_TOP_BAR_TAG) else Modifier)) {
                if (inline > 0.01f) {
                    // P20 S5 (DSP-INT): no hard line under the collapsed bar. The glass is laid out 2 dp taller than the bar
                    // and clipped to it, so its bottom rim stroke and contact shadow fall outside; [SCROLL_EDGE_FADE] below
                    // continues the bar softly into the page (iOS scroll-edge look).
                    // DRFIX1 (DR-UXA MUST 2): « Linux » read through the collapsed « Réglages » bar. The bar now sits on the page
                    // colour at COLLAPSED_BAR_SCRIM_ALPHA (the glass alone is see-through where blur is missing), with a hairline.
                    Spacer(
                        Modifier.matchParentSize().testTag(COLLAPSED_BAR_SCRIM_TAG).graphicsLayer { alpha = inline }
                            .background((if (grouped) IosColors.groupedBackground(c) else c.background).copy(alpha = COLLAPSED_BAR_SCRIM_ALPHA)),
                    )
                    Box(Modifier.matchParentSize().clipToBounds().graphicsLayer { alpha = inline }) {
                        GlassSurface(
                            kind = GlassKind.TOP_CLUSTER,
                            shape = RectangleShape,
                            modifier = Modifier.fillMaxWidth().layout { m, cs ->
                                val extra = 2.dp.roundToPx()
                                val p = m.measure(cs.copy(minHeight = cs.maxHeight + extra, maxHeight = cs.maxHeight + extra))
                                layout(cs.maxWidth, cs.maxHeight) { p.place(0, 0) }
                            },
                        ) {}
                    }
                    // UXA DS-E #3 (DESIGN_AUDIT #3, Guest capture 3: « bonne » visible above « Réglages »): the status-bar
                    // zone gets a solid page-colour fill once the bar collapses (the tokens' « solid to 24 dp » rule), so
                    // list text no longer shows between the status bar and the collapsed title.
                    Spacer(
                        Modifier.fillMaxWidth().height(top).testTag(STATUS_BAR_FILL_TAG)
                            .graphicsLayer { alpha = inline }
                            .background(if (grouped) IosColors.groupedBackground(c) else c.background),
                    )
                }
                Row(
                    // Design loop r11 (judges r10 + r10b: Réglages' ‹ at 12 dp): 12 dp + the 4 dp ring = the disc on the 16 dp gutter.
                    // Design loop r15 (judge r14: Réglages' disc at 2 dp, the chats' at 8): the chats' 56 dp bar, 4 dp above the 48 dp
                    // target — every header disc on the screen sits at 8 dp.
                    Modifier.statusBarsPadding().fillMaxWidth().height(LARGE_TITLE_BAR).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.widthIn(min = IosMetrics.minTouch)) { navigation?.invoke() }
                    Text(
                        title,
                        style = IosType.headline,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).graphicsLayer { alpha = inline }
                            .then(if (collapsed) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics {}),
                    )
                    Row(Modifier.widthIn(min = IosMetrics.minTouch), horizontalArrangement = Arrangement.End, content = actions)
                }
                if (inline > 0.01f) {
                    Spacer(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(1.dp)
                            .graphicsLayer { alpha = inline }.background(c.border.copy(alpha = 0.6f)),
                    )
                }
            }
            if (inline > 0.01f) {
                val edge = if (grouped) IosColors.groupedBackground(c) else c.background
                Spacer(
                    Modifier.align(Alignment.TopCenter).padding(top = top + LARGE_TITLE_BAR).fillMaxWidth().height(SCROLL_EDGE_FADE)
                        .graphicsLayer { alpha = inline }
                        .background(Brush.verticalGradient(listOf(edge.copy(alpha = SCROLL_EDGE_FADE_ALPHA), edge.copy(alpha = 0f)))),
                )
            }
            if (bottomBar != null) {
                // UXA DS-E #2 (DESIGN_AUDIT #2): the page no longer reads through the floating tab bar. A bottom edge fade,
                // the same rule as the top one, takes the page colour from 0 % to 72 % over 56 dp just above the bar and
                // holds 72 % behind it, so text scrolling under the bar fades out instead of staying legible under it.
                val edge = if (grouped) IosColors.groupedBackground(c) else c.background
                val zone = maxOf(bottom + IosMetrics.tabBarHeight + 16.dp, bottomBarHeight) // bar + its 8 dp padding above and below
                val total = zone + bottomEdgeFade
                Spacer(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(total).testTag(BOTTOM_EDGE_FADE_TAG)
                        .background(
                            Brush.verticalGradient(
                                0f to edge.copy(alpha = 0f),
                                (bottomEdgeFade / total) to edge.copy(alpha = BOTTOM_EDGE_FADE_ALPHA),
                                1f to edge.copy(alpha = BOTTOM_EDGE_FADE_ALPHA),
                            ),
                        ),
                )
                Box(
                    Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomBarHeight = with(barDensity) { it.height.toDp() } },
                ) { bottomBar() }
            }
        }
    }
}

data class OutlawTab(val key: String, val label: String, val icon: ImageVector)

/**
 * DSP-A shell contract (LAYOUT_PLAN, DECISION DSP-1): the app's top-level floating glass tab bar, provided by the shell
 * on tab roots through [LocalTopLevelTabBar] and null on pushed pages that own the bottom edge (the Mission chat).
 * [LargeTitleScaffold] takes it as its default bottomBar, so the bar blurs the page's own scrolling content; while a
 * page does not use the scaffold yet ([consumers] == 0) the shell draws the bar under the page instead.
 */
@Stable
class TopLevelTabBar(val content: @Composable () -> Unit) {
    /** How many [LargeTitleScaffold]s draw this bar themselves right now. */
    var consumers by mutableIntStateOf(0)
        internal set
}

/** The shell's tab bar for the current destination; null where the page has no tab bar. */
val LocalTopLevelTabBar = compositionLocalOf<TopLevelTabBar?> { null }

/**
 * The floating Liquid Glass tab bar (iOS 26): a capsule inset from the edges, real blur of the content scrolling
 * under it (tiers A/B), the selected tab in textPrimary on a neutral lens capsule (UxA P4: amber is for state only) that moves with the select spring.
 */
@Composable
fun OutlawTabBar(tabs: List<OutlawTab>, selectedKey: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val haptics = rememberViewHaptics()
    Box(
        modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassSurface(kind = GlassKind.TOP_CLUSTER, shape = ContinuousCornerShape(IosMetrics.tabBarRadius), modifier = Modifier.fillMaxWidth()) {
            // DR-DSLEAD SHOULD-5: the capsule fills the width (20 dp side inset) and each tab takes an equal share.
            Row(
                Modifier.fillMaxWidth().height(IosMetrics.tabBarHeight).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val selected = tab.key == selectedKey
                    val tint by animateColorAsState(if (selected) c.textPrimary else c.textSecondary, motionSpec(OutlawSprings.select, reduced), label = "tab-tint")
                    val lens by animateColorAsState(
                        if (selected) c.textPrimary.copy(alpha = 0.08f) else c.textPrimary.copy(alpha = 0f),
                        motionSpec(OutlawSprings.select, reduced),
                        label = "tab-lens",
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(lens, ContinuousCornerShape(IosMetrics.tabBarRadius - 4.dp))
                            .selectable(
                                selected = selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = {
                                    if (!selected) {
                                        haptics.perform(HapticEvent.Tick, explicitTap = true)
                                        onSelect(tab.key)
                                    }
                                },
                            )
                            .padding(horizontal = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        // Atelier level 1 (layout.tabBarLabels): icons only when the theme says so; TalkBack still reads the label.
                        val labels = com.jarves.mh.ui.theme.AtelierTheme.active.tabBarLabels
                        Icon(tab.icon, contentDescription = if (labels) null else tab.label, tint = tint, modifier = Modifier.size(24.dp))
                        if (labels) Text(tab.label, style = IosType.caption2, color = tint, maxLines = 1)
                    }
                }
            }
        }
    }
}


/**
 * DSP-A3 (additive shell helper): a nav-bar action button whose touch target stays 48 x 48 dp even though the
 * iOS nav bar row is 44 dp tall (the extra 2 dp each side overflow the bar, they are not clipped). Use it for every
 * `actions = { … }` icon of [LargeTitleScaffold]; a bare IconButton is squeezed to 48 x 44 there.
 */
@Composable
fun NavBarIconButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = Modifier.requiredSize(48.dp),
        content = content,
    )
}

/** DSP-A3 SHELL-FIX4: test tag of [LargeTitleScaffold]'s top bar while collapsed (glass drawn over scrolled content). */
const val COLLAPSED_TOP_BAR_TAG = "ds-collapsed-top-bar"

/** DRFIX1 (DR-UXA MUST 2): the page colour behind the collapsed bar (≥ 0.94: page text no longer reads through it). */
internal const val COLLAPSED_BAR_SCRIM_ALPHA = 0.94f
internal const val COLLAPSED_BAR_SCRIM_TAG = "collapsed-bar-scrim"

/** DRFIX1 (DR-UXA MUST 1): a large title wraps only between words; a single word (« المحركات », « Réglages ») never wraps. */
internal fun largeTitleSoftWrap(title: String): Boolean = title.trim().any { it.isWhitespace() }

/** P20 S5: height and top alpha of the soft fade under [LargeTitleScaffold]'s collapsed bar (low alpha keeps text under it legible). */
val SCROLL_EDGE_FADE = 12.dp
const val SCROLL_EDGE_FADE_ALPHA = 0.35f

/** UXA DS-E #2: height of the fade above the floating tab bar, its strongest alpha, and its test tag. */
val BOTTOM_EDGE_FADE = 56.dp
/** 0.2.0 ST5: Réglages' short fade above its search capsule, so « Auto / Clair / Sombre » are never veiled at opening. */
val SHORT_BOTTOM_EDGE_FADE = 12.dp
// 0.1.1 (Guest's Stitch review: text read under the floating bars): opaque behind a floating bottom bar — the page fades
// out over BOTTOM_EDGE_FADE above it and nothing shows under it.
const val BOTTOM_EDGE_FADE_ALPHA = 1f
const val BOTTOM_EDGE_FADE_TAG = "ds-bottom-edge-fade"

/** UXA DS-E #31: the smallest size a long large title shrinks to before it wraps. */
const val LARGE_TITLE_MIN_SP = 28f

/** UXA DS-E #3: test tag of the solid fill behind the status bar once the large title has collapsed. */
const val STATUS_BAR_FILL_TAG = "ds-statusbar-fill"


/**
 * UXA DS-E #1: where a list resting at ([index], [offsetPx]) snaps to so it never stops inside the large-title item
 * ([titleItemPx] tall): 0 (expanded) when less than half of the title has scrolled away, 1 (collapsed) otherwise; null
 * when it already rests on an edge or the title has not been measured.
 */
/**
 * beta-4 F1: true when the list rests at its end — the last item is laid out and the list cannot scroll further. A rest at
 * the end is never snapped (a short list's last rows stay reachable).
 */
internal fun largeTitleAtListEnd(info: androidx.compose.foundation.lazy.LazyListLayoutInfo, canScrollForward: Boolean): Boolean =
    !canScrollForward && info.totalItemsCount > 0 && info.visibleItemsInfo.lastOrNull()?.index == info.totalItemsCount - 1

internal fun largeTitleRestTarget(index: Int, offsetPx: Int, titleItemPx: Int): Int? = when {
    index != 0 || titleItemPx <= 0 || offsetPx <= 0 || offsetPx >= titleItemPx -> null
    offsetPx * 2 < titleItemPx -> 0
    else -> 1
}

/** UXA DS-E #1: the large title's alpha follows the scroll: 1 at rest, 0 once [collapseAtPx] has scrolled away. */
internal fun largeTitleAlpha(offsetPx: Float, collapseAtPx: Float): Float =
    if (collapseAtPx <= 0f) 1f else (1f - offsetPx / collapseAtPx).coerceIn(0f, 1f)
