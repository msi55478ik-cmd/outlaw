package com.jarves.mh.ui.v021.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.math.max
import kotlin.math.min

/**
 * n°23: « Commenter » an area of an image the agent showed. The person frames the area with one finger, writes a short
 * note, and « Ajouter à la saisie » puts « Sur la capture accueil.png, zone en haut à gauche : … » in the composer —
 * nothing is sent and the agent is not stopped.
 */
object CommentZones {
    enum class Zone { TOP_LEFT, TOP_CENTER, TOP_RIGHT, MIDDLE_LEFT, CENTER, MIDDLE_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT, WHOLE }

    /** A framed area covering at least this share of the image is « the whole image ». */
    const val WHOLE_SHARE = 0.6f

    /** Smaller than this (in either direction, as a share of the image) is a tap, not a frame. */
    const val MIN_SIDE = 0.03f

    /** Where [r] (0..1 on both axes, the image's own left/top — an image is never mirrored) sits, on a 3 × 3 grid. */
    fun zone(r: Rect): Zone {
        if (r.width * r.height >= WHOLE_SHARE) return Zone.WHOLE
        val col = third(r.center.x)
        val row = third(r.center.y)
        return Zone.entries[row * 3 + col]
    }

    private fun third(v: Float): Int = when { v < 1f / 3f -> 0; v < 2f / 3f -> 1; else -> 2 }

    /** Where an image of [imageW] × [imageH] is drawn, fitted and centred, in a [boxW] × [boxH] box. */
    fun fitted(imageW: Int, imageH: Int, boxW: Float, boxH: Float): Rect {
        if (imageW <= 0 || imageH <= 0 || boxW <= 0f || boxH <= 0f) return Rect(0f, 0f, boxW, boxH)
        val s = min(boxW / imageW, boxH / imageH)
        val w = imageW * s
        val h = imageH * s
        return Rect((boxW - w) / 2, (boxH - h) / 2, (boxW + w) / 2, (boxH + h) / 2)
    }

    /** The frame dragged from [a] to [b] on screen, as 0..1 of the drawn [image]; null for a tap or outside the image. */
    fun normalize(a: Offset, b: Offset, image: Rect): Rect? {
        if (image.width <= 0f || image.height <= 0f) return null
        fun nx(x: Float) = ((x - image.left) / image.width).coerceIn(0f, 1f)
        fun ny(y: Float) = ((y - image.top) / image.height).coerceIn(0f, 1f)
        val r = Rect(min(nx(a.x), nx(b.x)), min(ny(a.y), ny(b.y)), max(nx(a.x), nx(b.x)), max(ny(a.y), ny(b.y)))
        return if (r.width < MIN_SIDE || r.height < MIN_SIDE) null else r
    }
}

@Composable
fun zoneLabel(zone: CommentZones.Zone): String = stringResource(
    when (zone) {
        CommentZones.Zone.TOP_LEFT -> R.string.v021v_zone_tl
        CommentZones.Zone.TOP_CENTER -> R.string.v021v_zone_tc
        CommentZones.Zone.TOP_RIGHT -> R.string.v021v_zone_tr
        CommentZones.Zone.MIDDLE_LEFT -> R.string.v021v_zone_ml
        CommentZones.Zone.CENTER -> R.string.v021v_zone_c
        CommentZones.Zone.MIDDLE_RIGHT -> R.string.v021v_zone_mr
        CommentZones.Zone.BOTTOM_LEFT -> R.string.v021v_zone_bl
        CommentZones.Zone.BOTTOM_CENTER -> R.string.v021v_zone_bc
        CommentZones.Zone.BOTTOM_RIGHT -> R.string.v021v_zone_br
        CommentZones.Zone.WHOLE -> R.string.v021v_zone_tl // never read: the whole image has its own sentence
    },
)

/** The sentence that goes in the composer. */
@Composable
fun imageQuote(name: String, zone: CommentZones.Zone, note: String): String {
    val n = note.trim()
    val label = zoneLabel(zone)
    return when {
        zone == CommentZones.Zone.WHOLE && name.isBlank() -> stringResource(R.string.v021v_quote_whole, n)
        zone == CommentZones.Zone.WHOLE -> stringResource(R.string.v021v_quote_whole_named, name, n)
        name.isBlank() -> stringResource(R.string.v021v_quote_image, label, n)
        else -> stringResource(R.string.v021v_quote_image_named, name, label, n)
    }
}

const val V021V_COMMENT_TAG = "v021v_comment"
const val V021V_COMMENT_ADD_TAG = "v021v_comment_add"

