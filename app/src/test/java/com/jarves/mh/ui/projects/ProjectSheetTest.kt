package com.jarves.mh.ui.projects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.engines.EngineId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream

/** S2: the project sheet — validation, the « Demander » default, the saved draft, the folder copy and the real button. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class ProjectSheetTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun validationPerSource() {
        assertEquals(ProjectDraftError.NAME, ProjectDrafts.validate(ProjectDraft()))
        assertNull(ProjectDrafts.validate(ProjectDraft(name = "site")))
        assertEquals(ProjectDraftError.URL, ProjectDrafts.validate(ProjectDraft(source = ProjectSource.GIT, gitUrl = "github.com/a/b")))
        assertNull(ProjectDrafts.validate(ProjectDraft(source = ProjectSource.GIT, gitUrl = "https://github.com/a/b.git")))
        assertNull(ProjectDrafts.validate(ProjectDraft(source = ProjectSource.GIT, gitUrl = "git@github.com:a/b.git")))
        assertEquals(ProjectDraftError.PICK, ProjectDrafts.validate(ProjectDraft(source = ProjectSource.ZIP)))
        assertNull(ProjectDrafts.validate(ProjectDraft(source = ProjectSource.FOLDER, pickedUri = "content://tree/x")))
    }

    @Test
    fun defaultsAreDemanderAndOutlaw() {
        val d = ProjectDraft()
        assertEquals(ProjectApprovalMode.DEMANDER, d.mode)
        assertEquals(EngineId.OUTLAW, d.engine)
        assertEquals(ProjectApprovalMode.DEMANDER, SHEET_MODES.first())
    }

    @Test
    fun folderNamesAreUniqueAndFollowTheSource() {
        assertEquals("mon-site-2", ProjectDrafts.folderName(ProjectDraft(name = "Mon site"), setOf("mon-site")))
        assertEquals("outlaw-demo", ProjectDrafts.folderName(ProjectDraft(source = ProjectSource.GIT, gitUrl = "https://github.com/x/outlaw-demo.git"), emptySet()))
        assertEquals("b", ProjectDrafts.repoName("git@github.com:a/b.git"))
        assertEquals("app", ProjectDrafts.folderName(ProjectDraft(source = ProjectSource.ZIP, pickedLabel = "app.zip"), emptySet()))
        assertNull(ProjectDrafts.folderName(ProjectDraft(), emptySet()))
    }

    @Test
    fun draftRoundTripsThroughJson() {
        val d = ProjectDraft("x", ProjectSource.FOLDER, "", "content://t/1", "Code", EngineId.ANTIGRAVITY, ProjectApprovalMode.AUTO)
        assertEquals(d, ProjectDrafts.fromJson(ProjectDrafts.toJson(d)))
        assertEquals(ProjectDraft(), ProjectDrafts.fromJson("{}"))
        assertNull(ProjectDrafts.fromJson("not json"))
    }

    private class FileNode(private val file: File, override val name: String = file.name) : ImportNode {
        override val isDirectory: Boolean get() = file.isDirectory
        override fun children(): List<ImportNode> = file.listFiles().orEmpty().sortedBy { it.name }.map { FileNode(it) }
        override fun open(): InputStream = file.inputStream()
    }

    private class Named(override val name: String, private val bytes: ByteArray = ByteArray(3)) : ImportNode {
        override val isDirectory = false
        override fun children(): List<ImportNode> = emptyList()
        override fun open(): InputStream = bytes.inputStream()
    }

    @Test
    fun folderCopyKeepsTheTreeAndNeverEscapes() {
        val src = tmp.newFolder("src")
        File(src, "app/src").mkdirs()
        File(src, "app/src/Main.kt").writeText("fun main() {}")
        File(src, "README.md").writeText("hi")
        val dest = File(tmp.root, "workspace")
        val bytes = FolderImport.copyTree(FileNode(src), dest)
        assertEquals("fun main() {}", File(dest, "app/src/Main.kt").readText())
        assertEquals("hi", File(dest, "README.md").readText())
        assertEquals(15L, bytes)

        val evil = object : ImportNode {
            override val name = "root"
            override val isDirectory = true
            override fun children(): List<ImportNode> = listOf(Named(".."), Named("../x"), Named("a\\b"), Named("ok.txt"))
            override fun open(): InputStream = error("dir")
        }
        val dest2 = File(tmp.root, "w2")
        FolderImport.copyTree(evil, dest2)
        assertEquals(listOf("ok.txt"), dest2.list()!!.toList())
        assertTrue(!File(tmp.root, "x").exists())
    }

    @Test
    fun folderCopyRefusesEmptyAndTooLarge() {
        try {
            FolderImport.copyTree(FileNode(tmp.newFolder("empty")), File(tmp.root, "w3"))
            fail("empty")
        } catch (e: FolderImportException) {
            assertEquals(FolderImportException.Reason.EMPTY, e.reason)
        }
        val big = tmp.newFolder("big")
        File(big, "f.bin").writeBytes(ByteArray(2048))
        try {
            FolderImport.copyTree(FileNode(big), File(tmp.root, "w4"), maxBytes = 1024)
            fail("too large")
        } catch (e: FolderImportException) {
            assertEquals(FolderImportException.Reason.TOO_LARGE, e.reason)
        }
    }

    @Test
    fun createButtonSendsTheDraftWithDemanderAndBlocksAnEmptyName() {
        var draft by androidx.compose.runtime.mutableStateOf(ProjectDraft())
        val created = mutableListOf<ProjectDraft>()
        compose.setContent {
            ScreenshotFrame(false, true) {
                ProjectSheet(
                    draft = draft, usedSlugs = emptySet(), busy = false, message = null,
                    onChange = { draft = it }, onPickFolder = {}, onPickZip = {},
                    onCreate = { created += it }, onLater = {},
                )
            }
        }
        compose.onNodeWithText("Créer le projet").performClick()
        compose.waitForIdle()
        assertTrue(created.isEmpty())
        compose.onNodeWithText("Donne un nom au projet").assertExists()
        draft = draft.copy(name = "Mon site")
        compose.waitForIdle()
        compose.onNodeWithText("Créer le projet").performClick()
        compose.waitForIdle()
        assertEquals(1, created.size)
        assertEquals(ProjectApprovalMode.DEMANDER, created.single().mode)
        assertEquals("Mon site", created.single().name)
        compose.onNodeWithText("Plan").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(ProjectApprovalMode.PLAN, draft.mode)
    }
}
