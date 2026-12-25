package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.obsidian.LIGHTBOX_TAG
import com.jarves.mh.ui.obsidian.LocalGuestBridge
import com.jarves.mh.ui.obsidian.LocalMediaMetaReader
import com.jarves.mh.ui.obsidian.LocalObsidianActions
import com.jarves.mh.ui.obsidian.MediaCard
import com.jarves.mh.ui.obsidian.MediaMeta
import com.jarves.mh.ui.obsidian.MediaMetaReader
import com.jarves.mh.ui.obsidian.ObsidianActions
import com.jarves.mh.ui.obsidian.ApkReadyCard
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.annotation.Config
import java.io.File

/**
 * OBSIDIAN media bridge, real Compose (AUDIT v3 §2.3): what the agent made, shown in the chat. The agent names Linux
 * paths (/workspace/…, /root/.gemini/antigravity-cli/brain/…); a fake bridge maps them to files in a temp folder,
 * exactly as [com.jarves.mh.ui.obsidian.ProotBridge.hostFile] maps them into the PRoot rootfs on the phone. Robolectric
 * has no video codec, so the poster frame and duration come from a [MediaMetaReader] fed with the clip's own poster.
 */
abstract class ObsidianMediaShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var guest: Map<String, File>
    private fun n(name: String) = "${prefix}_obs_media_$name"

    @Before fun files() {
        val root = tmp.newFolder("rootfs")
        fun res(name: String, guestPath: String): Pair<String, File> {
            val f = File(root, guestPath.removePrefix("/")).apply { parentFile?.mkdirs() }
            requireNotNull(javaClass.getResourceAsStream("/obsidian/$name")).use { i -> f.outputStream().use { i.copyTo(it) } }
            return guestPath to f
        }
        guest = mapOf(
            res("accueil.png", "/workspace/outlaw-web/out/accueil.png"),
            res("demo.mp4", "/root/.gemini/antigravity-cli/brain/7f3c/demo.mp4"),
            res("voix.m4a", "/workspace/outlaw-web/out/voix-off.m4a"),
            res("poster.jpg", "/workspace/outlaw-web/out/poster.jpg"),
        ).also { m ->
            File(root, "workspace/outlaw-web/out/index.html").writeText("<h1>outlaw-web</h1>")
        } + ("/workspace/outlaw-web/out/index.html" to File(root, "workspace/outlaw-web/out/index.html"))
    }

    private val meta = MediaMetaReader { f ->
        when (f.extension) {
            "mp4" -> MediaMeta(
                poster = android.graphics.BitmapFactory.decodeFile(guest.getValue("/workspace/outlaw-web/out/poster.jpg").path).asImageBitmap(),
                durationMs = 8_000L, width = 1280, height = 720,
            )
            "m4a" -> MediaMeta(null, 84_000L, 0, 0)
            else -> null
        }
    }

    @Composable private fun Media(content: @Composable () -> Unit) = CompositionLocalProvider(
        LocalGuestBridge provides { p -> guest[p] },
        LocalMediaMetaReader provides meta,
        LocalThumbnailDecodeContext provides Dispatchers.Unconfined,
        LocalObsidianActions provides ObsidianActions(installApk = {}),
        com.jarves.mh.ui.obsidian.LocalComposerMedia provides com.jarves.mh.ui.obsidian.ComposerMediaActions(annotateScreenshot = {}, screenVideo = {}),
        content = content,
    )

    private fun t(fr: String, en: String) = if (prefix.startsWith("en")) en else fr

    @Composable private fun Chat(messages: List<ChatMessage>) = Media {
        ChatTab(
            state = ChatTabState(
                messages = messages,
                isRunning = false,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "outlaw-web",
                composerModel = ComposerModel(label = "Antigravity", effortLabel = stringResource(R.string.chat_effort_medium), mode = AgyMode.AUTO),
                chatId = "obs-media",
                harness = HarnessState(chatId = "obs-media"),
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, resume = {}),
            listState = rememberLazyListState(initialFirstVisibleItemIndex = 0),
        )
    }

    private fun imageChat() = listOf(
        ChatMessage(fromUser = true, text = t("Génère l’image d’accueil de outlaw-web.", "Generate the outlaw-web home image.")),
        ChatMessage(
            fromUser = false,
            text = t(
                "Voici l’image d’accueil, enregistrée dans le projet :\n\n![Accueil](/workspace/outlaw-web/out/accueil.png)\n\nTouche-la pour l’ouvrir en grand.",
                "Here is the home image, saved in the project:\n\n![Home](/workspace/outlaw-web/out/accueil.png)\n\nTap it to open it full screen.",
            ),
        ),
    )

    // The engine name moved from the composer to the header's centre pill (ChatGPT iOS); its zero-truncation check lives
    // in ChatGptShots.chatImage, on the real WorkspaceScreen.
    @Test fun chatImage() = shot(n("chat_image"), dark) { Chat(imageChat()) }

    @Test fun chatVideo() = shot(n("chat_video"), dark) {
        Chat(
            listOf(
                ChatMessage(fromUser = true, text = t("Fais une vidéo de démo du parcours, avec une voix off.", "Make a demo video of the flow, with a voice-over.")),
                ChatMessage(
                    fromUser = false,
                    text = t(
                        "La démo de 8 s est prête : /root/.gemini/antigravity-cli/brain/7f3c/demo.mp4\n\nEt la voix off : [voix-off.m4a](/workspace/outlaw-web/out/voix-off.m4a)",
                        "The 8 s demo is ready: /root/.gemini/antigravity-cli/brain/7f3c/demo.mp4\n\nAnd the voice-over: [voix-off.m4a](/workspace/outlaw-web/out/voix-off.m4a)",
                    ),
                ),
            ),
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun lightbox() {
        shot(n("lightbox_tmp"), dark, checkContrast = false) { Chat(imageChat()) }
        compose.onNode(hasContentDescription("accueil.png") and hasClickAction(), useUnmergedTree = false).performClick()
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodes(hasTestTag(LIGHTBOX_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        // The lightbox is its own window: only the screen capture sees it.
        captureScreenRoboImage("build/outputs/roborazzi/${n("lightbox")}.png", RoborazziOptions(taskType = type))
    }

    @Test fun cards() = shot(n("cards"), dark) {
        Media {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                MediaCard("/workspace/outlaw-web/out/voix-off.m4a")
                MediaCard("/workspace/outlaw-web/out/index.html")
                ApkReadyCard("/workspace/outlaw-web/app/build/outputs/apk/debug/app-debug.apk")
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun composerPlus() {
        shot(n("composer_plus_tmp"), dark, checkContrast = false) { Chat(imageChat()) }
        val add = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.chat_add)
        compose.onNode(hasContentDescription(add) and hasClickAction(), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        captureScreenRoboImage("build/outputs/roborazzi/${n("composer_plus")}.png", RoborazziOptions(taskType = type))
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun annotate() {
        val bmp = android.graphics.BitmapFactory.decodeFile(guest.getValue("/workspace/outlaw-web/out/accueil.png").path)
        shot(n("annotate_tmp"), dark, checkContrast = false) {
            com.jarves.mh.ui.obsidian.AnnotationEditor(bitmap = bmp, outDir = tmp.newFolder("annot"), onDone = {}, onCancel = {})
        }
        assertEquals(1, compose.onAllNodes(hasTestTag(com.jarves.mh.ui.obsidian.ANNOTATION_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        captureScreenRoboImage("build/outputs/roborazzi/${n("annotate")}.png", RoborazziOptions(taskType = type))
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ObsidianMediaShotsFrDark : ObsidianMediaShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ObsidianMediaShotsFrLight : ObsidianMediaShots("fr_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ObsidianMediaShotsEnDark : ObsidianMediaShots("en_dark", true)
