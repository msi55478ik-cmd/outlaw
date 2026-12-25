package com.jarves.mh.outlaw.run

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * beta-4 F3 (Guest 2026-10-27 01:35 « Non je t'ai dit d'enlever »): the whole « Réseau et données » section is gone —
 * Mode Sobre, Météo réseau, Données utilisées par Outlaw, Remettre à zéro and its footer — and so is the economy that
 * followed a metered network on its own (2.2 copy cut): nothing stays silently on. A 4G phone behaves like a Wi-Fi one.
 */
class NoSobreTest {
    @Before fun reset() = Autonomy.resetForTest()
    @After fun after() = Autonomy.resetForTest()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun aMeteredNetworkChangesNothing() {
        Autonomy.update(DeviceConditions(online = true, unmetered = false, charging = false, batteryPercent = 40))
        assertTrue("images still go to the model on 4G", Autonomy.weather.allowImages())
        assertEquals(100_000, Autonomy.weather.maxOutputTokens(100_000))
        val spec = RunSpec("r1", EngineId.OUTLAW, "p", "c-r1", "do r1", com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER, emptySet())
        val s = RunStatus(spec, RunState.QUEUED)
        assertEquals("no Wi-Fi nor charger is added to a run that did not ask for it", Admission.Start, Autonomy.queue.admit(s, listOf(s)))
    }

    @Test fun noSobreNorNetworkSectionIsLeftInTheSources() {
        val code = File(main, "java").walkTopDown().filter { it.extension == "kt" }.map { it.readText() }.joinToString("\n")
        for (gone in listOf("var sobre", "val sobre", "fun setSobre", "fun saveSobre", "PREF_SOBRE", "meteredEconomy", "NetworkDataGroup", "NetworkDataUi", "autonomy_weather")) {
            assertFalse("« $gone » is back", gone in code)
        }
    }

    @Test fun noSobreNorNetworkStringInAnyLocale() {
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = File(main, "res/$dir").listFiles { f -> f.extension == "xml" }.orEmpty().joinToString("\n") { it.readText() }
            val keys = Regex("""<string name="([^"]+)"""").findAll(xml).map { it.groupValues[1] }.toList()
            val bad = keys.filter { Regex("""(sobre|s4_sec_network|s4_net_|data_used|network_weather|autonomy_weather)""").containsMatchIn(it) }
            assertTrue("$dir: $bad", bad.isEmpty())
        }
        val fr = File(main, "res/values-fr").listFiles { f -> f.extension == "xml" }.orEmpty().joinToString("\n") { it.readText() }
        for (gone in listOf("Mode Sobre", "Météo réseau", "Données utilisées", "Réseau et données", "attendent le Wi-Fi")) {
            assertFalse("« $gone » is back in French", gone in fr)
        }
    }
}
