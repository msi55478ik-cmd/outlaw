package com.jarves.mh.outlaw.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** OUTLAW 0.2.0 lot K2 « Créer pour moi »: the price first, nothing created without Oui, no real network call. */
@RunWith(RobolectricTestRunner::class)
class CreateServer020Test {
    private val types = """{"server_types":[
        {"name":"cx22","cores":2,"memory":4.0,"disk":40,"architecture":"x86","deprecated":false,"prices":[{"location":"nbg1","price_monthly":{"net":"3.79","gross":"4.5101"}}]},
        {"name":"cx32","cores":4,"memory":8.0,"disk":80,"architecture":"x86","prices":[{"location":"nbg1","price_monthly":{"gross":"8.2110"}}]},
        {"name":"cx11","cores":1,"memory":2.0,"disk":20,"architecture":"x86","prices":[{"location":"nbg1","price_monthly":{"gross":"1.00"}}]},
        {"name":"cax11","cores":2,"memory":4.0,"disk":40,"architecture":"arm","prices":[{"location":"nbg1","price_monthly":{"gross":"0.50"}}]}
    ]}"""

    private class Calls : HetznerApi.Http {
        val log = mutableListOf<String>()
        var types = ""
        override suspend fun call(method: String, url: String, token: String, body: String?): Pair<Int, String> {
            log += "$method $url"
            return when {
                token != "ok" -> 401 to "{}"
                url.endsWith("/ssh_keys") -> 201 to """{"ssh_key":{"id":7}}"""
                url.endsWith("/servers") -> 201 to """{"server":{"public_net":{"ipv4":{"ip":"198.51.100.9"}}}}"""
                else -> 200 to types
            }
        }
    }

    @Test fun thePriceIsShownBeforeAnyCreate() = runBlocking {
        val http = Calls().apply { types = this@CreateServer020Test.types }
        val flow = CreateServerFlow(HetznerApi(http))
        flow.price("ok")
        val shown = flow.state.value as CreateServerState.Priced
        assertEquals("cx22", shown.offer.type)
        assertEquals(451L, shown.offer.monthlyCents)
        assertTrue(http.log.none { it.startsWith("POST") })
    }

    @Test fun ouiCreatesExactlyTheShownOffer() = runBlocking {
        val http = Calls().apply { types = this@CreateServer020Test.types }
        val flow = CreateServerFlow(HetznerApi(http))
        flow.price("ok")
        val made = flow.confirm("ssh-ed25519 AAAAphone")
        assertEquals("198.51.100.9", made?.ip)
        assertEquals(RemoteTarget("root", "198.51.100.9"), made?.target)
        assertEquals(2, http.log.count { it.startsWith("POST") })
    }

    // Gauntlet R2 (code S4): a failed create says so, keeps no token, and can start over (no dead end).
    @Test fun aFailedCreateForgetsTheTokenAndCanStartOver() = runBlocking {
        val http = object : HetznerApi.Http {
            val log = mutableListOf<String>()
            override suspend fun call(method: String, url: String, token: String, body: String?): Pair<Int, String> {
                log += "$method $url"
                return if (method == "POST") 500 to "{}" else 200 to types
            }
        }
        val flow = CreateServerFlow(HetznerApi(http))
        flow.price("ok")
        assertNull(flow.confirm("ssh-ed25519 AAAAphone"))
        assertEquals(CreateServerState.Failed, flow.state.value)
        val kept = CreateServerFlow::class.java.getDeclaredField("token").apply { isAccessible = true }.get(flow)
        assertNull("the token is forgotten", kept)
        flow.cancel()
        assertEquals(CreateServerState.Idle, flow.state.value)
        val src = listOf(java.io.File("src/main/java/com/jarves/mh/ui/myagents/RemoteServer020.kt"), java.io.File("app/src/main/java/com/jarves/mh/ui/myagents/RemoteServer020.kt")).first { it.exists() }.readText()
        assertTrue(src.substringAfter("CreateServerState.Failed ->").substringBefore("\n        }").contains("V020_SERVER_CREATE_RETRY_TAG"))
    }

    @Test fun cancelMeansZeroCreateCalls() = runBlocking {
        val http = Calls().apply { types = this@CreateServer020Test.types }
        val flow = CreateServerFlow(HetznerApi(http))
        flow.price("ok"); flow.cancel()
        assertNull(flow.confirm("ssh-ed25519 AAAAphone"))
        assertTrue(http.log.none { it.startsWith("POST") })
        assertEquals(CreateServerState.Idle, flow.state.value)
    }

    @Test fun noConfirmWithoutAPriceAndARefusedTokenSaysSo() = runBlocking {
        val http = Calls().apply { types = this@CreateServer020Test.types }
        val flow = CreateServerFlow(HetznerApi(http))
        assertNull(flow.confirm("ssh-ed25519 AAAAphone"))
        flow.price("bad")
        assertEquals(CreateServerState.TokenRefused, flow.state.value)
        assertNull(flow.confirm("ssh-ed25519 AAAAphone"))
        assertTrue(http.log.none { it.startsWith("POST") })
    }

    @Test fun thereIsNoDefaultToken() = runBlocking {
        val http = Calls()
        val flow = CreateServerFlow(HetznerApi(http))
        flow.price("  ")
        assertTrue(http.log.isEmpty())
        val src = java.io.File(listOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory }, "java/com/jarves/mh/outlaw/remote/CreateServer.kt").readText()
        assertTrue(!Regex("token\\s*=\\s*\"[A-Za-z0-9]{20,}").containsMatchIn(src))
    }

    @Test fun priceLabelIsLocalised() {
        val o = ServerOffer("cx22", 2, 4, 40, 451, "EUR", "nbg1")
        assertTrue(o.monthlyLabel(java.util.Locale.FRANCE).replace('\u202f', ' ').replace('\u00a0', ' ').startsWith("4,51"))
    }
}
