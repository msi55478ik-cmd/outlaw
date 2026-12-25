package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import java.io.File
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 2.2-C robustness, round 2, from the R10 code critic: S1-r10b, the git clone's project was written the old way (an
 * unguarded chat index write on the main dispatcher, then the projects list's silent apply()). A full disk is a folder
 * the app cannot write in (setWritable(false)); needs a non-root JVM. Red on f85f8e7c (+ the no-change extraction of
 * GitController.saveClonedProject): the first case throws, the second keeps a project that is not on disk.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class RobR10FullDiskTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun workspaces() = File(app.filesDir, "workspaces").list()?.toSet().orEmpty()
    private fun chatDirs() = File(app.filesDir, "chats").list()?.toSet().orEmpty()
    private fun projectIds(vm: MainViewModel) = vm.state.value.projects.map { it.id }.toSet()
    private val sharedPrefs get() = File(app.filesDir.parentFile, "shared_prefs")

    private fun <T> unwritable(dir: File, block: () -> T): T {
        dir.mkdirs()
        assertTrue("$dir made read-only", dir.isDirectory && dir.setWritable(false))
        try {
            return block()
        } finally {
            dir.setWritable(true)
        }
    }

    /** A clone as it lands: a fresh `workspaces/<id>` with the repository's files. */
    private fun clonedProject(): Project {
        val p = Project(name = "depot", description = "Imported Git repository", language = "Kotlin", slug = "depot-r10", kind = ProjectKind.QUICK_PROJECT)
        File(app.filesDir, "workspaces/${p.id}").apply { mkdirs() }.resolve("README.md").writeText("# depot")
        return p
    }

    private fun assertCloneRefused(vm: MainViewModel, before: Set<String>, ws: Set<String>, cd: Set<String>, activeBefore: String?) {
        assertEquals(app.getString(R.string.rob_storage_full_new_project), vm.state.value.toastMessage)
        assertFalse("the clone spinner stops", vm.state.value.gitCloneRunning)
        assertEquals("no project added", before, projectIds(vm))
        assertEquals("the in-memory list is the saved one", before, AppPreferences(app).loadProjects().map { it.id }.toSet())
        assertEquals("the fresh clone folder goes", ws, workspaces())
        assertEquals("no index folder left", cd, chatDirs())
        assertEquals("the open project is unchanged", activeBefore, vm.state.value.activeProject?.id)
    }

    /** S1-r10b: the chat index write used to throw on the main dispatcher (crash). */
    @Test fun aGitCloneWhoseChatIndexCannotBeWrittenIsRefusedOutLoud() {
        val vm = MainViewModel(app)
        idle()
        val before = projectIds(vm)
        val ws = workspaces()
        val cd = chatDirs()
        val activeBefore = vm.state.value.activeProject?.id
        val cloned = clonedProject()
        vm._state.update { it.copy(gitCloneRunning = true) }
        unwritable(File(app.filesDir, "chats")) {
            vm.git.saveClonedProject(cloned)
            idle()
        }
        assertCloneRefused(vm, before, ws, cd, activeBefore)
    }

    /** S1-r10b: the projects list's save used to fail in silence (apply): the cloned project gone at the next start. */
    @Test fun aGitCloneWhoseProjectListCannotBeSavedIsRefusedOutLoud() {
        val vm = MainViewModel(app)
        idle()
        val before = projectIds(vm)
        val ws = workspaces()
        val cd = chatDirs()
        val activeBefore = vm.state.value.activeProject?.id
        val cloned = clonedProject()
        vm._state.update { it.copy(gitCloneRunning = true) }
        unwritable(sharedPrefs) {
            vm.git.saveClonedProject(cloned)
            idle()
        }
        assertCloneRefused(vm, before, ws, cd, activeBefore)
        // Space back: the same clone is listed and opened.
        val again = clonedProject()
        vm.git.saveClonedProject(again)
        idle()
        assertEquals(again.id, vm.state.value.activeProject?.id)
        assertTrue(AppPreferences(app).loadProjects().any { it.id == again.id })
    }
}
