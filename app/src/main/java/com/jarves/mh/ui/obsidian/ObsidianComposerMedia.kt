package com.jarves.mh.ui.obsidian

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import java.io.File

/**
 * OBSIDIAN « Utilisateur → Agent » (AUDIT v3 §2.3): what the composer's « + » can send beyond a photo and files —
 * an annotated screenshot and a screen video (six JPEG frames for engines that do not read video). The mission screen
 * provides the launchers; null hides the entry.
 */
class ComposerMediaActions(
    val annotateScreenshot: (() -> Unit)? = null,
    val screenVideo: (() -> Unit)? = null,
    /** v2f: film a video with the camera and attach the clip itself (null hides « Filmer une vidéo »). */
    val recordVideo: (() -> Unit)? = null,
)

val LocalComposerMedia = staticCompositionLocalOf { ComposerMediaActions() }

/** Six evenly spaced frames of a screen recording, as JPEGs, for engines that only read images (pure timing in [frameTimesUs]). */
object FrameExtractor {
    const val FRAMES = 6

    /** Centre of each of [count] equal slices of the clip, in µs (never the black first/last frame). */
    fun frameTimesUs(durationMs: Long, count: Int = FRAMES): List<Long> {
        if (durationMs <= 0 || count <= 0) return emptyList()
        return (0 until count).map { i -> ((i + 0.5) / count * durationMs * 1000.0).toLong() }
    }

    /** Off the main thread only. Files go to [outDir] as `<stem>_frame1.jpg` … (≤ 1280 px on the long side). */
    fun extract(context: Context, uri: Uri, outDir: File, count: Int = FRAMES): List<File> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            outDir.mkdirs()
            val stem = "screen_" + System.currentTimeMillis()
            frameTimesUs(duration, count).mapIndexedNotNull { i, t ->
                val frame = r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return@mapIndexedNotNull null
                val scaled = scaleDown(frame, 1280)
                val f = File(outDir, "${stem}_frame${i + 1}.jpg")
                f.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                f
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { r.release() }
        }
    }

    internal fun scaleDown(b: Bitmap, maxPx: Int): Bitmap {
        val longer = maxOf(b.width, b.height)
        if (longer <= maxPx) return b
        val k = maxPx.toFloat() / longer
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
    }

    /** A picked image, decoded to at most 2048 px for the annotation editor. Off the main thread only. */
    fun loadForAnnotation(context: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2048) sample *= 2
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()
}

private class Stroke2(val color: Color, val points: MutableList<Offset> = mutableListOf())

/**
 * « Capture annotée »: draw on a screenshot with a finger (three colours, undo), then « Joindre » writes a PNG with the
 * strokes burnt in, at the image's own resolution, and hands it to [onDone].
 */
@Composable
fun AnnotationEditor(bitmap: Bitmap, outDir: File, onDone: (File) -> Unit, onCancel: () -> Unit) {
    val strokes = remember { mutableStateListOf<Stroke2>() }
    var color by remember { mutableStateOf(ObsidianColors.coral) }
    var tick by remember { mutableStateOf(0) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().testTag(ANNOTATION_TAG)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassCircleButton(OutlawIcons.Close, stringResource(R.string.n_search_close), onCancel)
                Spacer(Modifier.weight(1f))
                listOf(ObsidianColors.coral, Color.White, ObsidianColors.ice).forEach { c ->
                    val label = stringResource(R.string.obs_annotate_color)
                    Box(
                        Modifier
                            .padding(horizontal = 5.dp)
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(c)
                            .border(if (c == color) 3.dp else 1.dp, Color.White.copy(alpha = if (c == color) 0.9f else 0.3f), CircleShape)
                            .obsidianPress(onClickLabel = label) { color = c }
                            .semantics { contentDescription = label },
                    )
                }
                Spacer(Modifier.weight(1f))
                GlassPill(onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) }, height = 38.dp) {
                    Text(stringResource(R.string.obs_annotate_undo), style = ObsidianType.pill, color = Color.White)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val ratio = bitmap.width.toFloat() / bitmap.height
                val boxRatio = maxWidth.value / maxHeight.value
                val w = if (ratio > boxRatio) maxWidth else maxHeight * ratio
                val h = if (ratio > boxRatio) maxWidth / ratio else maxHeight
                Box(Modifier.size(w, h)) {
                    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(color) {
                            detectDragGestures(
                                onDragStart = { o -> strokes += Stroke2(color, mutableListOf(o)); tick++ },
                                onDrag = { change, _ -> strokes.lastOrNull()?.points?.add(change.position); tick++ },
                            )
                        },
                    ) {
                        if (tick < 0) return@Canvas // read: a new point redraws
                        strokes.forEach { s ->
                            if (s.points.size > 1) {
                                val p = Path().apply { moveTo(s.points[0].x, s.points[0].y); s.points.drop(1).forEach { lineTo(it.x, it.y) } }
                                drawPath(p, s.color, style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }
                    }
                }
                val viewWidthPx = with(androidx.compose.ui.platform.LocalDensity.current) { w.toPx() }
                val strokePx = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.toPx() }
                val attach = {
                    val f = burnIn(bitmap, strokes.map { it.color to it.points.toList() }, viewWidthPx, strokePx, outDir)
                    if (f != null) onDone(f)
                }
                Box(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    WhitePill(stringResource(R.string.obs_annotate_attach), { attach() }, height = 48.dp)
                }
            }
        }
    }
}

/** Writes [bitmap] with the strokes drawn at the image's own scale (view px → bitmap px, one factor: the view fits the image). */
private fun burnIn(bitmap: Bitmap, strokes: List<Pair<Color, List<Offset>>>, viewWidthPx: Float, strokePx: Float, outDir: File): File? = runCatching {
    val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = android.graphics.Canvas(out)
    val k = out.width / viewWidthPx.coerceAtLeast(1f)
    strokes.forEach { (c, pts) ->
        if (pts.size < 2) return@forEach
        val paint = android.graphics.Paint().apply {
            color = c.toArgb()
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = strokePx * k
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
            isAntiAlias = true
        }
        val path = android.graphics.Path().apply {
            moveTo(pts[0].x * k, pts[0].y * k)
            pts.drop(1).forEach { lineTo(it.x * k, it.y * k) }
        }
        canvas.drawPath(path, paint)
    }
    outDir.mkdirs()
    File(outDir, "annotated_" + System.currentTimeMillis() + ".png").also { f -> f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) } }
}.getOrNull()

const val ANNOTATION_TAG = "obsidian-annotation"
