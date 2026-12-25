package com.jarves.mh.ui.obsidian

import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * The floating header of the conversation, ChatGPT iOS (iOS 26 glass): ≡ in a round glass button on the left, the
 * glass model pill « Antigravity › » in the centre (it opens the engine sheet; the live state — « ⟳ Build 62% »,
 * « Réflexion », « Autorisation » — morphs into it, AUDIT v3 §1.2), and on the right one glass capsule with
 * « nouvelle discussion » (square and pencil) and « ⋯ » (project and tools menu). The conversation scrolls and blurs
 * under all three; there is no bar.
 */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun ObsidianHeader(
    projectName: String?,
    branch: String?,
    onMenu: () -> Unit,
    onPill: () -> Unit,
    onNew: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** ≡ by default; ‹ where the leading button goes back (a tool tab, no drawer). */
    menuIcon: androidx.compose.ui.graphics.vector.ImageVector = OutlawIcons.Menu,
    menuLabel: String? = null,
    timerSeconds: Long? = null,
    /** AUDIT v3 §1.2: the live state (build %, reading, approval) morphs INTO the centre pill — no second bar. */
    island: IslandState? = null,
    pillMenu: @Composable () -> Unit = {},
    extraTrailing: @Composable () -> Unit = {},
    /** The engine's name in the centre pill (ChatGPT's « ChatGPT 5 › »); null shows the project's name. */
    modelLabel: String? = null,
    /** Opens the engine sheet; null makes the centre pill open the project menu too. */
    onModel: (() -> Unit)? = null,
    /** « ⋯ » (it opens [onPill]'s menu); the home has no menu beyond its pill. */
    showMore: Boolean = true,
    /** The open conversation's title, a quiet second line under the engine's name (which mission this is). */
    subtitle: String? = null,
    /**
     * beta-4 (Guest 2026-10-27 01:37, « Enlève », the « Sans projet » pill circled): false on the empty home — no centre
     * pill at all; the project is picked from the drawer, and nothing replaces the pill.
     */
    showPill: Boolean = true,
) {
    val c = OutlawTheme.colors
    // F2 (beta-3 merge, 150 % text): during a run the trailing extras (agy's /usage gauge, the timer, the Android button)
    // left the live label (« ● Réflexion ») no room, so it was hidden. At large text they wrap onto a second line under
    // the bar, end-aligned, and the pill keeps the width for the label.
    val wrapTrailing = headerWrapsTrailing(androidx.compose.ui.platform.LocalDensity.current.fontScale, live = island != null || timerSeconds != null)
    // HEADER_TAG on its own node (the caller's modifier may carry its own test tag, which would win on a shared node).
    // Design loop r11 (judges r10 + r10b: chat_approval's first line cut under the discs, no veil): the agent header's
    // page-colour veil, fading out over its last fifth, so the thread slides away under a soft edge.
    val veil = c.background
    Box(modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to veil, 0.8f to veil, 1f to veil.copy(alpha = 0f))).testTag(HEADER_VEIL_TAG)) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
    Row(
        // Design loop r11 (judges r10 + r10b: discs at 14 / 10 dp, the thread at 16): 12 dp + the 4 dp ring of a 48 dp
        // target put every 40 dp disc's edge on the 16 dp gutter.
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = HEADER_ROW_PADDING, vertical = 4.dp).testTag(HEADER_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 2.1 finesse: 40 dp of glass, no drop shadow, a 20 dp icon (the touch target stays 48 dp).
        // Design loop r6 (judge r5, measured: the pill's centre at 184 / 178 / 154 dp as the trailing side changed): the
        // pill sits on the screen's axis — the narrower side gets the difference as extra padding.
        val density = androidx.compose.ui.platform.LocalDensity.current
        var leadW by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        var trailW by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        // While a live state (« Build APK 62% », « Autorisation ») morphs into the pill it takes all the room it has — its
        // words are never hidden to stay on the axis.
        val skew = if (island != null) 0.dp else with(density) { (trailW - leadW).toDp() }
        Box(Modifier.onSizeChanged { leadW = it.width }) {
            // Design loop r11 (judge r10b: ☰ a bare icon in light, a filled disc in dark): the one header disc of every screen.
            com.jarves.mh.ui.HeaderCircleButton(menuIcon, menuLabel ?: stringResource(R.string.obs_open_drawer), onMenu)
        }
        // Breathing room between ≡ and the trailing capsule (Guest 16:38Z): the pill never runs into either side.
        Box(
            // Balanced, the wider side keeps 6 dp to its neighbour and the narrower side takes the difference, so the pill
            // keeps room for the engine's name.
            Modifier.weight(1f).padding(
                start = if (skew > 8.dp) skew + 6.dp else if (-skew > 8.dp) 6.dp else 14.dp,
                end = if (-skew > 8.dp) -skew + 6.dp else if (skew > 8.dp) 6.dp else 14.dp,
            ).testTag(HEADER_PILL_SLOT_TAG),
            contentAlignment = Alignment.Center,
        ) {
            if (!showPill) return@Box
            val title = modelLabel ?: projectName ?: stringResource(R.string.obs_no_project)
            // Guest 10-27 (« linux prêt aussi »): no « Linux prêt », not even for TalkBack — ready is the normal state.
            val headerContext = listOfNotNull(projectName, branch?.takeIf { it.isNotBlank() }).joinToString(", ")
            val pillLabel = if (onModel != null) stringResource(R.string.obs_header_model_pill, title) else stringResource(R.string.obs_project_menu)
            GlassPill(
                onClick = onModel ?: onPill,
                onClickLabel = pillLabel,
                // Guest 16:38Z: the centre pill is 36 dp tall (its touch target stays 48 dp, see GlassPill).
                height = 36.dp,
                horizontalPadding = 14.dp,
                shadow = ObsidianFinesse.chromeShadow,
                frost = true,
                // 2.2 « pro »: flat chrome — one hairline, no specular rim or top line.
                flat = !ObsidianFinesse.chromeSpecular,
                border = if (ObsidianFinesse.chromeSpecular) specularBorder() else chromeBorder(),
                modifier = Modifier
                    .animateContentSize(ObsidianMotion.morph())
                    .semantics { stateDescription = headerContext }
                    .testTag(PROJECT_PILL_TAG),
            ) {
                // The live state morphs INTO the title line (« ● Réflexion »), then the engine's name comes back.
                // The screen's heading (A11yAudit: one per screen): the engine and the open conversation.
                androidx.compose.foundation.layout.Column(Modifier.weight(1f, fill = false).semantics { heading() }, horizontalAlignment = Alignment.CenterHorizontally) {
                    // beta2 (Guest 2026-10-24): « Flash 3.8 › » ↔ « ● Autorisation › » ↔ « Build APK » morph as ONE shared
                    // element (SharedTransitionLayout, spring 380 / 0.78): the label's bounds travel, the words cross-fade.
                    androidx.compose.animation.SharedTransitionLayout {
                        AnimatedContent(
                            island?.kind,
                            transitionSpec = {
                                (fadeIn(ObsidianMotion.morph()) + scaleIn(ObsidianMotion.morph(), initialScale = 0.92f)) togetherWith fadeOut(ObsidianMotion.morph())
                            },
                            contentAlignment = Alignment.Center,
                            label = "pill-island",
                        ) { kind ->
                            Box(
                                Modifier.sharedBounds(
                                    rememberSharedContentState(key = "header-pill-label"),
                                    animatedVisibilityScope = this@AnimatedContent,
                                    boundsTransform = { _, _ -> ObsidianMotion.morph() },
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                val st = island?.takeIf { it.kind == kind }
                                if (kind != null && st != null) IslandInline(st) else HeaderTitle(title)
                            }
                        }
                    }
                    if (!subtitle.isNullOrBlank()) FadingLine(subtitle, ObsidianType.caption, c.textSecondary)
                }
                // Design loop r1 (judge r0): a picker opens downwards — ⌄, as Claude's and ChatGPT's selectors.
                Icon(OutlawIcons.ChevronDown, null, Modifier.size(14.dp), tint = c.textSecondary)
            }
        }
        Row(Modifier.onSizeChanged { trailW = it.width }, verticalAlignment = Alignment.CenterVertically) {
        if (!wrapTrailing) HeaderTrailingExtras(timerSeconds, extraTrailing)
        // ChatGPT iOS: the trailing buttons share one glass capsule — « nouvelle discussion » (square and pencil) and ⋯.
        Box {
            if (onNew != null || showMore) {
                // Design loop r11 (judges r10 + r10b: a 100 × 40 capsule beside round discs): two discs, the same as ☰ and ‹.
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(HEADER_TRAILING_DISCS_TAG)) {
                    if (onNew != null) com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.NewChat, stringResource(R.string.obs_new_session), onNew)
                    if (showMore) com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.MoreHorizontal, stringResource(R.string.l4_menu_more), onPill, Modifier.testTag(HEADER_MORE_TAG))
                }
            } else {
                Spacer(Modifier.size(width = ObsidianFinesse.chromeButton, height = MIN_TOUCH))
            }
            pillMenu()
        }
        }
    }
    if (wrapTrailing) {
        // Critic N4: the 4 dp under the line only when it holds something (no gauge, no timer, no build button: no band).
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp).bottomGapIfContent(4.dp).testTag(HEADER_WRAP_TAG),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) { HeaderTrailingExtras(timerSeconds, extraTrailing) }
    }
    }
    }
}

