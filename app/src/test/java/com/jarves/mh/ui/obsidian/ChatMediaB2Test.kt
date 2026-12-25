package com.jarves.mh.ui.obsidian

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.mcp.OutlawFilesMcp
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.builtin.SendFileTool
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2f: what the person can attach, what the agent can hand back, and how the chat finds it. */
class ChatMediaB2Test {
    @Test fun anyTypeIsAcceptedWithASizeCapPerType() {
        assertEquals(ChatMediaB2.MAX_VIDEO_BYTES, ChatMediaB2.attachmentCap("video/mp4"))
        assertEquals(ChatMediaB2.MAX_VIDEO_BYTES, ChatMediaB2.attachmentCap("audio/ogg"))
        assertEquals(ChatMediaB2.MAX_FILE_BYTES, ChatMediaB2.attachmentCap("application/pdf"))
        assertEquals(ChatMediaB2.MAX_FILE_BYTES, ChatMediaB2.attachmentCap("application/octet-stream"))
        assertTrue(ChatMediaB2.MAX_VIDEO_BYTES > ChatMediaB2.MAX_FILE_BYTES)
    }

    @Test fun attachmentsAreCopiedUnderDotOutlawAndBothFoldersFollowAMovedChat() {
        assertEquals(listOf(".outlaw/attachments/c1", "attachments/c1"), ChatMediaB2.attachmentDirs("c1"))
        val base = Files.createTempDirectory("mover").toFile()
        try {
            val from = File(base, "from")
            val to = File(base, "to")
            File(from, ".outlaw/attachments/c1/clip.mp4").apply { parentFile?.mkdirs(); writeText("neuf") }
            File(from, "attachments/c1/old.jpg").apply { parentFile?.mkdirs(); writeText("ancien") }
            File(from, ".outlaw/attachments/c2/autre.pdf").apply { parentFile?.mkdirs(); writeText("autre chat") }
            com.jarves.mh.ui.ConversationMover.moveAttachments(from, to, "c1")
            assertEquals("neuf", File(to, ".outlaw/attachments/c1/clip.mp4").readText())
            assertEquals("ancien", File(to, "attachments/c1/old.jpg").readText())
            assertFalse(File(from, ".outlaw/attachments/c1").exists())
            assertFalse(File(from, "attachments/c1").exists())
            assertTrue("another chat's files stay", File(from, ".outlaw/attachments/c2/autre.pdf").exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun thePromptNamesPathTypeAndSize() {
        val a = ChatAttachment(displayName = "demo.mp4", relativePath = "attachments/c1/demo.mp4", mimeType = "video/mp4", sizeBytes = 3_460_000)
        assertEquals("- demo.mp4: /workspace/site/attachments/c1/demo.mp4 (video/mp4, 3.3 MB)", ChatMediaB2.promptLine(a, "/workspace/site"))
        assertEquals("812 B", ChatMediaB2.humanBytes(812))
    }

    @Test fun documentsAndArchivesAreFileCardsNotNoise() {
        listOf("rapport.pdf", "build.zip", "notes.docx", "data.csv").forEach {
            assertEquals(it, ProotBridge.Media.FILE, ProotBridge.isMedia(it))
        }
        listOf("Main.kt", "README.md", "index.ts", "build.gradle").forEach { assertNull(it, ProotBridge.isMedia(it)) }
        assertEquals(ProotBridge.Media.VIDEO, ProotBridge.isMedia("out/demo.mp4"))
        assertEquals(listOf("/workspace/site/out/rapport.pdf"), ProotBridge.mediaPathsIn("Le rapport est prêt : /workspace/site/out/rapport.pdf."))
    }

    @Test fun dataUriImagesAreDecodedOnceIntoTheCache() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val uri = "data:image/png;base64," + Base64.getEncoder().encodeToString(png)
        assertEquals(ProotBridge.Media.IMAGE, ProotBridge.isMedia(uri))
        assertTrue(ProotBridge.isChatMedia(uri))
        assertNull("svg data is not decoded (scripts)", ChatMediaB2.dataUriMedia("data:image/svg+xml;base64,PHN2Zz4="))
        assertNull(ChatMediaB2.dataUriMedia("data:text/html;base64,PGI+"))
        val cache = Files.createTempDirectory("datauri").toFile()
        try {
            val f = ChatMediaB2.dataUriFile(cache, uri)
            assertNotNull(f)
            assertTrue(f!!.readBytes().contentEquals(png))
            assertEquals("png", f.extension)
            assertEquals(f, ChatMediaB2.dataUriFile(cache, uri))
        } finally { cache.deleteRecursively() }
    }

    @Test fun sendFileCallsAreFoundWhateverTheEngineCallsTheTool() {
        val detail = """{"path":"out/rapport.pdf","caption":"Le rapport"}"""
        listOf("send_file", "mcp__outlaw-files__send_file", "outlaw-files: send_file").forEach {
            assertEquals(it, "out/rapport.pdf", ChatMediaB2.sentFilePath(it, detail))
        }
        assertEquals("/workspace/site/out/a.mp4", ChatMediaB2.sentFilePath("send_file", """{"path":"/workspace/site/out/a.mp4"}"""))
        assertNull("outside the bridged roots", ChatMediaB2.sentFilePath("send_file", """{"path":"/etc/passwd"}"""))
        assertNull("no climbing out", ChatMediaB2.sentFilePath("send_file", """{"path":"../secret.txt"}"""))
        assertNull(ChatMediaB2.sentFilePath("write_file", detail))
        // An APK named in prose gets no card (the build card installs it); handed over on purpose, it does.
        assertNull(ProotBridge.isMedia("out/app-release.apk"))
        assertEquals("out/app-release.apk", ChatMediaB2.sentFilePath("send_file", """{"path":"out/app-release.apk"}"""))
    }

    @Test fun aTurnsOutputsAreItsSentFilesAndTheMediaItWrote() {
        val items = listOf(
            ActivityItem(title = "Tool", detail = """{"file_path":"/workspace/site/src/Main.kt"}""", tool = "Write"),
            ActivityItem(title = "Tool", detail = """{"file_path":"/workspace/site/out/cover.png"}""", tool = "Write"),
            ActivityItem(title = "Tool", detail = """{"path":"out/notes.txt"}""", tool = "send_file"),
            ActivityItem(title = "Tool", detail = """{"path":"out/fail.pdf"}""", tool = "send_file", failed = true),
            ActivityItem(title = "Tool", detail = """{"path":"out/live.pdf"}""", tool = "send_file", isComplete = false),
        )
        assertEquals(listOf("/workspace/site/out/cover.png", "out/notes.txt"), ChatMediaB2.turnOutputs(items))
        val strip = ChatMediaB2.stripPaths("Voilà la couverture : /workspace/site/out/cover.png", emptySet(), emptySet(), ChatMediaB2.turnOutputs(items))
        assertEquals("named and written once", listOf("/workspace/site/out/cover.png", "out/notes.txt"), strip)
    }

    @Test fun theWorkspaceDiffAddsWhatTheAnswerDidNotShow() {
        fun ch(path: String, kind: FileChangeKind = FileChangeKind.ADDED, decision: FileDecision = FileDecision.KEPT) =
            TurnFileChange(path, kind, 0, 0, null, "a", binary = true, decision = decision)
        val changes = TurnChanges("b", "a", AgyMode.AUTO, listOf(
            ch("out/clip.mp4"), ch("out/cover.png"), ch("src/App.kt"), ch("out/old.pdf", FileChangeKind.DELETED),
            ch("out/undone.zip", decision = FileDecision.REVERTED), ch("attachments/c1/photo.png", FileChangeKind.MODIFIED),
        ))
        assertEquals(
            listOf("out/clip.mp4"),
            ChatMediaB2.turnFiles(changes, setOf("attachments/c1/photo.png"), shownAbove = listOf("/workspace/site/out/cover.png")),
        )
    }

    @Test fun theNativeSendFileToolOnlyNamesFilesInsideTheProject() = runBlocking {
        val root = Files.createTempDirectory("sendfile").toFile()
        try {
            File(root, "out").mkdirs(); File(root, "out/rapport.pdf").writeText("%PDF-1.4")
            val ctx = ToolContext("r1", "p1", "site", root, "/workspace/site")
            val tool = SendFileTool()
            assertEquals("send_file", tool.spec.name)
            assertEquals(com.jarves.mh.outlaw.core.ToolAccess.READ, tool.spec.access)
            val ok = tool.run(ToolCall("c1", "send_file", """{"path":"out/rapport.pdf","caption":"Le rapport"}"""), ctx)
            assertFalse(ok.content, ok.isError)
            assertTrue(ok.content, ok.content.startsWith("sent to the person: /workspace/site/out/rapport.pdf"))
            assertTrue(tool.run(ToolCall("c2", "send_file", """{"path":"/workspace/site/out/rapport.pdf"}"""), ctx).content.startsWith("sent to the person:"))
            listOf("""{"path":"../x"}""", """{"path":"/etc/passwd"}""", """{"path":"out/missing.pdf"}""", """{"path":"out"}""", """{}""").forEach {
                assertTrue(it, tool.run(ToolCall("c3", "send_file", it), ctx).isError)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun theCliEnginesGetTheBuiltInServerOnce() {
        val home = Files.createTempDirectory("guesthome").toFile()
        try {
            val servers = OutlawFilesMcp.with(home, emptyList())
            assertEquals(listOf("outlaw-files"), servers.map { it.name })
            assertEquals(listOf("/root/.outlaw/mcp/outlaw-files-mcp.cjs"), servers.single().args)
            assertEquals(OutlawFilesMcp.SOURCE, File(home, ".outlaw/mcp/outlaw-files-mcp.cjs").readText())
            assertEquals("not twice", servers, OutlawFilesMcp.with(home, servers))
            val src = OutlawFilesMcp.SOURCE
            assertTrue(src.contains("'tools/list'") && src.contains("name: 'send_file'") && src.contains("fs.statSync"))
            assertFalse("it never writes or runs anything", src.contains("writeFile") || src.contains("child_process") || src.contains("unlink"))
        } finally { home.deleteRecursively() }
    }
}
