package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 (Guest 2026-10-27 01:36 « … et linux prêt aussi »): no « Linux prêt » / « Système prêt » label or badge
 * anywhere — header, drawer, Réglages, TalkBack. Ready is the normal state; only a Linux that still needs something
 * (« Préparation », an error, an install button) may be said.
 */
class NoLinuxReadyLabelGuardTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val locales = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")

    private fun strings(dir: String): Map<String, String> =
        File(main, "res/$dir").listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { f ->
            Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText())
                .map { it.groupValues[1] to it.groupValues[2] }.toList()
        }.toMap()

    /** v23-int: strict again — F1's home landed without its « Linux prêt » line, so obs_linux_ready is gone too. */
    @Test fun `no screen draws a ready line`() {
        val users = File(main, "java").walkTopDown().filter { it.extension == "kt" && "R.string.obs_linux_ready" in it.readText() }.map { it.name }.toList()
        assertTrue("obs_linux_ready used by $users", users.isEmpty())
    }

    @Test fun `no ready label key exists in any locale`() {
        val key = Regex("""(linux|system|ubuntu)_ready""")
        for (dir in locales) {
            val bad = strings(dir).keys.filter { key.containsMatchIn(it) }
            assertTrue("$dir still has ready labels: $bad", bad.isEmpty())
        }
    }

    @Test fun `no short ready badge in English or French`() {
        val en = Regex("""(?i)^\s*(linux|ubuntu|system)\s+(is\s+)?ready\s*$""")
        val fr = Regex("""(?i)^\s*(linux|ubuntu|système)\s+(est\s+)?prête?\s*$""")
        val bad = strings("values").filterValues { en.containsMatchIn(it) }.keys + strings("values-fr").filterValues { fr.containsMatchIn(it) }.keys
        assertTrue("ready badges: $bad", bad.isEmpty())
    }

    @Test fun `the chat header and the drawer gear say nothing when Linux is ready`() {
        val ui = File(main, "java/com/jarves/mh/ui/obsidian")
        val header = File(ui, "ObsidianChrome.kt").readText().substringAfter("fun ObsidianHeader(").substringBefore(") {")
        assertFalse("ObsidianHeader takes no Linux state", "linuxReady" in header)
        val drawer = File(ui, "ObsidianDrawer.kt").readText()
        assertTrue("the gear's state is only the not-ready one", "if (ui.linuxReady) null else stringResource(R.string.obs_bento_linux_wait)" in drawer)
    }
}
