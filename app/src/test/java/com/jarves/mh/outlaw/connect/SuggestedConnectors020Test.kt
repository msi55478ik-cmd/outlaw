package com.jarves.mh.outlaw.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.0 lot I2: suggested connectors from the installed apps — declared packages only, never a broad permission. */
class SuggestedConnectors020Test {
    private fun manifest(): String {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        return File(main, "AndroidManifest.xml").readText()
    }

    @Test fun noBroadPackageVisibility() {
        val m = manifest()
        assertFalse(m.contains("QUERY_ALL_PACKAGES"))
        assertFalse("no <intent> MAIN/LAUNCHER query that would list every app", Regex("<queries>[\\s\\S]*android.intent.category.LAUNCHER[\\s\\S]*</queries>").containsMatchIn(m))
    }

    @Test fun everyAskedPackageIsDeclaredAndEveryDeclaredPackageIsInTheCatalogue() {
        val m = manifest()
        val declared = Regex("<package android:name=\"([^\"]+)\"").findAll(m).map { it.groupValues[1] }.toSet()
        val asked = SuggestedConnectors.PACKAGES.values.flatten().toSet()
        assertEquals(asked, declared)
        assertTrue(SuggestedConnectors.PACKAGES.keys.all { it.real })
    }

    @Test fun aSuggestedConnectorIsNotListedTwice() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/connect/ConnectorsScreen.kt").readText()
        assertTrue(src.contains("val rest = shown.filterNot { it.kind == ConnectCatalog.Kind.API && ConnectorId.of(it.key) in suggested }"))
    }

    @Test fun installedAndNotConnectedComeFirst() {
        val phone = setOf("com.Slack", "notion.id", "com.github.android", "com.whatsapp")
        val s = SuggestedConnectors.suggested(installed = { it in phone }, connected = { it == ConnectorId.GITHUB })
        assertEquals(listOf(ConnectorId.NOTION, ConnectorId.SLACK), s)
        assertTrue(SuggestedConnectors.suggested(installed = { false }, connected = { false }).isEmpty())
    }
}