/** Adds [gap] below the content, only when the content has a height (an empty row stays 0 dp tall). */
private fun Modifier.bottomGapIfContent(gap: androidx.compose.ui.unit.Dp): Modifier = this.then(
    Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val extra = if (placeable.height > 0) gap.roundToPx() else 0
        layout(placeable.width, placeable.height + extra) { placeable.place(0, 0) }
    },
)

/** Design loop r6: the centre pill's slot (balanced so the pill sits on the screen's axis). */
const val HEADER_PILL_SLOT_TAG = "v027-header-pill-slot"

/** Test tag of the header's second line (F2: the trailing extras at large text during a run). */
const val HEADER_WRAP_TAG = "obs_header_wrap"

/** F2: from this text scale the run's trailing extras wrap under the bar (150 % left the live label no room at 360 dp). */
const val HEADER_WRAP_FONT_SCALE = 1.3f

/** F2 (pure): whether the header puts its trailing extras on a second line: large text and a run under way. */
fun headerWrapsTrailing(fontScale: Float, live: Boolean): Boolean = live && fontScale >= HEADER_WRAP_FONT_SCALE

@Composable
private fun androidx.compose.foundation.layout.RowScope.HeaderTrailingExtras(timerSeconds: Long?, extraTrailing: @Composable () -> Unit) {
    extraTrailing()
    AnimatedVisibility(timerSeconds != null, enter = fadeIn() + scaleIn(ObsidianMotion.springy(), initialScale = 0.96f), exit = fadeOut() + scaleOut()) {
        TimerCapsule(timerSeconds ?: 0L, Modifier.padding(end = 6.dp))
    }
}

