package com.jarves.mh.ui.v021.viewer

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/** n°18: the pages of a PDF, drawn on demand (the real one is [RendererPdfPages]; the tests hand their own). */
interface PdfPages : Closeable {
    val count: Int

    /** Height ÷ width of page [index]. */
    fun aspect(index: Int): Float

    /** Page [index] drawn [widthPx] wide on white, or null when it cannot be drawn. */
    fun render(index: Int, widthPx: Int): ImageBitmap?

    /** Pages already in memory (a preview, the tests) are drawn at once instead of off the main thread. */
    val drawsInstantly: Boolean get() = false
}

/** Android's own [PdfRenderer] (no network, nothing leaves the phone); one page open at a time, as it requires. */
class RendererPdfPages private constructor(private val fd: ParcelFileDescriptor, private val renderer: PdfRenderer) : PdfPages {
    private val aspects: FloatArray = FloatArray(renderer.pageCount) { i ->
        renderer.openPage(i).use { p -> if (p.width > 0) p.height.toFloat() / p.width else 1.414f }
    }

    override val count: Int get() = aspects.size

    override fun aspect(index: Int): Float = aspects.getOrElse(index) { 1.414f }

    override fun render(index: Int, widthPx: Int): ImageBitmap? = synchronized(this) {
        runCatching {
            val w = widthPx.coerceIn(64, 2400)
            val h = (w * aspect(index)).toInt().coerceIn(64, 4800)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(android.graphics.Color.WHITE)
            renderer.openPage(index).use { it.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
            bmp.asImageBitmap()
        }.getOrNull()
    }

    override fun close() = synchronized(this) {
        runCatching { renderer.close() }
        runCatching { fd.close() }
        Unit
    }

    companion object {
        /** Null when the file is not a PDF Android can read (damaged, protected by a password). */
        fun open(file: File): RendererPdfPages? = runCatching {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try { RendererPdfPages(fd, PdfRenderer(fd)) } catch (e: Exception) { fd.close(); throw e }
        }.getOrNull()
    }
}

const val V021V_PDF_PAGES_TAG = "v021v_pdf_pages"

/** « Page 2 sur 5 » — the page most on screen. */
internal fun pdfPageShown(firstVisible: Int, count: Int): Int = (firstVisible + 1).coerceIn(1, count.coerceAtLeast(1))

/**
 * The reader: white pages one under the other on the viewer's background, a page counter at the foot, two fingers to zoom
 * (one finger keeps scrolling). Pages are drawn when they come on screen, off the main thread.
 */
@Composable
fun PdfReaderBody(pages: PdfPages, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val list = rememberLazyListState()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val shown by remember(pages) { derivedStateOf { pdfPageShown(list.firstVisibleItemIndex, pages.count) } }
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(if (c.isDark) Color(0xFF111316) else Color(0xFFEDEFF2))
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 4f)
                            val maxX = size.width * (scale - 1f) / 2f
                            offset = if (scale == 1f) Offset.Zero else Offset((offset.x + event.calculatePan().x).coerceIn(-maxX, maxX), 0f)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        val widthPx = with(LocalDensity.current) { (maxWidth - 32.dp).roundToPx() }
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x }
                .testTag(V021V_PDF_PAGES_TAG),
        ) {
            items(pages.count) { i -> PdfPage(pages, i, widthPx) }
        }
        if (pages.count > 0) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(stringResource(R.string.v021v_pdf_page, shown, pages.count), style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.W600), color = Color.White)
            }
        }
    }
}

@Composable
private fun PdfPage(pages: PdfPages, index: Int, widthPx: Int) {
    val bitmap by produceState(if (pages.drawsInstantly) pages.render(index, widthPx) else null, pages, index, widthPx) {
        if (value == null) value = withContext(Dispatchers.IO) { pages.render(index, widthPx) }
    }
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f / pages.aspect(index).coerceIn(0.2f, 5f))
            .clip(shape)
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), shape),
    ) {
        bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxSize()) }
    }
}
