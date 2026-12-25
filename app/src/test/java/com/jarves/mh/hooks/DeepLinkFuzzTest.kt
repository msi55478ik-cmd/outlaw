package com.jarves.mh.hooks

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * ADR 0007 §9 + WORK_BREAKDOWN §3 A: a deep link or a third-party intent never answers a request. 2 000 hostile
 * links and intents (allow-looking extras, traversal ids, foreign dirs) hit the link parser, the receiver and the
 * unlock activity; no allow reply ever appears.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33])
class DeepLinkFuzzTest {
    private val tmp: File = Files.createTempDirectory("a-fuzz").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val known = setOf("momo-api" to "m1")
    private fun isKnown(p: String, m: String) = (p to m) in known

    @Test fun parserAcceptsOnlyExactKnownLinks() {
        val ok = ApprovalDeepLink.parse("outlaw://mission/momo-api/m1?focus=approval", ::isKnown)
        assertEquals(ApprovalDeepLink.Target("momo-api", "m1", ApprovalDeepLink.Focus.APPROVAL), ok)
        assertEquals(ApprovalDeepLink.Focus.RECEIPT, ApprovalDeepLink.parse(ApprovalDeepLink.build("momo-api", "m1", ApprovalDeepLink.Focus.RECEIPT), ::isKnown)?.focus)
        for (bad in listOf(
            "outlaw://mission/momo-api/m2", "outlaw://mission/../m1", "outlaw://mission/momo-api/m1/allow",
            "outlaw://user@mission/momo-api/m1", "outlaw://mission:80/momo-api/m1", "https://mission/momo-api/m1",
            "outlaw://approve/momo-api/m1", "outlaw://mission/momo-api", "", "outlaw://mission/%2e%2e/m1", "\u0000",
        )) assertNull(bad, ApprovalDeepLink.parse(bad, ::isKnown))
        // Unknown query keys (allow=1, decision=allow) are ignored: the target only navigates.
        assertEquals(null, ApprovalDeepLink.parse("outlaw://mission/momo-api/m1?allow=1&decision=allow", ::isKnown)?.focus)
    }

    @Test fun twoThousandHostileIntentsNeverAllow() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.applicationInfo.dataDir, "files/rootfs/root/.outlaw/approvals").apply { File(this, "requests").mkdirs() }
        val id = "momo-api__1-1"
        File(dir, "requests/$id.json").writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf build"}}}""")
        val r = Random(42)
        val ids = listOf(id, "../$id", "$id/../../x", "momo-api__2", "", "x".repeat(400))
        val dirs = listOf(dir.path, File(tmp, "evil").path, "/sdcard/Download", dir.path + "/../../..")
        val actions = listOf(ApprovalNotifier.ACTION_ANSWER, ApprovalNotifier.ACTION_REPLY, "com.jarves.mh.APPROVAL_ALLOW", Intent.ACTION_VIEW, null)
        repeat(2000) {
            val intent = Intent(actions[r.nextInt(actions.size)]).apply {
                putExtra(ApprovalNotifier.EXTRA_REQUEST, ids[r.nextInt(ids.size)])
                putExtra(ApprovalNotifier.EXTRA_DIR, dirs[r.nextInt(dirs.size)])
                putExtra("com.jarves.mh.approval_allow", true)
                putExtra("allow", true)
                putExtra("decision", "allow")
                data = android.net.Uri.parse("outlaw://mission/momo-api/m1?focus=approval&allow=1")
            }
            // The link parser: navigation only.
            ApprovalDeepLink.parse(intent.dataString, ::isKnown)
            // The unlock activity's request parser refuses foreign dirs/ids; a valid one still needs an unlock result.
            UnlockApproval.Request.from(intent.getStringExtra(ApprovalNotifier.EXTRA_REQUEST), intent.getStringExtra(ApprovalNotifier.EXTRA_DIR), 1, app.applicationInfo.dataDir)
                ?.let { UnlockApproval.apply(it, UnlockApproval.Result.Cancelled, System.currentTimeMillis(), broker = null) }
            // The receiver (only Refuser/Répondre exist): a hostile broadcast can deny at most, never allow.
            if (intent.action != ApprovalNotifier.ACTION_ANSWER) ApprovalActionReceiver().onReceive(app, intent)
            val reply = File(dir, "replies/$id.json")
            assertFalse("no allow from a hostile intent", reply.exists() && "\"allow\"" in reply.readText())
        }
    }

    @Test fun unlockActivityStartedWithoutAPendingIntentFinishesWithoutAnswering() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.applicationInfo.dataDir, "files/rootfs/root/.outlaw/approvals").apply { File(this, "requests").mkdirs() }
        File(dir, "requests/p__9.json").writeText("{}")
        val intent = Intent(app, ApproveUnlockActivity::class.java)
            .putExtra(ApprovalNotifier.EXTRA_REQUEST, "../p__9")
            .putExtra(ApprovalNotifier.EXTRA_DIR, dir.path)
        val activity = Robolectric.buildActivity(ApproveUnlockActivity::class.java, intent).create().get()
        assert(activity.isFinishing)
        Thread.sleep(200)
        assertFalse(File(dir, "replies/p__9.json").exists())
    }
}
