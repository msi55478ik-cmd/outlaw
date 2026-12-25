package com.jarves.mh.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.devtools.LiveComputer
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.obsidian.obsidianPress
import com.jarves.mh.ui.theme.OutlawTheme

/** What the live card shows: the browser's last frame, or the terminal's last lines. */
sealed interface LiveComputerView {
    data class Browser(val screen: LiveComputer.Screen) : LiveComputerView
    data class Terminal(val lines: List<String>) : LiveComputerView
}

/** Opens the full view of the agent's computer (browser or terminal); null = no « Ouvrir » (no dead button). */
val LocalOpenLiveComputer = staticCompositionLocalOf<((LiveComputerView) -> Unit)?> { null }

const val LIVE_CARD_TAG = "v020-live-card"
const val LIVE_CARD_STOP_TAG = "v020-live-card-stop"
const val LIVE_CARD_OPEN_TAG = "v020-live-card-open"
const val LIVE_CARD_STEP_TAG = "v020-live-card-step"

/** The terminal's last [max] lines from a running command's output, secrets masked (same rules as the computer page). */
fun liveTerminalLines(command: String, output: String?, max: Int = 4): List<String> =
    com.jarves.mh.ui.myagents.computerPreview(listOf(com.jarves.mh.ui.TerminalOutputLine(command = command, output = output.orEmpty())), max)

/** H3: the present-tense step for a browser action (grey, no bubble, under the card). */
@Composable
fun liveStepLabel(action: LiveComputer.Action): String = stringResource(
    when (action) {
        LiveComputer.Action.OPEN -> R.string.v020_live_opening
        LiveComputer.Action.CLICK -> R.string.v020_live_clicking
        LiveComputer.Action.TYPE -> R.string.v020_live_typing
        LiveComputer.Action.READ -> R.string.v020_live_reading
    },
)

/**
 * OUTLAW 0.2.0 lot H1 + H3 (Hark / Muse / Dot « ordinateur en direct »): while the agent uses its browser or its terminal,
 * one card in the thread — a 16:10 thumbnail (the browser's last frame, at most one a second, or the terminal's last
 * lines), a chip with the site (host only) and the live dots, « Ouvrir » for the full view, ✕ = the turn's stop. Under it,
 * the step in the present tense, grey, no bubble (H3). The dots stand still under reduced motion (TypingDots).
 */
@Composable
fun LiveComputerCard(view: LiveComputerView, step: String?, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val open = LocalOpenLiveComputer.current
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(
            Modifier
                .fillMaxWidth(0.86f)
                .testTag(LIVE_CARD_TAG)
                .clip(shape)
                .background(ObsidianFinesse.agentBubbleFill())
                .border(ObsidianFinesse.hairline, c.border, shape)
                .padding(6.dp),
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(15.dp)).background(c.codeBackground)) {
                when (view) {
                    is LiveComputerView.Browser -> {
                        val frame = view.screen.frame
                        val bitmap = remember(frame, view.screen.frameAt) {
                            frame?.takeIf { it.isFile }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
                        }
                        if (bitmap != null) {
                            Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                        } else {
                            Icon(OutlawIcons.Globe, null, Modifier.align(Alignment.Center).size(28.dp), tint = c.textTertiary)
                        }
                    }
                    is LiveComputerView.Terminal -> androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr,
                    ) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Bottom) {
                            view.lines.forEach { line ->
                                Text(
                                    line,
                                    style = ObsidianType.caption.copy(fontFamily = FontFamily.Monospace),
                                    color = if (line.startsWith("$ ")) c.textPrimary else c.textSecondary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                com.jarves.mh.ui.TypingDots()
                Spacer(Modifier.width(8.dp))
                val where = when (view) {
                    is LiveComputerView.Browser -> view.screen.host ?: stringResource(R.string.v020_live_browser)
                    is LiveComputerView.Terminal -> stringResource(R.string.v020_live_terminal)
                }
                Text(where, style = ObsidianType.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (open != null) {
                    val openLabel = stringResource(R.string.v020_live_open)
                    Box(
                        Modifier.testTag(LIVE_CARD_OPEN_TAG).height(com.jarves.mh.ui.obsidian.MIN_TOUCH).padding(horizontal = 12.dp)
                            .obsidianPress(onClickLabel = openLabel) { open(view) },
                        contentAlignment = Alignment.Center,
                    ) { Text(openLabel, style = ObsidianType.caption, color = c.accentText) }
                }
                // ✕ = the turn's ■ (one stop, never a second way to end it). 0.2.5: in the row under the page, never over it
                // (in Arabic the mirrored ✕ covered the page's title).
                val stopLabel = stringResource(R.string.v020_live_stop)
                Box(
                    Modifier.size(com.jarves.mh.ui.obsidian.MIN_TOUCH).testTag(LIVE_CARD_STOP_TAG)
                        .obsidianPress(onClickLabel = stopLabel, onClick = onStop).semantics { contentDescription = stopLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = if (c.isDark) 0.16f else 0.08f)), contentAlignment = Alignment.Center) {
                        Icon(OutlawIcons.Close, null, Modifier.size(16.dp), tint = c.textPrimary)
                    }
                }
            }
        }
        if (step != null) Text(step, style = ObsidianType.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp, top = 6.dp).testTag(LIVE_CARD_STEP_TAG))
    }
}


const val LIVE_SCREEN_TAG = "v020-live-screen"
const val LIVE_SCREEN_TAKE_TAG = "v020-live-take"

