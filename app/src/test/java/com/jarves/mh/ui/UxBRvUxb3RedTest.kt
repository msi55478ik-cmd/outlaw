package com.jarves.mh.ui

import android.app.Application
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProjectKind
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * RV_UXB3 SHOULD 1 and 2 (gate for 1.3.1). Real MainViewModel, real AppPreferences, real files. RED on 52a764f0:
 * SHOULD 2: a stale background snapshot of the projects list overwrote a newer main-thread save (rename lost);
 * SHOULD 1: a chat could be reopened on its old project while its move was running.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class UxBRvUxb3RedTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun waitUntil(what: () -> Boolean): Boolean {
        repeat(300) { if (what()) return true; idle(); Thread.sleep(10) }
        idle()
        return what()
    }

    /** The real application, except that a save of the projects list made on the thread « bg-save » waits at the door. */
    private class GatedApp(base: Application) : Application() {
        init { attachBaseContext(base) }
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
            val real = super.getSharedPreferences(name, mode)
            return object : SharedPreferences by real {
                override fun edit(): SharedPreferences.Editor {
                    val e = real.edit()
                    var projects = false
                    return object : SharedPreferences.Editor by e {
                        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                            if (key == "projects_json") projects = true
                            e.putString(key, value)
                            return this
                        }
                        override fun apply() { gate(); e.apply() }
                        override fun commit(): Boolean { gate(); return e.commit() }
                        private fun gate() {
                            if (projects && Thread.currentThread().name == "bg-save") { arrived.countDown(); release.await(5, TimeUnit.SECONDS) }
                        }
                    }
                }
            }
        }
    }

    private fun addProject(vm: MainViewModel, name: String, kind: ProjectKind): Project {
        val p = Project(name = name, description = "", language = "", kind = kind)
        vm._state.update { it.copy(projects = it.projects + p) }
        vm.persistProjects()
        return p
    }

    @Test fun aBackgroundSaveAndAMainThreadSaveBothSurviveAReload() {
        val gated = GatedApp(app)
        val vm = MainViewModel(gated)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        var created: Project? = null
        // Background: a free chat container is made (attach-to-nothing / free chat creation path).
        val bg = Thread({ created = vm.projectImport.newQuickContainer("Libre", withFirstChat = false) }, "bg-save").apply { start() }
        assertTrue("background save in flight", gated.arrived.await(5, TimeUnit.SECONDS))
        Thread { Thread.sleep(300); gated.release.countDown() }.start()
        // Main thread, meanwhile: a rename.
        vm.renameProject(site.id, "Site renommé")
        bg.join(5_000)
        assertNotNull(created)
        val reloaded = AppPreferences(app).loadProjects()
        assertTrue("the background container is not lost", reloaded.any { it.id == created!!.id })
        assertEquals("the main-thread rename is not lost", "Site renommé", reloaded.single { it.id == site.id }.name)
        assertEquals(vm.state.value.projects.map { it.id }.toSet(), reloaded.map { it.id }.toSet())
    }

    @Test fun aChatIsNotReopenedOnItsOldProjectWhileItMoves() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val free = addProject(vm, "Coroutines", ProjectKind.QUICK_PROJECT)
        val chat = ProjectChat(title = "Coroutines")
        vm.preferences.saveProjectChats(free.id, listOf(chat))
        File(app.filesDir, "chats/${free.id}/${chat.id}.json").apply { parentFile?.mkdirs(); writeText("[\"Bonjour\"]") }
        vm._state.update { it.copy(toastMessage = null) }
        assertTrue(vm.attachChat(chat.id, free.id, site.id))
        // The move has started and not finished: opening it on the old project is refused out loud.
        vm.showChat(free, chat.id, emptyList())
        assertNull("no session on the old project during the move", vm.sessions.session(chat.id))
        assertNotNull("refused out loud", vm.state.value.toastMessage)
        assertTrue("moved", waitUntil { vm.preferences.loadProjectChats(site.id).any { it.id == chat.id } })
        assertTrue("messages whole in the target", File(app.filesDir, "chats/${site.id}/${chat.id}.json").isFile)
        // Once the move ended, it opens normally.
        assertTrue(waitUntil { vm.state.value.projects.none { it.id == free.id } })
        vm.showChat(site, chat.id, null)
        assertEquals(chat.id, vm.state.value.activeChatId)
        assertNotNull(vm.sessions.session(chat.id))
    }

    @Test fun aFailedMoveFreesTheChat() {
        val vm = MainViewModel(app)
        idle()
        val site = addProject(vm, "Site", ProjectKind.PROJECT)
        val other = addProject(vm, "Autre", ProjectKind.PROJECT)
        vm.preferences.saveProjectChats(other.id, emptyList())
        // A chat id the source does not list: the move fails in the coroutine.
        assertTrue(vm.attachChat("absente", other.id, site.id))
        assertTrue("failure said", waitUntil { vm.state.value.toastMessage != null })
        vm._state.update { it.copy(toastMessage = null) }
        vm.showChat(other, "absente", emptyList())
        assertEquals("absente", vm.state.value.activeChatId)
        assertNull("not refused as moving", vm.state.value.toastMessage)
    }

    /** RV_UXB3 NIT 1: a same-named file already in the target with other bytes: both kept, nothing dropped. */
    @Test fun aSameNamedAttachmentWithOtherBytesIsKeptBesideIt() {
        val from = File(app.filesDir, "nit1/from").apply { deleteRecursively() }
        val to = File(app.filesDir, "nit1/to").apply { deleteRecursively() }
        File(from, "attachments/c1/photo.jpg").apply { parentFile?.mkdirs(); writeText("nouvelle") }
        File(from, "attachments/c1/meme.txt").apply { parentFile?.mkdirs(); writeText("pareil") }
        File(to, "attachments/c1/photo.jpg").apply { parentFile?.mkdirs(); writeText("ancienne") }
        File(to, "attachments/c1/meme.txt").apply { parentFile?.mkdirs(); writeText("pareil") }
        ConversationMover.moveAttachments(from, to, "c1")
        assertEquals("ancienne", File(to, "attachments/c1/photo.jpg").readText())
        assertEquals("nouvelle", File(to, "attachments/c1/photo-2.jpg").readText())
        assertEquals("pareil", File(to, "attachments/c1/meme.txt").readText())
        assertTrue("identical file not duplicated", !File(to, "attachments/c1/meme-2.txt").exists())
        assertTrue("no .tmp left", to.walkTopDown().none { it.name.endsWith(".tmp") })
        assertTrue("source gone", !File(from, "attachments/c1").exists())
    }
}
