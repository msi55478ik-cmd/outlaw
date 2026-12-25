package com.jarves.mh.hooks

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.BrokerApprovalPort
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H (RV-125b #1): the native request id can be guessed. A guest that plants `requests/<id>.json` before the app
 * writes its own request must not leave its card on screen: once the app's copy exists the card is drawn from it.
 * Old public APIs only: RED on b71660fc (the cached guest card stayed).
 */
class ArchHOwnedCardRedrawTest {
    private val tmp: File = Files.createTempDirectory("archh-owned").toFile()
    private val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    private val store = File(tmp, "app-private/approvals-allow")

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun body(cmd: String) = BrokerApprovalPort.requestJson(
        ApprovalAsk(
            runId = "run1",
            projectSlug = "demo",
            call = ToolCall("c1", "shell", JSONObject().put("command", cmd).toString()),
            preview = ApprovalPreview(ApprovalKind.COMMAND, "run", cmd, canAlwaysAllow = true),
        ),
    )

    @Test fun aPlantedGuestCardIsRedrawnFromTheAppsOwnCopy() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}n1-1-c1"
        val file = File(dir, "requests/$id.json")
        file.writeText(body("ls"))
        try {
            broker.pollOnce()
            assertTrue("sanity: the planted card shows", "${broker.pending.value.single().request.commandOrPath}".contains("ls"))
            val real = body("rm -rf build")
            OwnedRequests.register(dir, id, real)
            file.writeText(real)
            broker.pollOnce()
            val shown = broker.pending.value.single { it.request.id == id }
            assertTrue("the card shows the real call, not the planted one", "${shown.request.commandOrPath}".contains("rm -rf build"))
            assertEquals(1, broker.pending.value.size)
        } finally {
            OwnedRequests.forget(dir, id)
        }
    }
}