/** The engine's name, whole: when it does not fit, its compact form (« Gemini 3.8 Flash » → « Flash 3.8 »), never « Gem… ». */
// Design loop r4 (judge r3, global: « Gemini 3.8 Flash » on one screen, « Flash 3.8 » on the next): the header always says
// the compact form, so the same model reads the same on every screen whatever sits beside the pill.
@Composable
private fun HeaderTitle(title: String) {
    FadingLine(
        com.jarves.mh.ui.ModelNames.compact(title),
        ObsidianType.chromeTitle,
        OutlawTheme.colors.textPrimary,
    )
}

/** One line that is never ellipsized: past its room it fades at the end (spec « fade masks, never hard truncation »). */
@Composable
private fun FadingLine(text: String, style: androidx.compose.ui.text.TextStyle, color: Color, onOverflow: () -> Unit = {}) {
    var overflow by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableStateOf(false) }
    Text(
        text,
        style = style,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        onTextLayout = { r -> if (r.hasVisualOverflow) { overflow = true; onOverflow() } },
        modifier = if (overflow) Modifier.fadeEnd() else Modifier,
    )
}

/** One glass capsule holding several 48 dp icon buttons (the iOS 26 grouped bar buttons). */
@Composable
fun GlassButtonGroup(modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = ObsidianFinesse.chromeButton, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val inset = (MIN_TOUCH - height) / 2
    Box(modifier.height(MIN_TOUCH), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .matchParentSize()
                .padding(vertical = inset)
                .obsidianGlass(
                    RoundedCornerShape(50), if (glassFrosts()) Color.Transparent else obsidianGlassFill(),
                    if (ObsidianFinesse.chromeSpecular) specularBorder() else chromeBorder(),
                    shadow = ObsidianFinesse.chromeShadow, specularTop = ObsidianFinesse.chromeSpecular,
                )
                .glassBackdrop(obsidianGlassFill()),
        )
        Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
private fun GroupIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(MIN_TOUCH)
            .clip(CircleShape)
            .obsidianPress(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(ObsidianFinesse.chromeIcon), tint = OutlawTheme.colors.textPrimary) }
}

