package com.jarves.mh.ui.engines

import androidx.compose.ui.graphics.vector.PathParser
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2e: the Hermes Agent and OpenClaw marks. aapt stores one resource string in at most 32 767 bytes and writes
 * « STRING_TOO_LARGE » instead (then Compose fails on « Unknown command for: R »): every path stays under the cap and parses.
 */
class EnginesB2LogoTest {
    private fun res(rel: String): File = listOf(File("src/main/res/$rel"), File("app/src/main/res/$rel")).first { it.exists() }

    @Test fun everyPathFitsAaptsStringCapAndParses() {
        for (name in listOf("drawable/logo_hermes_agent.xml", "drawable/logo_openclaw.xml")) {
            val paths = Regex("""android:pathData="([^"]+)"""").findAll(res(name).readText()).map { it.groupValues[1] }.toList()
            assertTrue("$name has no path", paths.isNotEmpty())
            paths.forEach { d ->
                val bytes = d.toByteArray(Charsets.UTF_8).size
                assertTrue("$name: a path of $bytes bytes", bytes < 32_767)
                assertTrue("$name: path parses", PathParser().parsePathString(d).toNodes().isNotEmpty())
            }
        }
    }
}
