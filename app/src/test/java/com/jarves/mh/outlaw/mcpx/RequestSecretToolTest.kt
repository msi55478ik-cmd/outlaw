package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.builtin.RequestSecretTool
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.outlaw.vault.SecretRequestResult
import com.jarves.mh.outlaw.vault.VaultMask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** MCPX-A6 (plan §3.5): request_secret answers a handle or a status, never the value; a cancel stores nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RequestSecretToolTest {
    private val ctx = ToolContext("r1", "p1", "demo", File("build/tmp/mcpx"), "/root/demo")
    private val secret = "sk-test-" + "a1B2c3D4e5".repeat(4)
    private fun call(args: String) = ToolCall("c1", RequestSecretTool.NAME, args)

    @Test fun storedAnswersAHandleNeverTheValue() = runBlocking {
        val vault = InMemorySecretVault()
        var asked: SecretRequest? = null
        val tool = RequestSecretTool { req ->
            asked = req
            SecretRequestResult.Stored(vault.store(req.namespace, req.slot, req.label, secret.toCharArray(), req.service))
        }
        val out = tool.run(call("""{"service":"Higgsfield","purpose":"images","mcp_server":"higgsfield"}"""), ctx)
        assertFalse(out.isError)
        assertTrue(out.content, out.content.contains("vault:mcp/higgsfield"))
        assertEquals(SecretRequest.Kind.API_KEY, asked?.kind)
        VaultMask.formsOf(secret).forEach { f ->
            assertFalse("content carries $f", out.content.contains(f))
            assertFalse("summary carries $f", out.summary.contains(f))
        }
        assertEquals(secret, String(vault.resolve(SecretHandle.of("mcp", "higgsfield"))!!))
    }

    @Test fun cancelLeavesNoVaultEntry() = runBlocking {
        val vault = InMemorySecretVault()
        val tool = RequestSecretTool { SecretRequestResult.Cancelled }
        val out = tool.run(call("""{"service":"Meta","purpose":"engine key"}"""), ctx)
        assertFalse(out.isError)
        assertTrue(out.content.contains("cancelled"))
        assertTrue(vault.list().isEmpty())
    }

    @Test fun oauthAsksTheOauthVariantAndAnswersConnected() = runBlocking {
        var asked: SecretRequest? = null
        val tool = RequestSecretTool { req -> asked = req; SecretRequestResult.OAuthConnected(req.handle) }
        val out = tool.run(call("""{"service":"Higgsfield","purpose":"sign in","kind":"oauth","mcp_server":"higgsfield"}"""), ctx)
        assertEquals(SecretRequest.Kind.OAUTH, asked?.kind)
        assertTrue(out.content.contains("connected"))
        assertTrue(out.content.contains("vault:mcp/higgsfield"))
    }

    @Test fun missingServiceIsAnErrorAndAsksNothing() = runBlocking {
        var asked = false
        val out = RequestSecretTool { asked = true; SecretRequestResult.Cancelled }.run(call("""{"purpose":"x"}"""), ctx)
        assertTrue(out.isError)
        assertFalse(asked)
    }

    @Test fun slotsFollowTheHandleGrammar() {
        assertEquals("mon-service", RequestSecretTool.slotFor("  Mon Service!! "))
        assertEquals("key", RequestSecretTool.slotFor("***"))
        assertEquals("vault:user/mon-service", SecretHandle.of("user", RequestSecretTool.slotFor("Mon Service")).ref)
    }
}