const val HEADER_MORE_TAG = "obsidian-header-more"

/** Design loop r11: the header row's side padding (12 dp + the 4 dp ring of a 48 dp target = the 16 dp gutter). */
val HEADER_ROW_PADDING = 12.dp

/** Design loop r11: the header's trailing discs (new chat, ⋯). */
const val HEADER_TRAILING_DISCS_TAG = "obsidian-header-trailing-discs"

/** Design loop r11: the chat header's page-colour veil. */
const val HEADER_VEIL_TAG = "obsidian-header-veil"

/** « ● 12 s »: the compact live timer capsule while the agent works. */
@Composable
fun TimerCapsule(seconds: Long, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(
        modifier
            .height(30.dp)
            .obsidianGlass(RoundedCornerShape(50), obsidianGlassFill(), specularBorder(), shadow = 6.dp)
            .padding(horizontal = 10.dp)
            .testTag(TIMER_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlowDot(obsidianAccent(ObsidianAccent.ICE))
        // R3 (critic R2 SHOULD-1): the same localized duration as the reasoning line (« 12 s », « ١٢ ث »), not « 12s ».
        Text(com.jarves.mh.ui.formatDuration(seconds), style = ObsidianType.caption.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Dynamic Island / Live Activity capsule
// ---------------------------------------------------------------------------------------------------------------

@Immutable
data class IslandState(val kind: Kind, val detail: String? = null, val progress: Float? = null) {
    enum class Kind { THINKING, READING, COMMAND, BUILD, APPROVAL }
}

/** What the island says right now (pure, ObsidianIslandTest): approval first, then the running step, else thinking. */
object IslandModel {
    fun of(isRunning: Boolean, items: List<ActivityItem>, approvalPending: Boolean): IslandState? {
        if (approvalPending) return IslandState(IslandState.Kind.APPROVAL)
        if (!isRunning) return null
        val live = items.lastOrNull { !it.isComplete && it.kind == ActivityKind.TOOL }
            ?: return IslandState(IslandState.Kind.THINKING)
        val target = SmartTool.cleanTarget(live.tool, live.detail).lineSequence().firstOrNull().orEmpty()
        return when (SmartTool.kind(live.tool, live.isCommand, live.detail)) {
            SmartTool.Kind.BUILD -> {
                val stage = GradlePipeline.stage(live.output.orEmpty(), finished = false, failed = false)
                IslandState(IslandState.Kind.BUILD, stage.name, GradlePipeline.progress(stage))
            }
            SmartTool.Kind.READ, SmartTool.Kind.SEARCH -> IslandState(IslandState.Kind.READING, target)
            SmartTool.Kind.COMMAND -> IslandState(IslandState.Kind.COMMAND, target)
            else -> IslandState(IslandState.Kind.THINKING)
        }
    }
}

/** The live state inside the header pill: « · ⟳ Build 62% », « · Réflexion », « · Lecture · SPEC.md », « · Autorisation ». */
@Composable
fun IslandInline(s: IslandState, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    var islandScale by androidx.compose.runtime.remember(s.kind) { androidx.compose.runtime.mutableFloatStateOf(1f) }
    // beta-3 merge (font150 chat audit): with v22-ag's /usage gauge beside it, a label that still overflows at the
    // smallest step is not drawn clipped: the dot stays and the words go to TalkBack (zero cut text, Guest).
    var labelHidden by androidx.compose.runtime.remember(s.kind) { androidx.compose.runtime.mutableStateOf(false) }
    val label = islandLabel(s) + (if (s.kind == IslandState.Kind.BUILD && s.progress != null) " ${Math.round(s.progress * 100)}%" else "")
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    // beta2: « Build APK » carries a subtle liquid fill behind its words, left → right by the build's progress.
    val fill by androidx.compose.animation.core.animateFloatAsState(
        if (s.kind == IslandState.Kind.BUILD) (s.progress ?: 0f).coerceIn(0f, 1f) else 0f,
        if (reduced) androidx.compose.animation.core.snap() else ObsidianMotion.fold(),
        label = "build-fill",
    )
    val fillColor = obsidianAccent(ObsidianAccent.ICE).copy(alpha = if (c.isDark) 0.22f else 0.16f)
    Row(
        modifier
            .then(
                if (s.kind == IslandState.Kind.BUILD) Modifier.drawBehind {
                    val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2f)
                    drawRoundRect(fillColor, size = size.copy(width = size.width * fill), cornerRadius = r)
                }.padding(horizontal = 6.dp) else Modifier,
            )
            .semantics { liveRegion = LiveRegionMode.Polite; if (labelHidden) contentDescription = label }
            .testTag(ISLAND_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (s.kind) {
            // beta2: « Build APK » with the outlined hammer (vector, no emoji).
            IslandState.Kind.BUILD -> Icon(OutlawIcons.Hammer, null, Modifier.size(14.dp), tint = c.textSecondary)
            // beta2: the amber dot breathes (alpha 0.4 → 1, 900 ms) while the approval waits; still under reduced motion.
            IslandState.Kind.APPROVAL -> {
                val alpha = if (reduced) 1f else androidx.compose.animation.core.rememberInfiniteTransition(label = "approval-pulse")
                    .animateFloat(com.jarves.mh.ui.motion.Beta2Motion.PULSE_MIN_ALPHA, 1f, com.jarves.mh.ui.motion.Beta2Motion.pulse(), label = "approval-alpha").value
                GlowDot(obsidianAccent(ObsidianAccent.GOLD), Modifier.graphicsLayer { this.alpha = alpha })
            }
            IslandState.Kind.READING -> GlowDot(obsidianAccent(ObsidianAccent.AMETHYST))
            IslandState.Kind.COMMAND -> GlowDot(obsidianAccent(ObsidianAccent.EMERALD))
            IslandState.Kind.THINKING -> GlowDot(obsidianAccent(ObsidianAccent.ICE))
        }
        if (!labelHidden) Text(
            label,
            style = ObsidianType.pill.copy(fontWeight = FontWeight.W500, fontSize = ObsidianType.pill.fontSize * islandScale),
            color = c.textSecondary,
            maxLines = 1,
            softWrap = false,
            // Never « … » (Guest: zero cut text): at large font sizes the label steps down until it fits whole.
            overflow = TextOverflow.Clip,
            onTextLayout = { r ->
                val tooWide = r.multiParagraph.intrinsics.maxIntrinsicWidth > r.size.width + 1f
                if (tooWide) { if (islandScale > 0.6f) islandScale -= 0.08f else labelHidden = true }
            },
            modifier = Modifier.widthIn(max = 130.dp),
        )
    }
}

@Composable
private fun islandLabel(s: IslandState): String = when (s.kind) {
    IslandState.Kind.THINKING -> stringResource(R.string.obs_island_thinking)
    IslandState.Kind.READING -> s.detail?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.obs_island_reading_file, it) } ?: stringResource(R.string.obs_island_reading)
    IslandState.Kind.COMMAND -> stringResource(R.string.obs_island_command)
    IslandState.Kind.BUILD -> stringResource(R.string.b2_island_build_apk)
    IslandState.Kind.APPROVAL -> stringResource(R.string.obs_island_approval)
}

const val HEADER_TAG = "obsidian-header"
const val PROJECT_PILL_TAG = "obsidian-project-pill"
const val TIMER_TAG = "obsidian-timer"
const val ISLAND_TAG = "obsidian-island"

/**
 * The project's current git branch for the header pill, read from `.git/HEAD` under the Linux root (PRoot → host path),
 * off the main thread; null when the project has no repository or the path does not resolve.
 */
@Composable
fun rememberProjectBranch(guestRoot: String?): String? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val branch = androidx.compose.runtime.produceState<String?>(null, guestRoot) {
        value = if (guestRoot == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ProotBridge.hostFile(context, "$guestRoot/.git/HEAD")?.takeIf { it.isFile }?.readText() }.getOrNull()
                ?.let { ProotBridge.branchOf(it) }
        }
    }
    return branch.value
}
