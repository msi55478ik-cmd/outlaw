package com.jarves.mh.ui.agents

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * OUTLAW 0.2.0 animations video (outlaw-0.2.0-animations.mp4): the REAL [MascotBrain], [MascotArrival] and [drawMascot]
 * on a fake 30 fps clock, light on the left and dark on the right, one captioned 2.4 s segment per animation (AN1–AN8).
 * Off unless OUTLAW_ANIM020=1; frames go to build/outputs/anim020 (ffmpeg makes the mp4).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MascotAnim020FramesTest {
    private val w = 1280
    private val h = 720
    private val fps = 30
    private val segMs = 2_400L
    private val captions = listOf(
        "Les yeux changent de forme d’un état à l’autre",
        "Fini : un saut écrasé puis étiré",
        "Trois clignements : simple, double, lent",
        "Les yeux suivent le doigt",
        "Toucher : il s’écrase, rebondit, yeux contents",
        "Changer d’agent : un tour sur lui-même",
        "Les yeux suivent le texte que tu tapes",
        "Un nouvel agent arrive",
    )

    @Test fun frames() {
        assumeTrue(System.getenv("OUTLAW_ANIM020") == "1")
        val out = File("build/outputs/anim020").apply { deleteRecursively(); mkdirs() }
        val img = ImageBitmap(w, h)
        val canvas = Canvas(img)
        val scope = CanvasDrawScope()
        val t0 = 1_000_000L
        val total = (captions.size * segMs * fps / 1000L).toInt()
        // One brain set per half and per segment, the same seeds on both sides (the two halves move alike).
        val brains = HashMap<String, MascotBrain>()
        val gazes = HashMap<String, MascotGaze>()
        fun brain(key: String, kind: AgentMascot) = brains.getOrPut(key) { MascotBrain(kind, 11) }
        fun gaze(key: String) = gazes.getOrPut(key) { MascotGaze() }
        for (f in 0 until total) {
            val ms = f * 1000L / fps
            val seg = (ms / segMs).toInt()
            val ts = ms - seg * segMs
            val now = t0 + ms
            val c = canvas.nativeCanvas
            for (dark in listOf(false, true)) {
                val x0 = if (dark) w / 2f else 0f
                val half = w / 2f
                val bg = if (dark) 0xFF0A0A0C.toInt() else 0xFFFAF9F6.toInt()
                val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111113.toInt()
                val sub = if (dark) 0xFF8E8E93.toInt() else 0xFF6E6E73.toInt()
                c.save(); c.clipRect(x0, 0f, x0 + half, h.toFloat()); c.drawColor(bg)
                val cap = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 28f; color = ink; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
                val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; color = sub; textAlign = Paint.Align.CENTER }
                c.drawText(captions[seg], x0 + half / 2f, 70f, cap)
                c.drawText("AN" + (seg + 1) + if (dark) " · sombre" else " · clair", x0 + half / 2f, 104f, small)
                val key = "$seg-$dark"
                val cell = 240f
                val center = Offset(x0 + half / 2f, 330f)
                fun drawAt(kind: AgentMascot, pose: MascotPose, mood: MascotMood, at: Offset = center, size: Float = cell, sx: Float = 1f, sy: Float = 1f) {
                    scope.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
                        scale(sx, sy, pivot = at) {
                            inset(at.x - size / 2f, at.y - size / 2f, w - at.x - size / 2f, h - at.y - size / 2f) { drawMascot(kind, pose, dark, mood = mood) }
                        }
                    }
                }
                when (seg) {
                    0 -> {
                        val moods = listOf(MascotMood.IDLE, MascotMood.WORKING, MascotMood.NEEDS_YOU, MascotMood.DONE)
                        val m = moods[((ts / 600L).toInt()).coerceAtMost(3)]
                        drawAt(AgentMascot.JULES, brain(key, AgentMascot.JULES).tick(now, m, false), m)
                        c.drawText(c.context(m), center.x, 520f, small)
                    }
                    1 -> {
                        val m = if (ts in 300L..1_350L || ts >= 1_500L) MascotMood.DONE else MascotMood.IDLE
                        drawAt(AgentMascot.STITCH, brain(key, AgentMascot.STITCH).tick(now, m, false), m)
                    }
                    2 -> {
                        val kinds = listOf(AgentMascot.JULES to MascotBrain.BlinkKind.SINGLE, AgentMascot.OPAL to MascotBrain.BlinkKind.DOUBLE, AgentMascot.MARINER to MascotBrain.BlinkKind.SLOW)
                        val labels = listOf("simple", "double", "lent")
                        kinds.forEachIndexed { i, (k, b) ->
                            val at = Offset(x0 + half * (i + 1) / 4f, 330f)
                            val since = ((ts - 500L) % 1_100L).toFloat().let { if (ts < 500L) -1f else it }
                            drawAt(k, MascotPose(eyeOpen = 1f - MascotBrain.blinkAmountOf(since, b)), MascotMood.IDLE, at, 140f)
                            c.drawText(labels[i], at.x, 450f, small)
                        }
                    }
                    3 -> {
                        val g = gaze(key)
                        val a = ts / 2_000f * 2f * PI.toFloat()
                        val p = Offset(center.x + cos(a) * 220f, center.y + sin(a) * 150f)
                        g.pointer = p; g.pressed = true
                        drawAt(AgentMascot.ASTRA, brain(key, AgentMascot.ASTRA).tick(now, MascotMood.IDLE, false, g, center, cell), MascotMood.IDLE)
                        finger(c, p, false)
                    }
                    4 -> {
                        val b = brain(key, AgentMascot.OPAL)
                        if (ts == 400L || ts == 1_400L) b.tap(now)
                        drawAt(AgentMascot.OPAL, b.tick(now, MascotMood.IDLE, false), MascotMood.IDLE)
                        if (ts in 300L..600L || ts in 1_300L..1_600L) finger(c, Offset(center.x, center.y - 20f), true)
                    }
                    5, 7 -> {
                        val order = if (seg == 5) listOf(AgentMascot.JULES, AgentMascot.MARINER, AgentMascot.WHISK) else listOf(null, AgentMascot.WHISK)
                        val slot = if (seg == 5) (ts / 800L).toInt().coerceAtMost(2) else if (ts < 500L) 0 else 1
                        val since = if (seg == 5) (ts - slot * 800L).toFloat().let { if (slot == 0) -1f else it } else (ts - 500L).toFloat()
                        val k = order[slot]
                        if (k == null) c.drawText("…", center.x, center.y, cap)
                        else {
                            val spin = MascotArrival.spin(since) * PI.toFloat() / 180f
                            val sc = MascotArrival.scale(since)
                            // graphicsLayer's rotationY seen from the front: the width follows cos of the turn.
                            drawAt(k, brain("$key-$k", k).tick(now, MascotMood.IDLE, false), MascotMood.IDLE, sx = sc * abs(cos(spin)).coerceAtLeast(0.02f), sy = sc)
                            c.drawText(k.displayName, center.x, 520f, cap)
                        }
                    }
                    6 -> {
                        val g = gaze(key)
                        val text = "Trouve-moi un vol pour vendredi"
                        val n = ((ts - 300L).coerceAtLeast(0L) / 55L).toInt().coerceAtMost(text.length)
                        val fieldTop = 560f
                        val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0xFF1C1C1E.toInt() else 0xFFEDEDF0.toInt() }
                        c.drawRoundRect(x0 + 40f, fieldTop, x0 + half - 40f, fieldTop + 64f, 32f, 32f, fp)
                        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; color = ink }
                        val typedText = text.take(n)
                        c.drawText(typedText.ifEmpty { "Message" }, x0 + 70f, fieldTop + 41f, if (n == 0) small.apply { textAlign = Paint.Align.LEFT } else tp)
                        val caretX = x0 + 70f + tp.measureText(typedText)
                        if (n > 0) g.glance(Offset(caretX, fieldTop + 32f))
                        drawAt(AgentMascot.JULES, brain(key, AgentMascot.JULES).tick(now, MascotMood.IDLE, false, g, Offset(center.x, 300f), cell), MascotMood.IDLE, at = Offset(center.x, 300f))
                    }
                }
                c.restore()
            }
            File(out, "f%04d.png".format(f)).outputStream().use { img.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun android.graphics.Canvas.context(m: MascotMood): String = when (m) {
        MascotMood.IDLE -> "au repos"
        MascotMood.WORKING -> "au travail"
        MascotMood.NEEDS_YOU -> "t’attend"
        MascotMood.DONE -> "fini"
        else -> ""
    }

    private fun finger(c: android.graphics.Canvas, p: Offset, pressed: Boolean) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5510B981; style = Paint.Style.FILL }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC10B981.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
        val r = if (pressed) 30f else 22f
        c.drawCircle(p.x, p.y, r, fill); c.drawCircle(p.x, p.y, r, ring)
    }
}
