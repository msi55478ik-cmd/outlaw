package com.jarves.mh.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.agents.AgentFace
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.FaceExpression
import com.jarves.mh.outlaw.agents.FaceShape
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.agents.AgentMotion
import com.jarves.mh.ui.agents.AgentRise
import com.jarves.mh.ui.motion.LocalReducedMotion
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 2.2 B1 animations (Guest 11:11Z): under reduced motion the agent chat header is still (no float, no blink, no hop) —
 * frames a second apart are pixel-identical; with motion on, the working mascot moves. Also writes the frame strips the
 * montage shows (mascot states, a bubble's entrance) under build/outputs/f22_frames.
 */
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class AgentMotionFramesTest : ScreenshotBase() {
    private val todd = PersonalAgent(id = "a5", name = "Todd", role = "Agenda", face = AgentFace(FaceShape.CLOUD, FaceExpression.HAPPY, AgentHue.EMERALD).encode())
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)

    private fun frame(name: String): Bitmap {
        val f = File("build/outputs/f22_frames/$name.png")
        f.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(f.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        return requireNotNull(BitmapFactory.decodeFile(f.path)) { "no frame $name" }
    }

    private fun header(agent: PersonalAgent, reduced: Boolean, running: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    AgentChatHeader(agent, running = running, verb = ChatPolish.Verb.CHECKS, onBack = {}, backLabel = "Retour", onName = {})
                }
            }
        }
        compose.mainClock.advanceTimeBy(32)
    }

    private fun avatar(name: String): Bitmap {
        val f = File("build/outputs/f22_frames/$name.png")
        f.parentFile?.mkdirs()
        compose.onNodeWithTag(AGENT_HEADER_AVATAR_TAG, useUnmergedTree = true).captureRoboImage(f.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        return requireNotNull(BitmapFactory.decodeFile(f.path)) { "no avatar frame $name" }
    }

    // One setContent per test (Compose test rule): one agent per test.
    // The avatar is sampled every 60 ms for 7.2 s: a blink (shut in 70 ms, open in 110 ms) can't fall between two samples,
    // so a blink at a random moment fails every run, not only when a sparse frame happens to land on it.
    private fun assertStill(agent: PersonalAgent) {
        header(agent, reduced = true)
        val a = frame("still_${agent.name}_0")
        val face = avatar("still_${agent.name}_face_0")
        var t = 0L
        while (t < 7_200L) {
            compose.mainClock.advanceTimeBy(60)
            t += 60
            assertTrue("${agent.name}: avatar still at $t ms (no blink)", face.sameAs(avatar("still_${agent.name}_face")))
            if (t == 1_200L) assertTrue("${agent.name}: still at 1.2 s", a.sameAs(frame("still_${agent.name}_1200")))
        }
        assertTrue("${agent.name}: still at 7.2 s (no blink)", a.sameAs(frame("still_${agent.name}_7200")))
    }

    @Test fun reducedMotion_flatHeaderIsStill() = assertStill(todd)

    @Test fun reducedMotion_mascotHeaderIsStill() = assertStill(jules)

    @Test fun withMotion_theWorkingMascotFloats() {
        header(todd, reduced = false)
        val a = frame("float_0")
        compose.mainClock.advanceTimeBy(AgentMotion.FLOAT_PERIOD_MS / 2L)
        val b = frame("float_half")
        assertFalse("the working mascot moved", a.sameAs(b))
    }

    /** The montage strips: each state's face (still frames) and a new agent bubble's entrance (0 → 180 ms). */
    @Test fun writeFrameStrips() {
        compose.mainClock.autoAdvance = false
        val stateHolder = androidx.compose.runtime.mutableStateOf(AgentMotion.State.IDLE)
        val rising = androidx.compose.runtime.mutableStateOf(false)
        val seen = HashSet<String>()
        compose.setContent {
            if (!rising.value) ScreenshotFrame(true) {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    androidx.compose.foundation.layout.Row(Modifier.padding(16.dp)) {
                        com.jarves.mh.ui.myagents.AgentAvatar(todd, 96.dp, state = stateHolder.value)
                        com.jarves.mh.ui.myagents.AgentAvatar(jules, 96.dp, state = stateHolder.value)
                    }
                }
            } else ScreenshotFrame(true) {
                Box(Modifier.padding(16.dp).then(AgentRise.modifier("m1", seen)).clip(RoundedCornerShape(18.dp)).background(com.jarves.mh.ui.obsidian.ObsidianFinesse.agentBubbleFill())) {
                    Text("Deux créneaux libres jeudi, je bloque lequel ?", Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }
        AgentMotion.State.entries.forEach { s ->
            stateHolder.value = s
            compose.mainClock.advanceTimeBy(400)
            frame("state_${s.name.lowercase()}")
        }
        rising.value = true
        listOf(0L, 45L, 45L, 45L, 45L).forEachIndexed { i, step ->
            compose.mainClock.advanceTimeBy(step)
            frame("rise_${i * 45}")
        }
    }

    /** The animation the root's GIF shows (motion on): 6 s at work (float, a blink), then done (hop, face, a bubble rises). */
    @Test fun animFrames() {
        compose.mainClock.autoAdvance = false
        val running = androidx.compose.runtime.mutableStateOf(true)
        val bubble = androidx.compose.runtime.mutableStateOf(false)
        val seen = HashSet<String>()
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(LocalReducedMotion provides false) {
                    androidx.compose.foundation.layout.Column {
                        AgentChatHeader(todd, running = running.value, verb = ChatPolish.Verb.CHECKS, onBack = {}, backLabel = "Retour", onName = {})
                        if (bubble.value) Box(Modifier.padding(16.dp).then(AgentRise.modifier("m1", seen)).clip(RoundedCornerShape(18.dp)).background(com.jarves.mh.ui.obsidian.ObsidianFinesse.agentBubbleFill())) {
                            Text("Deux créneaux libres jeudi, je bloque lequel ?", Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                }
            }
        }
        var i = 0
        fun snap() { frame("anim/%03d".format(i++)) }
        repeat(75) { compose.mainClock.advanceTimeBy(80); snap() }
        running.value = false
        bubble.value = true
        repeat(30) { compose.mainClock.advanceTimeBy(40); snap() }
        repeat(10) { compose.mainClock.advanceTimeBy(120); snap() }
    }
}