/**
 * OUTLAW 0.2.0 H2 (Dot take-over), browser only: the agent's browser full screen. « Jules a la main · Prendre la main »;
 * once taken, the page itself is under the person's finger (the agent's next browser action waits) and the bar reads
 * « Tu as la main · Rendre la main ». Leaving the view hands the browser back, so the agent never waits on a closed screen.
 */
@Composable
fun LiveBrowserScreen(agentName: String, onBack: () -> Unit, modifier: Modifier = Modifier, onStop: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    val screen by LiveComputer.screen.collectAsState()
    val personHas by com.jarves.mh.outlaw.devtools.TakeOver.personHasControl.collectAsState()
    androidx.activity.compose.BackHandler(onBack = onBack)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { com.jarves.mh.outlaw.devtools.TakeOver.giveBack() } }
    Column(modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding().testTag(LIVE_SCREEN_TAG)) {
        // 0.2.2 B3 (Hark video 2): while the person has the hand — ✕, « C'est vous qui décidez » + the site, ✓ (give it back).
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (personHas) com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.Close, stringResource(R.string.action_back), onBack)
            else com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.ChevronLeft, stringResource(R.string.action_back), onBack)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f), horizontalAlignment = if (personHas) Alignment.CenterHorizontally else Alignment.Start) {
                Text(
                    stringResource(if (personHas) R.string.b3c_take_title else R.string.v020_live_browser),
                    style = ObsidianType.row, color = c.textPrimary, maxLines = 1, modifier = Modifier.testTag(LIVE_SCREEN_TITLE_TAG),
                )
                screen?.host?.let { Text(it, style = ObsidianType.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.width(8.dp))
            if (personHas) com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.Check, stringResource(R.string.v020_take_give), onClick = { com.jarves.mh.outlaw.devtools.TakeOver.giveBack() }, modifier = Modifier.testTag(LIVE_SCREEN_TAKE_TAG))
            // 0.2.5 (Grok « Ordinateur »): Stop stays one tap away while the agent has the hand, top end.
            else if (onStop != null) com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.StopSquare, stringResource(R.string.b3c_take_stop), onClick = onStop, modifier = Modifier.testTag(LIVE_SCREEN_STOP_TAG))
            else Spacer(Modifier.size(48.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = if (personHas) 0.dp else 12.dp).clip(RoundedCornerShape(if (personHas) 0.dp else 16.dp)).background(c.codeBackground)) {
            val live = LiveComputer.liveView?.get()
            if (personHas && live != null) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { live.also { v -> (v.parent as? android.view.ViewGroup)?.removeView(v) } },
                    onRelease = { v -> (v.parent as? android.view.ViewGroup)?.removeView(v) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val s = screen
                val bitmap = remember(s?.frame, s?.frameAt) {
                    s?.frame?.takeIf { it.isFile }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
                }
                if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, alignment = Alignment.TopCenter)
                else Icon(OutlawIcons.Globe, null, Modifier.align(Alignment.Center).size(32.dp), tint = c.textTertiary)
            }
            if (personHas) {
                // The floating bar (give the hand back, copy, paste) and « Arrêter la tâche » at the bottom start.
                TakeOverBar(live as? android.webkit.WebView, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp))
                onStop?.let { stop ->
                    Box(
                        Modifier.align(Alignment.BottomStart).padding(16.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                            .background(c.surface).testTag(LIVE_SCREEN_STOP_TAG).obsidianPress(onClickLabel = stringResource(R.string.b3c_take_stop)) { stop() }
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.b3c_take_stop), style = ObsidianType.row, color = c.danger, modifier = Modifier.padding(vertical = 13.dp)) }
                }
            }
        }
        if (!personHas) Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.v020_take_agent_has, agentName), style = ObsidianType.row, color = c.textPrimary)
            Spacer(Modifier.size(10.dp))
            val label = stringResource(R.string.v020_take_take)
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.primary)
                    .testTag(LIVE_SCREEN_TAKE_TAG)
                    .obsidianPress(onClickLabel = label) { com.jarves.mh.outlaw.devtools.TakeOver.take() },
                contentAlignment = Alignment.Center,
            ) { Text(label, style = ObsidianType.row, color = c.onPrimary) }
        }
    }
}

const val LIVE_SCREEN_TITLE_TAG = "b3-live-title"
const val LIVE_SCREEN_STOP_TAG = "b3-live-stop"
const val LIVE_SCREEN_BAR_TAG = "b3-live-bar"

/** Hark's floating bar while the person drives: give the hand back, copy the selection, paste the clipboard into the page. */
@Composable
private fun TakeOverBar(web: android.webkit.WebView?, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    Row(
        modifier.clip(RoundedCornerShape(28.dp)).background(c.surface).padding(horizontal = 6.dp).testTag(LIVE_SCREEN_BAR_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.Hand, stringResource(R.string.v020_take_give), onClick = { com.jarves.mh.outlaw.devtools.TakeOver.giveBack() })
        if (web != null) {
            com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.Copy, stringResource(R.string.b3c_copy), onClick = {
                web.evaluateJavascript("window.getSelection().toString()") { v ->
                    val t = runCatching { org.json.JSONArray("[$v]").optString(0) }.getOrNull().orEmpty()
                    if (t.isNotEmpty()) clip.setText(androidx.compose.ui.text.AnnotatedString(t))
                }
            })
            com.jarves.mh.ui.HeaderCircleButton(OutlawIcons.ClipboardPaste, stringResource(R.string.b3c_paste), onClick = {
                clip.getText()?.text?.takeIf { it.isNotEmpty() }?.let { t ->
                    web.evaluateJavascript("document.execCommand('insertText', false, " + org.json.JSONObject.quote(t) + ")", null)
                }
            })
        }
    }
}
