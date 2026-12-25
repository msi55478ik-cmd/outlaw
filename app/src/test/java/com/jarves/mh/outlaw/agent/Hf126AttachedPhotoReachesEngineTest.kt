package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** HF126 LT-2: a photo attached in the chat reaches the native engine as an image part (49fe4951 sent only its name). */
class Hf126AttachedPhotoReachesEngineTest {
    private fun inputFor(attachments: List<ChatAttachment>, project: File): RunInput = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val seen = CompletableDeferred<RunInput>()
        val loop = object : AgentLoop {
            override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
                seen.complete(input)
                awaitCancellation()
            }
        }
        val ctx = ToolContext("r", "p1", "proj", project, "/root/proj")
        val bridge = OutlawRuntimeBridge(
            scope = scope,
            factory = { runId, _, _, _, _, _, _ -> NativeRun(loop, ctx.copy(runId = runId), ProjectApprovalMode.DEMANDER, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "anthropic")) },
            answers = { _, _ -> true },
        )
        val msg = ChatMessage(fromUser = true, text = "regarde ce bug", attachments = attachments)
        try {
            bridge.startSession("p1", "proj", ProjectKind.entries.first(), "regarde ce bug", listOf(msg), ProviderProfile(ProviderKind.ANTHROPIC))
            withTimeout(10_000) { seen.await() }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anAttachedPhotoIsSentAsAnImage() {
        val project = Files.createTempDirectory("hf126photo").toFile()
        val shot = File(project, "attachments/shot.png").apply { parentFile!!.mkdirs() }
        // PNG signature + IHDR (64x48): enough for the magic-byte check when the JVM cannot decode (no android Bitmap here).
        shot.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 0x49, 0x48, 0x44, 0x52, 0, 0, 0, 0x40, 0, 0, 0, 0x30, 8, 2, 0, 0, 0) + ByteArray(64))
        val input = inputFor(listOf(ChatAttachment(displayName = "shot.png", relativePath = "attachments/shot.png", mimeType = "image/png", sizeBytes = shot.length())), project)
        assertEquals(1, input.imagePaths.size)
        assertTrue(File(input.imagePaths.single()).isFile)
    }

    @Test
    fun aPhotoThatCannotBeSentIsNamedNotDroppedSilently() {
        val project = Files.createTempDirectory("hf126photo").toFile()
        val fake = File(project, "attachments/huge.jpg").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(1_600_000)) }
        val input = inputFor(listOf(ChatAttachment(displayName = "huge.jpg", relativePath = "attachments/huge.jpg", mimeType = "image/jpeg", sizeBytes = fake.length())), project)
        assertTrue(input.imagePaths.isEmpty())
        assertTrue("the prompt must name the image the model will not see", input.prompt.contains("huge.jpg"))
    }
}
