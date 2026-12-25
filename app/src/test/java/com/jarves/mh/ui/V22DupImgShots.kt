package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.obsidian.LocalGuestBridge
import com.jarves.mh.ui.obsidian.LocalObsidianActions
import com.jarves.mh.ui.obsidian.LocalProjectHostDir
import com.jarves.mh.ui.obsidian.MEDIA_CARD_LOADING_TAG
import com.jarves.mh.ui.obsidian.MEDIA_CARD_TAG
import com.jarves.mh.ui.obsidian.ObsidianActions
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.annotation.Config

/**
 * v22-dupimg (Guest 2026-10-26 10:34, beta 2): his Antigravity turn « Génère l'image d'un chien » in the real chat. The
 * generated `brain/…/chien_1793035860458.jpg` and its workspace copy `chien.jpg` are the same bytes: ONE image card in
 * the whole turn, and the diff card lists `chien.jpg` only (no `.agents/hooks.json`, `HISTORY.md`…), « 1 fichier ».
 * Golden: src/test/screenshots/fr_dark_dupimg_turn.png.
 */
@Config(sdk = [35], qualifiers = "fr-w360dp-h1100dp-night-xhdpi")
class V22DupImgShotsFrDark : ScreenshotBase() {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var project: File
    private lateinit var guest: Map<String, File>
    private val brain = "/root/.gemini/antigravity-cli/brain/7f3c"

    @Before fun files() {
        project = tmp.newFolder("chien-demo")
        val root = tmp.newFolder("rootfs")
        val bytes = requireNotNull(javaClass.getResourceAsStream("/obsidian/poster.jpg")).use { it.readBytes() }
        val generated = File(root, "root/.gemini/antigravity-cli/brain/7f3c/chien_1793035860458.jpg").apply { parentFile?.mkdirs(); writeBytes(bytes) }
        val saved = File(project, "chien.jpg").apply { writeBytes(bytes) }
        guest = mapOf("$brain/chien_1793035860458.jpg" to generated, "/workspace/chien-demo/chien.jpg" to saved)
    }

    private fun change(path: String, kind: FileChangeKind = FileChangeKind.ADDED, binary: Boolean = false, add: Int = 0) =
        TurnFileChange(path, kind, add, 0, null, "s-$path", binary = binary)

    private fun turn() = listOf(
        ChatMessage(fromUser = true, text = "Génère l'image d'un chien"),
        ChatMessage(fromUser = false, text = "Je suis en train de générer l’image d’un chien. Je te préviens dès qu’elle est prête\u00A0!"),
        ChatMessage(
            fromUser = false, text = "", workedMillis = 216_000L,
            workItems = listOf(
                ActivityItem("Generate image", "{\"ImageName\":\"chien\"}", kind = ActivityKind.TOOL, tool = "Generate image", durationMillis = 190_000L, output = "$brain/chien_1793035860458.jpg"),
                ActivityItem("Bash", "cp $brain/chien_1793035860458.jpg /workspace/chien-demo/chien.jpg", kind = ActivityKind.TOOL, tool = "Bash", isCommand = true, durationMillis = 400L, output = ""),
            ),
        ),
        ChatMessage(
            fromUser = false,
            text = "Voici l'image d'un chien que j'ai générée\u00A0:\n\n![chien]($brain/chien_1793035860458.jpg)\n\n" +
                "Elle a également été enregistrée dans ton espace de travail\u00A0: /workspace/chien-demo/chien.jpg",
        ),
        ChatMessage(
            fromUser = false, text = "",
            changes = TurnChanges(
                "b", "a", AgyMode.REVIEW,
                listOf(
                    change("chien.jpg", binary = true),
                    // critic R1 M1: what the app itself writes in his project (the Studio folder, its chat state).
                    change(".outlaw-harness/HISTORY.md", add = 12),
                    change(".outlaw-harness/MANIFEST.md", add = 60),
                    change(".outlaw-harness/bin/outlaw-run", add = 40),
                    change(".outlaw/state/chat.json", add = 80),
                ),
            ),
        ),
    )

    @Composable private fun Chat(io: CoroutineContext = Dispatchers.Unconfined) = CompositionLocalProvider(
        LocalGuestBridge provides { p -> guest[p] },
        LocalProjectHostDir provides project,
        LocalThumbnailDecodeContext provides io,
        LocalObsidianActions provides ObsidianActions(installApk = {}),
    ) {
        ChatTab(
            state = ChatTabState(
                messages = turn(),
                isRunning = false,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "chien-demo",
                composerModel = ComposerModel(label = "Argon 4", effortLabel = stringResource(R.string.chat_effort_medium), mode = AgyMode.REVIEW),
                chatId = "dupimg",
                harness = HarnessState(chatId = "dupimg"),
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, resume = {}),
            listState = rememberLazyListState(initialFirstVisibleItemIndex = 0),
        )
    }

    @Test fun oneDogOneFile() {
        shot("fr_dark_dupimg_turn_review", true) { Chat() }
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        assertEquals("image cards in the turn", 1, compose.onAllNodes(hasTestTag(MEDIA_CARD_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        listOf("hooks.json", "HISTORY.md", "MANIFEST.md", "outlaw-run", "chat.json").forEach { name ->
            assertEquals("$name in the diff card", 0, compose.onAllNodes(hasText(name, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/fr_dark_dupimg_turn.png")
    }

    /** Holds every task sent off the main thread until [release]: the full plan (and thumbnail decodes) wait, the first frame is seen. */
    private class Gate : CoroutineDispatcher() {
        private val queue = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        val pending: Int get() = queue.size
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun release() { while (true) (queue.poll() ?: break).run() }
    }

    private fun mediaCards() = compose.onAllNodes(hasTestTag(MEDIA_CARD_TAG), useUnmergedTree = true).fetchSemanticsNodes().size
    private fun loadingCards() = compose.onAllNodes(hasTestTag(MEDIA_CARD_LOADING_TAG), useUnmergedTree = true).fetchSemanticsNodes().size

    /**
     * critic R2 S-F(a) / R1 S11: the real chat's FIRST frame (quick plan: no disk, the streamed inline image drawn by name,
     * copies waiting) and the frame after the full plan lands each draw the dog once — no double draw, no card removed.
     */
    @Test fun theFirstFrameAndTheFullPlanEachDrawOneDog() {
        val gate = Gate()
        compose.setContent { ScreenshotFrame(dark = true) { Chat(gate) } }
        compose.waitForIdle()
        assertTrue("the full plan has not run yet", gate.pending > 0)
        // The planned card is there from the first frame; its own bytes are still being read (the gate holds that too).
        assertEquals("first frame (quick plan): cards + placeholders", 1, mediaCards() + loadingCards())
        repeat(4) { gate.release(); compose.mainClock.advanceTimeBy(100L); compose.waitForIdle() }
        assertEquals("nothing left off the main thread", 0, gate.pending)
        assertEquals("after the full plan", 1, mediaCards())
        assertEquals("no placeholder left", 0, loadingCards())
        listOf("hooks.json", "HISTORY.md", "outlaw-run").forEach { name ->
            assertEquals("$name in the diff card", 0, compose.onAllNodes(hasText(name, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }
}
