package com.jarves.mh.ui.agents

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.inset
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
import kotlin.math.cos
import kotlin.math.sin

/**
 * 2.0.0-beta2 review video (v2b2_mascots_anim.mp4): the REAL [MascotBrain] and [drawMascot] driven frame by frame on a
 * fake clock — a finger the eyes follow, a glance, a tap squish, moods, blinks and doubles as the brain decides them.
 * Off unless V2B2_ANIM=1 (frames go to build/outputs/v2b2_anim; ffmpeg makes the mp4).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MascotAnimFramesTest {
    @Test fun frames() {
        assumeTrue(System.getenv("V2B2_ANIM") == "1")
        val dark = System.getenv("V2B2_ANIM_DARK") == "1"
        val out = File("build/outputs/v2b2_anim/" + (if (dark) "dark" else "light")).apply { deleteRecursively(); mkdirs() }
        val w = 1280; val h = 720; val fps = 30; val seconds = 12
        val kinds = AgentMascot.entries
        val brains = kinds.mapIndexed { i, k -> MascotBrain(k, i * 7 + 3) }
        val gaze = MascotGaze()
        val cell = 180f; val gap = 22f
        val left = (w - (kinds.size * cell + (kinds.size - 1) * gap)) / 2f
        val top = 250f
        val centers = kinds.indices.map { i -> Offset(left + i * (cell + gap) + cell / 2f, top + cell / 2f) }
        val bg = if (dark) 0xFF0A0A0C.toInt() else 0xFFFAF9F6.toInt()
        val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111113.toInt()
        val sub = if (dark) 0xFF8E8E93.toInt() else 0xFF6E6E73.toInt()
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; color = ink; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 30f; color = sub; textAlign = Paint.Align.CENTER }
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 44f; color = ink; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        val finger = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5510B981; style = Paint.Style.FILL }
        val fingerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC10B981.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f }
        val t0 = 1_000_000L
        val img = ImageBitmap(w, h)
        val canvas = Canvas(img)
        val scope = CanvasDrawScope()
        for (f in 0 until fps * seconds) {
            val ms = f * 1000L / fps
            val now = t0 + ms
            val s = ms / 1000f
            // Script: 0-3 s rest (breathing, blinks); 3-6.5 s a finger circles above them; 6.5 s a glance to the bottom
            // right; 8 s tap on Astra; 9-12 s moods (working, needs you, done, error).
            val fingerAt: Offset? = if (s in 3f..6.5f) {
                val a = ((s - 3f) / 3.5f) * 2f * PI.toFloat()
                Offset(w / 2f + cos(a) * 470f, 330f + sin(a) * 210f)
            } else if (s in 7.7f..8.4f) centers[2] else null
            gaze.pointer = fingerAt
            gaze.pressed = s in 7.9f..8.2f
            if (f == (6.6f * fps).toInt()) gaze.glance(Offset(w.toFloat(), h.toFloat()))
            if (f == (8f * fps).toInt()) brains[2].tap(now)
            val c = canvas.nativeCanvas
            c.drawColor(bg)
            c.drawText("Jules · Mariner · Astra · Opal · Stitch · Whisk", w / 2f, 110f, title)
            val what = when {
                s < 3f -> "respiration, clignements (parfois doubles)"
                s < 6.5f -> "les yeux suivent le doigt"
                s < 7.7f -> "coup d’œil vers un nouveau message"
                s < 9f -> "toucher : Astra s’écrase et rebondit"
                else -> "humeurs : au travail, a besoin de toi, terminé, erreur"
            }
            c.drawText(what, w / 2f, 165f, caption)
            scope.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
                kinds.forEachIndexed { i, k ->
                    val mood = if (s < 9f) MascotMood.IDLE else when (i) {
                        0 -> MascotMood.WORKING
                        1 -> MascotMood.NEEDS_YOU
                        2 -> MascotMood.DONE
                        3 -> MascotMood.ERROR
                        4 -> MascotMood.WORKING
                        else -> MascotMood.IDLE
                    }
                    val pose = brains[i].tick(now, mood, reduced = false, gaze = gaze, center = centers[i], sizePx = cell)
                    val x = centers[i].x - cell / 2f
                    inset(x, top, w - x - cell, h - top - cell) { drawMascot(k, pose, dark, mood = mood) }
                }
            }
            kinds.forEachIndexed { i, k -> c.drawText(k.displayName, centers[i].x, top + cell + 46f, label) }
            fingerAt?.let { p ->
                c.drawCircle(p.x, p.y, if (gaze.pressed) 30f else 22f, finger)
                c.drawCircle(p.x, p.y, if (gaze.pressed) 30f else 22f, fingerRing)
            }
            File(out, "f%04d.png".format(f)).outputStream().use { img.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
