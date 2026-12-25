package com.jarves.mh.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.4 polish (the group header in f22_v024_group_room showed the first face with its eyes covered): in a group's
 * facepile the LEADING member is whole, the next ones tuck behind it (Slack, Buzz, iMessage groups) — its circle reads
 * pixel for pixel as the same face drawn alone.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V024FacepileTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun a(id: String, m: AgentMascot) = PersonalAgent(id = id, name = m.name, role = "", mascot = m.name, createdAt = id.toLong())

    @Test fun theLeadingFaceIsWhole() {
        val members = mutableStateOf(listOf(a("1", AgentMascot.JULES)))
        compose.setContent { ScreenshotFrame(false) { Box(Modifier.padding(8.dp)) { GroupAvatars(members.value, 40.dp) } } }
        compose.waitForIdle()
        fun shot(n: String) = File("build/tmp/v024-facepile/$n.png").also {
            compose.onRoot().captureRoboImage(it.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        }.let { BitmapFactory.decodeFile(it.path) }
        val alone = shot("alone")
        members.value = listOf(a("1", AgentMascot.JULES), a("2", AgentMascot.ASTRA), a("3", AgentMascot.OPAL))
        compose.waitForIdle()
        val pile = shot("pile")
        // The leading circle: 8 dp in, 40 dp wide (xhdpi = 2 px per dp); its inner 36 dp, away from the antialiased edge.
        var differ = 0; var total = 0
        for (x in 20 until 92) for (y in 20 until 92) { total++; if (alone.getPixel(x, y) != pile.getPixel(x, y)) differ++ }
        assertTrue("leading face covered: $differ of $total px differ", differ * 100 < total)
    }
}
