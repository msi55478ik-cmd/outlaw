package com.jarves.mh.ui.agents

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentFace
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.FaceExpression
import com.jarves.mh.outlaw.agents.FaceShape
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 0.1.4 review sheet (Grok Bot flat style): the REAL drawing code (drawMascot, drawFlatAvatar) at 3× — every mascot at 64 dp light and dark,
 * at 24 dp, and every mood at 110 dp. Off unless MASCOT014=1 (PNGs go to build/outputs/mascots014).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MascotFamily014SheetTest {
    private val density = 3f
    private val faces = listOf(
        AgentFace(FaceShape.CLOUD, FaceExpression.HAPPY, AgentHue.EMERALD),
        AgentFace(FaceShape.HEART, FaceExpression.WINK, AgentHue.PINK),
    )

    private fun strip(name: String, dp: Float, dark: Boolean, moods: List<MascotMood>, kinds: List<AgentMascot>, withFaces: Boolean, rtl: Boolean = false) {
        val cell = (dp * density).toInt()
        val pad = (12 * density).toInt()
        val n = kinds.size * moods.size + (if (withFaces) faces.size * moods.size else 0)
        val w = n * (cell + pad) + pad
        val h = cell + 2 * pad
        val img = ImageBitmap(w, h)
        val canvas = Canvas(img)
        canvas.nativeCanvas.drawColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt())
        var i = 0
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
            kinds.forEach { k ->
                moods.forEach { m ->
                    val pose = MascotBrain(k, 1).tick(1_000L, m, reduced = true, blinkWhenReduced = false)
                    translate(left = (pad + i * (cell + pad)).toFloat(), top = pad.toFloat()) {
                        val sz = Size(cell.toFloat(), cell.toFloat())
                        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, drawContext.canvas, sz) { drawMascot(k, pose, dark, mood = m, rtl = rtl) }
                    }
                    i++
                }
            }
            if (withFaces) faces.forEach { face ->
                moods.forEach { m ->
                    val state = AgentMotion.State.entries.first { AgentMotion.moodFor(it) == m }
                    val shown = face.copy(expression = AgentMotion.expressionFor(state, face.expression))
                    translate(left = (pad + i * (cell + pad)).toFloat(), top = pad.toFloat()) {
                        val sz = Size(cell.toFloat(), cell.toFloat())
                        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, drawContext.canvas, sz) { drawFlatAvatar(shown, dark, rtl = rtl, mood = m) }
                    }
                    i++
                }
            }
        }
        val out = File("build/outputs/mascots014").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { img.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun sheet() {
        assumeTrue(System.getenv("MASCOT014") == "1")
        val all = AgentMascot.entries
        val four = listOf(MascotMood.IDLE, MascotMood.WORKING, MascotMood.DONE, MascotMood.NEEDS_YOU)
        strip("light64", 64f, false, listOf(MascotMood.IDLE), all, true)
        strip("dark64", 64f, true, listOf(MascotMood.IDLE), all, true)
        strip("light24", 24f, false, listOf(MascotMood.IDLE), all, true)
        strip("states110", 110f, false, four, listOf(AgentMascot.JULES), false)
        strip("states64dark", 64f, true, four, listOf(AgentMascot.OPAL, AgentMascot.STITCH), true)
        strip("states64light", 64f, false, four, listOf(AgentMascot.MARINER, AgentMascot.ASTRA, AgentMascot.WHISK), false)
        strip("rtl64", 64f, false, listOf(MascotMood.IDLE, MascotMood.WORKING), listOf(AgentMascot.JULES, AgentMascot.MARINER), true, rtl = true)
        strip("light44", 44f, false, listOf(MascotMood.IDLE), all, true)
        strip("states44", 44f, false, four, listOf(AgentMascot.JULES, AgentMascot.ASTRA), true)
        strip("states24", 24f, false, four, listOf(AgentMascot.MARINER, AgentMascot.WHISK), true)
        strip("dark24", 24f, true, listOf(MascotMood.IDLE), all, true)
    }
}
