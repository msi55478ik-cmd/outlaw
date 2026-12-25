package com.jarves.mh.ui.agy

import com.jarves.mh.cloud.AgyCloudClient
import com.jarves.mh.cloud.CloudResponse
import com.jarves.mh.cloud.CloudTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** v22-ag « Ordinateur cloud » controller: Annuler really stops the remote run, one job at a time, no call without a tap. */
class AgyCloudControllerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = scope.cancel()

    /** Answers by URL; an interaction stays « in_progress » until cancelled. */
    private class Fake(val finishAtOnce: Boolean = false) : CloudTransport {
        val seen: MutableList<String> = CopyOnWriteArrayList() // the test thread iterates (count/any) while the controller's IO thread appends; a synchronizedList iterator threw ConcurrentModificationException
        override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
            seen += "$method $url"
            val status = if (finishAtOnce) "completed" else "in_progress"
            val text = when {
                url.endsWith(":cancel") -> "{}"
                method == "POST" && "Create the folder" in body?.toString(Charsets.UTF_8).orEmpty() ->
                    """{"id":"i0","status":"completed","environment_id":"envA"}"""
                method == "POST" -> """{"id":"i1","status":"$status","environment_id":"envA"}"""
                "/interactions/" in url -> """{"id":"i1","status":"$status"}"""
                else -> "{}"
            }
            return CloudResponse(200) { text.byteInputStream() }
        }
        override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse {
            seen += "PUT $url"
            return CloudResponse(200) { "{}".byteInputStream() }
        }
    }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out: $what" }
            Thread.sleep(10)
        }
    }

    private fun controller(
        f: Fake, key: String? = "AIzaK", dir: File = tmp.root, maxWaitMs: Long = 90 * 60_000L,
        clock: () -> Long = System::currentTimeMillis, vm: Boolean = true, on: CoroutineScope = scope,
    ): AgyCloudController {
        val data = File(tmp.root, "data")
        if (vm) com.jarves.mh.cloud.CloudEnvStore(File(data, "envs.json")).put("p1", "envA")
        return AgyCloudController(
            on, { key }, { "p1" to dir }, data, null, AgyCloudClient({ key }, f), pollMs = 10,
            maxWaitMs = maxWaitMs, clock = clock,
        )
    }

    private fun project(): File = tmp.newFolder("proj").apply {
        File(this, "main.kt").writeText("fun main() {}")
        File(this, ".env").writeText("GEMINI=x")
        File(this, "notes.txt").writeText("key AIzaSyA1234567890abcdefghijklmnopqrstuv")
    }

    @Test fun annulerCancelsTheRemoteRunAndOnlyOneJobRunsAtATime() {
        val f = Fake()
        val c = controller(f)
        c.runTask("lance les tests")
        waitFor("polling") { f.seen.count { "/interactions/i1" in it } >= 2 }
        assertEquals("run", c.ui.value.busy)
        c.sendProject() // refused while the task runs
        c.cancel()
        waitFor("remote cancel") { f.seen.any { it.endsWith("/interactions/i1:cancel") } }
        waitFor("idle") { c.ui.value.busy == null }
        assertFalse(f.seen.any { it.startsWith("PUT") })
        assertNull(c.ui.value.error)
    }

    @Test fun openingTheCardMakesNoNetworkCall() {
        val f = Fake()
        val c = controller(f)
        c.refresh()
        waitFor("refresh") { c.ui.value.hasKey }
        assertTrue(c.ui.value.hasProject)
        assertTrue(f.seen.isEmpty())
    }

    @Test fun withoutAKeyNothingLeavesThePhone() {
        val f = Fake()
        val c = controller(f, key = null)
        c.runTask("x")
        waitFor("done") { c.ui.value.busy == null }
        assertFalse(c.ui.value.hasKey)
        assertTrue(f.seen.isEmpty())
    }

    @Test fun envoyerShowsTheSummaryAndNothingLeavesBeforeTheTap() {
        val f = Fake()
        val c = controller(f, dir = project())
        c.sendProject()
        waitFor("summary") { c.ui.value.pending != null }
        val plan = c.ui.value.pending!!.plan
        assertEquals(1, plan.files)
        assertEquals(listOf(".env", "notes.txt"), plan.excluded)
        Thread.sleep(50)
        assertTrue("no call before the tap: ${f.seen}", f.seen.isEmpty())
        c.confirmUpload()
        waitFor("upload") { f.seen.any { it.startsWith("PUT") } }
        waitFor("idle") { c.ui.value.busy == null }
        assertNull(c.ui.value.pending)
        assertNull(c.ui.value.error)
    }

    @Test fun annulerOnTheSummarySendsNothing() {
        val f = Fake()
        val c = controller(f, dir = project())
        c.buildApk()
        waitFor("summary") { c.ui.value.pending?.apk == true }
        c.dismissUpload()
        assertNull(c.ui.value.pending)
        c.confirmUpload() // nothing pending any more
        Thread.sleep(100)
        assertTrue(f.seen.isEmpty())
    }

    @Test fun aRelaunchRightAfterAnnulerWaitsForTheOldJobToEnd() {
        val f = Fake()
        val c = controller(f)
        c.runTask("a")
        waitFor("polling") { f.seen.count { "/interactions/i1" in it } >= 1 }
        c.cancel()
        c.runTask("b") // the old job has not ended yet: refused, never a second remote run
        waitFor("idle") { c.ui.value.busy == null }
        assertEquals(1, f.seen.count { it.startsWith("POST") && it.endsWith("/interactions") })
        c.runTask("b") // now it may start
        waitFor("second run") { f.seen.count { it.startsWith("POST") && it.endsWith("/interactions") } == 2 }
        c.cancel()
        waitFor("idle again") { c.ui.value.busy == null }
    }

    @Test fun aCloudTaskPastTheDeadlineIsCancelledRemotely() {
        val f = Fake()
        var now = 0L
        val c = controller(f, maxWaitMs = 1_000L, clock = { now.also { now += 400L } })
        c.runTask("long")
        waitFor("remote cancel") { f.seen.any { it.endsWith("/interactions/i1:cancel") } }
        waitFor("idle") { c.ui.value.busy == null }
        assertEquals(com.jarves.mh.cloud.CloudError.TIMEOUT, c.ui.value.error)
    }

    @Test fun closingTheAppCancelsTheRemoteRun() {
        val f = Fake()
        val own = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val c = controller(f, on = own)
        c.runTask("long")
        waitFor("polling") { f.seen.count { "/interactions/i1" in it } >= 2 }
        own.cancel() // what MainViewModel.onCleared does to its scope
        waitFor("remote cancel under NonCancellable") { f.seen.any { it.endsWith("/interactions/i1:cancel") } }
    }

    @Test fun aFolderChangedAfterTheSummaryShowsANewSummaryAndSendsNothing() {
        val f = Fake()
        val dir = project()
        val c = controller(f, dir = dir)
        c.sendProject()
        waitFor("summary") { c.ui.value.pending != null }
        File(dir, "added.kt").writeText("fun added() {}")
        c.confirmUpload()
        waitFor("new summary") { c.ui.value.pending?.changed == true }
        waitFor("idle") { c.ui.value.busy == null }
        assertEquals(2, c.ui.value.pending!!.plan.files)
        assertFalse(f.seen.any { it.startsWith("PUT") })
    }

    @Test fun annulerAtTheEndNeverLeavesArretEnCoursStuck() {
        val f = Fake(finishAtOnce = true)
        val c = controller(f)
        repeat(40) {
            c.runTask("quick $it")
            c.cancel()
            waitFor("idle $it") { c.ui.value.busy == null }
        }
        Thread.sleep(50)
        assertNull(c.ui.value.busy)
    }

    @Test fun theFirstTaskMakesTheVmWithABackgroundRun() {
        val f = Fake(finishAtOnce = true)
        val c = controller(f, vm = false)
        c.runTask("hello")
        waitFor("result") { c.ui.value.result != null }
        assertEquals(2, f.seen.count { it.startsWith("POST") && it.endsWith("/interactions") })
        assertEquals("envA".take(8), c.ui.value.envShort)
    }
}
