package com.jarves.mh.ui.obsidian

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * OBSIDIAN media bridge, players (AUDIT v3 §2.3 « Agent → Utilisateur »): a video the agent made plays from the chat
 * (poster frame + duration inline, full-screen player on tap), an audio file plays inline, an SVG and a mermaid
 * diagram render in place. Every card keeps « Enregistrer / Partager ». Metadata reading goes through
 * [LocalMediaMetaReader] so screenshot tests can hand in a poster without a codec.
 */
data class MediaMeta(val poster: ImageBitmap?, val durationMs: Long, val width: Int, val height: Int) {
    /** Display ratio (width / height) from the poster when there is one, else the stream size; null when unknown. */
    val ratio: Float?
        get() = when {
            poster != null && poster.height > 0 -> poster.width.toFloat() / poster.height
            width > 0 && height > 0 -> width.toFloat() / height
            else -> null
        }
}

fun interface MediaMetaReader {
    fun read(file: File): MediaMeta?
}

/** Duration, size and (for a video) a poster frame, read with the platform retriever. */
object PlatformMediaMeta : MediaMetaReader {
    override fun read(file: File): MediaMeta? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val poster = if (hasVideo) {
                val at = MediaFormat.posterTimeUs(dur)
                r.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { MediaFormat.scaleDown(it, 1280) }?.asImageBitmap()
            } else {
                null
            }
            MediaMeta(poster, dur, w, h)
        } finally {
            r.release()
        }
    }.getOrNull()
}

val LocalMediaMetaReader = staticCompositionLocalOf<MediaMetaReader> { PlatformMediaMeta }

/** Pure helpers (MediaFormatTest). */
object MediaFormat {
    /** « 0:07 », « 1:24 », « 1:02:03 ». */
    fun duration(ms: Long): String {
        val total = (ms.coerceAtLeast(0L) + 500L) / 1000L
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Poster at 1 s, or a third of a short clip (never the black first frame of a fade-in). */
    fun posterTimeUs(durationMs: Long): Long = if (durationMs <= 0L) 0L else minOf(1_000L, durationMs / 3L) * 1000L

    fun scaleDown(b: Bitmap, maxSide: Int): Bitmap {
        val side = maxOf(b.width, b.height)
        if (side <= maxSide) return b
        val k = maxSide.toFloat() / side
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
    }

    /**
     * Bar heights (0.25..1) for the audio card's track line: a stable decorative pattern seeded by the file name,
     * not a decoded waveform (decoding would cost a full pass over the file for a picture).
     */
    fun bars(seed: String, count: Int): List<Float> {
        var x = seed.hashCode().toLong() and 0xffffffffL
        return List(count) {
            x = (x * 1103515245L + 12345L) and 0x7fffffffL
            0.25f + 0.75f * ((x % 1000L).toFloat() / 1000f)
        }
    }

    /** HTML for one SVG file, centred, transparent, no script. */
    fun svgPage(fileName: String): String =
        "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head>" +
            "<body style=\"margin:0;background:transparent;display:flex;align-items:center;justify-content:center;height:100vh\">" +
            "<img src=\"" + Uri.encode(fileName) + "\" style=\"max-width:100%;max-height:100%\"></body></html>"

    /** HTML for one mermaid diagram with the bundled mermaid.js; the rendered height comes back as the page title. */
    fun mermaidPage(code: String, dark: Boolean): String {
        val esc = code.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val theme = if (dark) "dark" else "neutral"
        val vars = if (dark) {
            "{background:'transparent',primaryColor:'#18181E',primaryTextColor:'#FAFAFA',primaryBorderColor:'#3F3F46',lineColor:'#A1A1AA',secondaryColor:'#111115',tertiaryColor:'#111115',fontFamily:'sans-serif',fontSize:'14px'}"
        } else {
            "{background:'transparent',fontFamily:'sans-serif',fontSize:'14px'}"
        }
        return "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<style>html,body{margin:0;background:transparent}#d{padding:8px;display:flex;justify-content:center}svg{max-width:100%;height:auto}</style>" +
            "<script src=\"mermaid.min.js\"></script></head><body><div id=\"d\"><pre class=\"mermaid\">" + esc + "</pre></div><script>" +
            "mermaid.initialize({startOnLoad:false,securityLevel:'strict',theme:'" + theme + "',themeVariables:" + vars + "});" +
            "mermaid.run().then(function(){document.title='h'+Math.ceil(document.getElementById('d').getBoundingClientRect().height)})" +
            ".catch(function(){document.title='err'});</script></body></html>"
    }

    /** « h312 » → 312 (CSS px); anything else → null. */
    fun heightFromTitle(title: String?): Int? = title?.takeIf { it.startsWith("h") }?.drop(1)?.toIntOrNull()?.takeIf { it in 1..4000 }
}

/** The light media frame of the v3 mockups: squircle, faint fill, top-edge specular only, no 1px box all round. */
@Composable
internal fun Modifier.mediaFrame(): Modifier =
    this.obsidianGlass(SquircleShape(18.dp), obsidianGlassFill(), specularBorder(), shadow = 0.dp)

// ---------------------------------------------------------------- video

@Composable
internal fun VideoCard(file: File, name: String, modifier: Modifier = Modifier) {
    val reader = LocalMediaMetaReader.current
    val io = com.jarves.mh.ui.LocalThumbnailDecodeContext.current
    val meta by produceState<MediaMeta?>(null, file, reader) { value = withContext(io) { reader.read(file) } }
    var playing by remember { mutableStateOf(false) }
    val ratio = (meta?.ratio ?: (16f / 9f)).coerceIn(0.56f, 2.0f)
    val playLabel = stringResource(R.string.obs_media_play)
    Column(modifier.fillMaxWidth().mediaFrame().testTag(MEDIA_VIDEO_TAG)) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .aspectRatio(ratio)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Color(0xFF111115))
                .clickable(role = Role.Button, onClickLabel = playLabel) { playing = true },
            contentAlignment = Alignment.Center,
        ) {
            meta?.poster?.let { Image(it, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
            PlayGlyph(Modifier.semantics { contentDescription = playLabel })
            meta?.durationMs?.takeIf { it > 0 }?.let { d ->
                Text(
                    MediaFormat.duration(d),
                    style = ObsidianType.pill,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        MediaActionsRow(file, name)
    }
    if (playing) VideoLightbox(file, name) { playing = false }
}

/** A frosted round play button (56dp), white triangle. */
@Composable
private fun PlayGlyph(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.20f))
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent))),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.PlayArrow, null, Modifier.size(32.dp), tint = Color.White) }
}

