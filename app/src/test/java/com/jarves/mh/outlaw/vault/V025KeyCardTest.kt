package com.jarves.mh.outlaw.vault

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.builtin.RequestSecretTool
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 0.2.5 (Guest 6 nov. 14:46 « carte sécurisée où on insère les clés api », 14:47 « copie même le design de la carte »,
 * 15:06 « 1 »; spec inspi/CARTE_CLE_025.md « À copier »): the key card asks in one step (Hark), checks the key with a cheap
 * read call, saves it to the vault only, and the chat, the model and the logs never see a character of it — only
 * « Clé X enregistrée ••••1a2b ». A refused key is never saved; an unreachable service may be saved anyway; no reveal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V025KeyCardTest {
    private val ctx = ToolContext("r1", "p1", "demo", File("build/tmp/v025key"), "/root/demo")
    private val key = "sk-TEST-1a2b3c4d5e6f7g8h9i0j"
    private fun req(service: String = "Nvidia", host: String? = "integrate.api.nvidia.com") =
        SecretRequest(service, "Clé API", "Pour générer des images avec Nvidia.", SecretRequest.Kind.API_KEY, "user", "nvidia", host = host)

    @Test fun noKeyCharacterReachesTheModelTheChatOrTheLog() = runBlocking {
        val vault = InMemorySecretVault()
        val logged = StringBuilder()
        val tool = RequestSecretTool { r ->
            val out = KeyCardFlow.submit(r, key.toCharArray(), force = false, check = { KeyCheck.Verdict.OK }, store = { v -> vault.store(r.namespace, r.slot, r.label, v, r.service); true })
            logged.append(out.toString())
            out.result!!
        }
        val out = tool.run(ToolCall("c1", RequestSecretTool.NAME, """{"service":"Nvidia","purpose":"images","host":"integrate.api.nvidia.com"}"""), ctx)
        val seen = listOf("model input" to out.content, "chat" to out.summary, "log" to logged.toString())
        for ((where, text) in seen) {
            assertFalse("$where carries the key", text.contains(key))
            assertFalse("$where carries its first 8 characters", text.contains(key.take(8)))
            assertFalse("$where carries its middle", text.contains("3c4d5e6f"))
        }
        assertTrue("the chat line is « Clé Nvidia enregistrée ••••9i0j »: ${out.summary}", out.summary.contains("Nvidia") && out.summary.contains("••••9i0j"))
        assertFalse("the model never gets the last four either: ${out.content}", out.content.contains("9i0j"))
        assertTrue(out.content, out.content.contains("\"verified\":true"))
        assertEquals(key, String(vault.resolve(SecretHandle.of("user", "nvidia"))!!))
    }

    @Test fun aRefusedKeyIsNeverSavedAndTheTypingIsKept() = runBlocking {
        var stored = 0
        val typed = key.toCharArray()
        val out = KeyCardFlow.submit(req(), typed, force = true, check = { KeyCheck.Verdict.REJECTED }, store = { stored++; true })
        assertEquals(KeyCardFlow.State.REJECTED, out.state)
        assertEquals("never « Enregistrer quand même » on a refused key", 0, stored)
        assertTrue("the field keeps what was typed (the card holds it, this copy is wiped)", out.keepInput)
        assertTrue(typed.all { it == '\u0000' })
        assertNull(out.result)
    }

    @Test fun anUnreachableServiceOffersSaveAnyway() = runBlocking {
        var stored = 0
        val first = KeyCardFlow.submit(req(), key.toCharArray(), force = false, check = { KeyCheck.Verdict.UNREACHABLE }, store = { stored++; true })
        assertEquals(KeyCardFlow.State.UNREACHABLE, first.state)
        assertEquals(0, stored)
        val anyway = KeyCardFlow.submit(req(), key.toCharArray(), force = true, check = { KeyCheck.Verdict.UNREACHABLE }, store = { v -> stored++; v.fill('\u0000'); true })
        assertEquals(KeyCardFlow.State.SAVED, anyway.state)
        assertEquals(1, stored)
        assertEquals(false, (anyway.result as SecretRequestResult.Stored).verified)
    }

    @Test fun aVaultFailureSaysSoAndKeepsTheTyping() = runBlocking {
        val typed = key.toCharArray()
        val out = KeyCardFlow.submit(req(), typed, force = false, check = { KeyCheck.Verdict.OK }, store = { false })
        assertEquals(KeyCardFlow.State.VAULT_FAILED, out.state)
        assertTrue(out.keepInput)
        assertTrue(typed.all { it == '\u0000' })
    }

    @Test fun theMaskShowsFourCharactersOnlyForALongKey() {
        assertEquals("••••9i0j", KeyCardFlow.mask(KeyCardFlow.lastFour(key.toCharArray())))
        assertNull("a key under 12 characters shows only ••••", KeyCardFlow.lastFour("abcd12345".toCharArray()))
        assertEquals("••••", KeyCardFlow.mask(null))
    }

    @Test fun theCheckIsACheapReadCall() {
        val p = KeyCheck.probeFor("OpenAI", null)!!
        assertEquals("https://api.openai.com/v1/models", p.url)
        assertEquals("GET", p.method)
        assertEquals("https://api.github.com/user", KeyCheck.probeFor("GitHub", null)!!.url)
        assertEquals("https://integrate.api.nvidia.com/v1/models", KeyCheck.probeFor("Nvidia", "integrate.api.nvidia.com")!!.url)
        assertNull("an unknown service is not checked", KeyCheck.probeFor("Mon outil", null))
        assertEquals(KeyCheck.Verdict.OK, KeyCheck.verdictOf(200))
        assertEquals(KeyCheck.Verdict.OK, KeyCheck.verdictOf(429))
        assertEquals(KeyCheck.Verdict.REJECTED, KeyCheck.verdictOf(401))
        assertEquals(KeyCheck.Verdict.REJECTED, KeyCheck.verdictOf(403))
        assertEquals(KeyCheck.Verdict.UNREACHABLE, KeyCheck.verdictOf(503))
        assertEquals(KeyCheck.Verdict.UNREACHABLE, KeyCheck.verdictOf(null))
    }

    @Test fun anUnansweredCardExpires() = runBlocking {
        val r = VaultCardBus.request(req(), timeoutMillis = 50)
        assertEquals(SecretRequestResult.Expired, r)
        assertTrue(VaultCardBus.pending.value.none { it.service == "Nvidia" })
        val out = RequestSecretTool { SecretRequestResult.Expired }.run(ToolCall("c2", RequestSecretTool.NAME, """{"service":"Nvidia","purpose":"x"}"""), ctx)
        assertTrue(out.content, out.content.contains("expired"))
    }

    @Test fun theAgentAsksWithTheCardNeverSendsThePersonToSettings() {
        assertTrue(KeyAskPolicy.sendsToSettings("Va dans Réglages › Coffre pour ajouter ta clé API Nvidia."))
        assertTrue(KeyAskPolicy.sendsToSettings("Open Settings and paste your API key there."))
        assertFalse(KeyAskPolicy.sendsToSettings("Ta clé Nvidia est enregistrée, je lance la génération."))
        val spec = RequestSecretTool { SecretRequestResult.Cancelled }.spec.description
        assertTrue(spec, spec.contains("Never send the person to Settings"))
    }
}