/**
 * The comment mode, over black like the lightbox: a hint until a frame is drawn, the frame in emerald with the rest of
 * the image dimmed, then a panel at the foot with the note and « Annuler » / « Ajouter à la saisie » (emerald).
 * [initialFrame] / [initialNote] put the screen in a given state (tests).
 */
@Composable
fun ImageCommentScreen(
    bitmap: ImageBitmap,
    name: String,
    onCancel: () -> Unit,
    onAdd: (String) -> Unit,
    initialFrame: Rect? = null,
    initialNote: String = "",
) {
    val c = OutlawTheme.colors
    var frame by remember { mutableStateOf(initialFrame) }
    var note by remember { mutableStateOf(initialNote) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragNow by remember { mutableStateOf<Offset?>(null) }
    val zone = frame?.let { CommentZones.zone(it) }
    val quote = zone?.let { imageQuote(name, it, note) }
    Column(Modifier.fillMaxSize().background(Color.Black).testTag(V021V_COMMENT_TAG)) {
        ViewerTopBar(title = stringResource(R.string.v021v_comment), onClose = onCancel, onDark = true)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            val density = LocalDensity.current
            val boxW = with(density) { maxWidth.toPx() }
            val boxH = with(density) { maxHeight.toPx() }
            val drawn = remember(bitmap, boxW, boxH) { CommentZones.fitted(bitmap.width, bitmap.height, boxW, boxH) }
            Image(bitmap, contentDescription = name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(drawn) {
                        detectDragGestures(
                            onDragStart = { p -> dragStart = p; dragNow = p },
                            onDrag = { change, _ -> dragNow = change.position; change.consume() },
                            onDragEnd = {
                                val a = dragStart; val b = dragNow
                                if (a != null && b != null) CommentZones.normalize(a, b, drawn)?.let { frame = it }
                                dragStart = null; dragNow = null
                            },
                            onDragCancel = { dragStart = null; dragNow = null },
                        )
                    },
            ) {
                val live = dragStart?.let { a -> dragNow?.let { b -> Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)) } }
                val shown = live ?: frame?.let { f -> Rect(drawn.left + f.left * drawn.width, drawn.top + f.top * drawn.height, drawn.left + f.right * drawn.width, drawn.top + f.bottom * drawn.height) }
                if (shown != null) {
                    val dim = Color.Black.copy(alpha = 0.5f)
                    drawRect(dim, Offset(drawn.left, drawn.top), Size(drawn.width, (shown.top - drawn.top).coerceAtLeast(0f)))
                    drawRect(dim, Offset(drawn.left, shown.bottom), Size(drawn.width, (drawn.bottom - shown.bottom).coerceAtLeast(0f)))
                    drawRect(dim, Offset(drawn.left, shown.top), Size((shown.left - drawn.left).coerceAtLeast(0f), shown.height))
                    drawRect(dim, Offset(shown.right, shown.top), Size((drawn.right - shown.right).coerceAtLeast(0f), shown.height))
                    drawRoundRect(c.accent, shown.topLeft, shown.size, CornerRadius(6.dp.toPx()), style = Stroke(2.5.dp.toPx()))
                }
            }
            if (frame == null && dragStart == null) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) { Text(stringResource(R.string.v021v_comment_hint), style = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.W500), color = Color.White) }
            }
        }
        if (zone != null && quote != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(c.surfaceRaised)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text((if (zone == CommentZones.Zone.WHOLE) "" else zoneLabel(zone)).replaceFirstChar { it.uppercase() }.ifEmpty { name }, style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp), color = c.textSecondary, maxLines = 1)
                Spacer(Modifier.height(8.dp))
                val placeholder = stringResource(R.string.v021v_comment_note_hint)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.surface)
                        .border(1.dp, c.border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (note.isEmpty()) Text(placeholder, style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp), color = c.textTertiary)
                    BasicTextField(
                        value = note,
                        onValueChange = { note = it.take(400) },
                        textStyle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, color = c.textPrimary),
                        cursorBrush = SolidColor(c.accent),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(role = Role.Button, onClick = { frame = null; note = "" })
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.v021v_comment_cancel), style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.W500), color = c.textSecondary) }
                    val ready = note.isNotBlank()
                    Row(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (ready) c.accent else c.surface)
                            .then(if (ready) Modifier else Modifier.border(1.dp, c.border, RoundedCornerShape(50)))
                            .clickable(enabled = ready, role = Role.Button, onClick = { onAdd(quote) })
                            .padding(horizontal = 18.dp)
                            .testTag(V021V_COMMENT_ADD_TAG),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.v021v_comment_add), style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.W600), color = if (ready) c.onAccent else c.textDisabled)
                    }
                }
            }
        }
    }
}