/** Full-screen player: the platform VideoView with its controls, black, close top-right, Enregistrer / Partager. */
@Composable
private fun VideoLightbox(file: File, name: String, onClose: () -> Unit) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    DisposableEffect(file) { onDispose { view?.stopPlayback(); view = null } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).testTag(VIDEO_PLAYER_TAG).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val controller = MediaController(ctx)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setOnPreparedListener { mp -> mp.isLooping = false; start() }
                        setVideoPath(file.absolutePath)
                        view = this
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            GlassCircleButton(OutlawIcons.Close, stringResource(R.string.n_search_close), onClose, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp))
            LightboxActions(file, Modifier.align(Alignment.BottomCenter))
        }
    }
}

// ---------------------------------------------------------------- audio

@Composable
internal fun AudioCard(file: File, name: String, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val reader = LocalMediaMetaReader.current
    val io = com.jarves.mh.ui.LocalThumbnailDecodeContext.current
    val meta by produceState<MediaMeta?>(null, file, reader) { value = withContext(io) { reader.read(file) } }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    val duration = meta?.durationMs ?: 0L
    DisposableEffect(file) { onDispose { player?.release(); player = null } }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let { p -> runCatching { position = p.currentPosition.toLong() } }
            delay(200)
        }
    }
    fun toggle() {
        val p = player ?: runCatching {
            MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener { playing = false; position = 0L }
            }
        }.getOrNull()?.also { player = it } ?: return
        if (playing) { p.pause(); playing = false } else { p.start(); playing = true }
    }
    val label = stringResource(if (playing) R.string.obs_media_pause else R.string.obs_media_play)
    Column(modifier.fillMaxWidth().mediaFrame().testTag(MEDIA_AUDIO_TAG)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Color.White).obsidianPress(onClickLabel = label) { toggle() }.semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(22.dp), tint = Color(0xFF09090B)) }
            Spacer(Modifier.width(12.dp))
            val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            TrackLine(
                seed = name,
                fraction = fraction,
                modifier = Modifier.weight(1f).height(28.dp),
                onSeek = { f -> player?.let { p -> val to = (f * duration).toLong(); runCatching { p.seekTo(to.toInt()) }; position = to } },
            )
            Spacer(Modifier.width(12.dp))
            Text(
                if (playing || position > 0) MediaFormat.duration(position) else MediaFormat.duration(duration),
                style = ObsidianType.code.copy(fontSize = ObsidianType.caption.fontSize),
                color = c.textSecondary,
                maxLines = 1,
            )
        }
        MediaActionsRow(file, name)
    }
}

@Composable
private fun TrackLine(seed: String, fraction: Float, modifier: Modifier, onSeek: (Float) -> Unit) {
    val bars = remember(seed) { MediaFormat.bars(seed, 36) }
    val on = OutlawTheme.colors.textPrimary
    val off = on.copy(alpha = 0.26f)
    Canvas(modifier.pointerInput(Unit) { detectTapGestures { o -> onSeek((o.x / size.width).coerceIn(0f, 1f)) } }) {
        val gap = 2.dp.toPx()
        val w = (size.width - gap * (bars.size - 1)) / bars.size
        bars.forEachIndexed { i, b ->
            val x = i * (w + gap)
            val h = size.height * b
            val played = (i + 0.5f) / bars.size <= fraction
            drawRoundRect(if (played) on else off, Offset(x, (size.height - h) / 2f), Size(w, h), CornerRadius(w / 2f, w / 2f))
        }
    }
}

// ---------------------------------------------------------------- svg

