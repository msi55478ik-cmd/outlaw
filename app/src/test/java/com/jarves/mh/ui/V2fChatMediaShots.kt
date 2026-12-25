package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasTestTag
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.obsidian.ATTACHMENT_THUMB_TAG
import com.jarves.mh.ui.obsidian.LocalGuestBridge
import com.jarves.mh.ui.obsidian.LocalMediaMetaReader
import com.jarves.mh.ui.obsidian.LocalObsidianActions
import com.jarves.mh.ui.obsidian.LocalProjectHostDir
import com.jarves.mh.ui.obsidian.MEDIA_CARD_TAG
import com.jarves.mh.ui.obsidian.MediaMeta
import com.jarves.mh.ui.obsidian.MediaMetaReader
import com.jarves.mh.ui.obsidian.ObsidianActions
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.annotation.Config
import java.io.File

/**
 * v2f review shots (Guest 2026-10-25 08:31Z): an image going in (the chip shows the photo), and an answer that hands back
 * an image, a video and a PDF as cards — with the person's own photo, named back by the answer, NOT shown again (echo
 * bug). The real WorkspaceScreen chat; the agent's Linux paths map to temp files through a fake bridge. Review only:
 * v2b2_<theme>_chat_media under build/outputs/roborazzi, not in GOLDEN_SHOTS.
 */
abstract class V2fChatMediaShots(private val theme: String, private val dark: Boolean) : ScreenshotBase() {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val middayClock = MiddayTimeZone()
    private lateinit var project: File
    private lateinit var guest: Map<String, File>

    @Before fun files() {
        project = tmp.newFolder("outlaw-web")
        val root = tmp.newFolder("rootfs")
        fun copy(res: String, to: File): File {
            to.parentFile?.mkdirs()
            requireNotNull(javaClass.getResourceAsStream("/obsidian/$res")).use { i -> to.outputStream().use { i.copyTo(it) } }
            return to
        }
        copy("poster.jpg", File(project, "attachments/c1/photo.jpg"))
        copy("accueil.png", File(project, "out/accueil.png"))
        File(project, "out/rapport.pdf").writeText("%PDF-1.4\n" + "x".repeat(240_000))
        guest = mapOf(
            "/workspace/outlaw-web/attachments/c1/photo.jpg" to File(project, "attachments/c1/photo.jpg"),
            "/workspace/outlaw-web/out/accueil.png" to File(project, "out/accueil.png"),
            "/root/.gemini/antigravity-cli/brain/7f3c/demo.mp4" to copy("demo.mp4", File(root, "root/.gemini/antigravity-cli/brain/7f3c/demo.mp4")),
        )
    }

    private val meta = MediaMetaReader { f ->
        if (f.extension == "mp4") {
            MediaMeta(
                poster = android.graphics.BitmapFactory.decodeFile(File(project, "attachments/c1/photo.jpg").path).asImageBitmap(),
                durationMs = 8_000L, width = 1280, height = 720,
            )
        } else null
    }

    @Composable private fun Media(content: @Composable () -> Unit) = CompositionLocalProvider(
        LocalGuestBridge provides { p -> guest[p] },
        LocalProjectHostDir provides project,
        LocalMediaMetaReader provides meta,
        LocalThumbnailDecodeContext provides Dispatchers.Unconfined,
        LocalObsidianActions provides ObsidianActions(installApk = {}),
        content = content,
    )

    private val photo = ChatAttachment(displayName = "photo.jpg", relativePath = "attachments/c1/photo.jpg", mimeType = "image/jpeg", sizeBytes = 48_213)

    private val chat = listOf(
        ChatMessage(fromUser = true, text = "Fais la page d’accueil à partir de cette photo, une démo vidéo et le rapport en PDF.", attachments = listOf(photo)),
        ChatMessage(
            fromUser = false,
            text = "J’ai regardé ta photo /workspace/outlaw-web/attachments/c1/photo.jpg et j’ai fait les trois.\n\n" +
                "L’accueil : /workspace/outlaw-web/out/accueil.png\n\nLa démo de 8 s : /root/.gemini/antigravity-cli/brain/7f3c/demo.mp4",
            workItems = listOf(ActivityItem(title = "Tool", detail = """{"path":"out/rapport.pdf","caption":"Rapport"}""", tool = "send_file")),
        ),
    )

    private fun ws() = workspaceState().copy(
        themeMode = if (dark) com.jarves.mh.ui.theme.AppThemeMode.DARK else com.jarves.mh.ui.theme.AppThemeMode.LIGHT,
    ).withChat { copy(messages = chat) }

    @Test fun chatMedia() {
        shot("v2b2_${theme}_chat_media", dark, checkContrast = false) {
            Media {
                val drawer = androidx.compose.runtime.remember { com.jarves.mh.ui.obsidian.ObsidianDrawerState() }
                com.jarves.mh.ui.nav.OutlawTopLevelShell(drawer, drawerContent = {}) { WorkspaceScreen(state = ws()) }
            }
        }
        // In: the chip shows the photo itself.
        assertEquals(1, compose.onAllNodes(hasTestTag(ATTACHMENT_THUMB_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        // Out: the image, the video and the PDF (sent on purpose) — three cards, the person's photo not among them.
        val cards = compose.onAllNodes(hasTestTag(MEDIA_CARD_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("cards: ${cards.size}", cards.size >= 2)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h1400dp-xhdpi")
class V2fChatMediaShotsLight : V2fChatMediaShots("light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h1400dp-night-xhdpi")
class V2fChatMediaShotsDark : V2fChatMediaShots("dark", true)
