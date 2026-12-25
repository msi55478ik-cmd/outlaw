package com.jarves.mh.ui.obsidian

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Outlaw 0.1.1 D (Guest 2026-10-31): the agent read his screenshots (read_file / view_file) and the chat drew them under
 * its answer as if the agent had sent them. Media the agent only READ this turn, and the person's own attachments
 * (`.outlaw/attachments/`), are never drawn as the agent's; what it wrote or made still is.
 */
@RunWith(RobolectricTestRunner::class)
class Outlaw011ReadImagesNotShownTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var project: File

    @Before fun files() {
        project = tmp.newFolder("demo")
        listOf("ecrans/a.png", "ecrans/b.png", "chien.png", ".outlaw/attachments/c1/photo.png").forEachIndexed { i, p ->
            File(project, p).apply { parentFile?.mkdirs() }.writeBytes(ByteArray(2_000 + i * 97) { j -> ((j * (i + 3)) % 251).toByte() })
        }
    }

    private val bridge: (String) -> File? = { g -> if (g.startsWith("/workspace/demo/")) File(project, g.removePrefix("/workspace/demo/")).takeIf { it.isFile } else null }
    private fun step(tool: String, detail: String) =
        ActivityItem(tool, detail, kind = ActivityKind.TOOL, tool = tool, durationMillis = 900L)

    @Test fun imagesTheAgentOnlyReadAreNotItsMedia() {
        val answer = ChatMessage(
            fromUser = false,
            text = "J’ai regardé tes écrans.\n\n![a](/workspace/demo/ecrans/a.png)\n\nEt aussi /workspace/demo/ecrans/b.png. " +
                "Ta photo : /workspace/demo/.outlaw/attachments/c1/photo.png",
            workItems = listOf(
                step("view_file", """{"AbsolutePath":"/workspace/demo/ecrans/a.png"}"""),
                step("view_file", """{"AbsolutePath":"/workspace/demo/ecrans/b.png"}"""),
            ),
        )
        val turn = listOf(ChatMessage(fromUser = true, text = "Regarde mes écrans"), answer)
        val plan = TurnMediaRegistry.plan(turn, emptySet(), TurnMediaRegistry.fileKeys(bridge, project))
        assertEquals("nothing under the answer", emptyList<String>(), plan[answer.id].strip)
        assertTrue("the inline image of a file it only read is not drawn", 0 in plan[answer.id].skipInline)
    }

    @Test fun whatTheAgentWroteStillShows() {
        val answer = ChatMessage(
            fromUser = false,
            text = "Voici le chien : /workspace/demo/chien.png",
            workItems = listOf(
                step("view_file", """{"AbsolutePath":"/workspace/demo/chien.png"}"""),
                step("write_to_file", """{"TargetFile":"/workspace/demo/chien.png"}"""),
            ),
        )
        val turn = listOf(ChatMessage(fromUser = true, text = "Fais un chien"), answer)
        val plan = TurnMediaRegistry.plan(turn, emptySet(), TurnMediaRegistry.fileKeys(bridge, project))
        assertEquals(listOf("/workspace/demo/chien.png"), plan[answer.id].strip)
    }
}