@Composable
internal fun SvgCard(file: File, name: String, modifier: Modifier = Modifier) {
    var full by remember { mutableStateOf(false) }
    val openLabel = stringResource(R.string.uxa_image_open)
    Column(modifier.fillMaxWidth().mediaFrame().testTag(MEDIA_SVG_TAG)) {
        Box(Modifier.fillMaxWidth().height(220.dp).padding(8.dp)) {
            SvgWebView(file, zoomable = false, modifier = Modifier.fillMaxSize())
            // The WebView eats touches: a clear layer on top opens the lightbox.
            Box(Modifier.fillMaxSize().clickable(role = Role.Image, onClickLabel = openLabel) { full = true })
        }
        MediaActionsRow(file, name)
    }
    if (full) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).testTag(LIGHTBOX_TAG)) {
                SvgWebView(file, zoomable = true, modifier = Modifier.fillMaxSize().statusBarsPadding())
                GlassCircleButton(OutlawIcons.Close, stringResource(R.string.n_search_close), { full = false }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp))
                LightboxActions(file, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun SvgWebView(file: File, zoomable: Boolean, modifier: Modifier) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = false
                settings.allowFileAccess = true
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.setSupportZoom(zoomable)
                settings.builtInZoomControls = zoomable
                settings.displayZoomControls = false
                val base = Uri.fromFile(file.parentFile ?: file).toString().trimEnd('/') + "/"
                loadDataWithBaseURL(base, MediaFormat.svgPage(file.name), "text/html", "utf-8", null)
            }
        },
        modifier = modifier,
    )
}

// ---------------------------------------------------------------- mermaid

/**
 * A ```mermaid block or a .mmd file: the diagram drawn by the bundled mermaid.js (assets/mermaid, MIT, offline,
 * network blocked, no JS bridge), with a « Code » toggle for the source; tap = full screen, pinch to zoom.
 */
@android.annotation.SuppressLint("SetJavaScriptEnabled") // bundled mermaid.js on the agent's diagram text; no JS interface, network blocked
@Composable
fun MermaidCard(code: String, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val dark = c.isDark
    var showCode by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    var heightPx by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val openLabel = stringResource(R.string.uxa_image_open)
    Column(modifier.fillMaxWidth().mediaFrame().testTag(MERMAID_TAG)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.obs_media_diagram), style = ObsidianType.caption, color = traceColor(), modifier = Modifier.weight(1f), maxLines = 1)
            GlassPill(onClick = { showCode = !showCode }, height = 30.dp) {
                Text(stringResource(if (showCode || failed) R.string.obs_media_diagram else R.string.obs_media_code), style = ObsidianType.pill, color = c.textPrimary, maxLines = 1)
            }
        }
        if (showCode || failed) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SelectionContainer {
                    Text(code.trimEnd(), style = ObsidianType.code, color = c.textSecondary, modifier = Modifier.fillMaxWidth().padding(14.dp))
                }
            }
        } else {
            val h = if (heightPx > 0) with(density) { heightPx.toDp() }.coerceIn(80.dp, 520.dp) else 180.dp
            Box(Modifier.fillMaxWidth().height(h)) {
                MermaidWebView(code, dark, zoomable = false, modifier = Modifier.fillMaxSize(), onHeight = { cssPx -> heightPx = with(density) { cssPx.dp.roundToPxCompat(this) } }, onError = { failed = true })
                Box(Modifier.fillMaxSize().clickable(role = Role.Image, onClickLabel = openLabel) { full = true })
            }
        }
    }
    if (full) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(c.background).testTag(LIGHTBOX_TAG)) {
                MermaidWebView(code, dark, zoomable = true, modifier = Modifier.fillMaxSize().statusBarsPadding().padding(top = 56.dp), onHeight = {}, onError = {})
                GlassCircleButton(OutlawIcons.Close, stringResource(R.string.n_search_close), { full = false }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp))
            }
        }
    }
}

private fun androidx.compose.ui.unit.Dp.roundToPxCompat(d: androidx.compose.ui.unit.Density): Int = with(d) { this@roundToPxCompat.roundToPx() }

@android.annotation.SuppressLint("SetJavaScriptEnabled") // see MermaidCard
@Composable
private fun MermaidWebView(code: String, dark: Boolean, zoomable: Boolean, modifier: Modifier, onHeight: (Int) -> Unit, onError: () -> Unit) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.setSupportZoom(zoomable)
                settings.builtInZoomControls = zoomable
                settings.displayZoomControls = false
                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        if (title == "err") onError() else MediaFormat.heightFromTitle(title)?.let(onHeight)
                    }
                }
                loadDataWithBaseURL("file:///android_asset/mermaid/", MediaFormat.mermaidPage(code, dark), "text/html", "utf-8", null)
            }
        },
        modifier = modifier,
    )
}

const val MEDIA_VIDEO_TAG = "obsidian-media-video"
const val VIDEO_PLAYER_TAG = "obsidian-video-player"
const val MEDIA_AUDIO_TAG = "obsidian-media-audio"
const val MEDIA_SVG_TAG = "obsidian-media-svg"
const val MERMAID_TAG = "obsidian-mermaid"

