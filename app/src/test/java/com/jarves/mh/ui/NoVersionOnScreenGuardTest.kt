package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 (Guest 2026-10-27 01:36 « Il y a le numéro de version partout », 01:38 « Enlève le numéro de version
 * partout »): no screen shows a version number — not Outlaw's, not an engine's, not a Studio revision — and À propos is
 * no exception. The version stays internal (update check, crash log, the copied diagnostic card).
 *
 * The one agreed exception (Guest 2 Nov, engine updates: « chaque moteur affiche sa version »): an installed engine's own
 * number in the « Tous les moteurs » list, through engineInstalledVersion — pinned to that list by V021EngineVersionTest.
 * Outlaw's version and an update's number stay off every screen (the tests below are unchanged).
 *
 * 0.2.2 n°3 (Guest's screenshot of Moteurs › Antigravity, « Version 1.4.12 · À jour » / « 1.4.12 → 1.4.15 »): the allow-list
 * is EXACTLY the engines list (EngineRow.kt, engineInstalledVersion) and the engine page's version row
 * (EngineVersionRow.kt). Every other file of ui/ is still checked by every test below; Outlaw's own version stays out.
 */
class NoVersionOnScreenGuardTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val ui = File(main, "java/com/jarves/mh/ui")

    /** The only lines in ui/ that may name BuildConfig.VERSION_NAME: it feeds the update check and the diagnostic card. */
    private val internalUses = listOf(
        Regex("""updates: UpdatesUi = UpdatesUi\(versionName = BuildConfig\.VERSION_NAME\)"""),
        Regex("""^\s*versionName = com\.jarves\.mh\.BuildConfig\.VERSION_NAME,$"""),
        Regex("""internal fun cardLogText\(.*version: String = BuildConfig\.VERSION_NAME\)"""),
        Regex("""^\s*/?\*.*"""),
    )

    @Test fun `the app version reaches no screen`() {
        val bad = ui.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> "VERSION_NAME" in l && internalUses.none { it.containsMatchIn(l) } }
                .map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }.toList()
        assertTrue("VERSION_NAME shown on screen:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `no text or string resource in the UI is fed a version`() {
        val fed = Regex("""\b(stringResource|Text|str)\([^\n]*(\bversionName\b|\bVERSION_NAME\b|Pins?\.VERSION\b|\.latestVersion\b|\.installedVersion\b|\bstate\.version\b|\bupdateTo\b|\bavailableVersion\b|"v\$)""")
        val bad = ui.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> fed.containsMatchIn(l) && !l.trimStart().startsWith("//") && !l.trimStart().startsWith("*") }
                .map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }.toList()
        assertTrue("a version is put on screen:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    /** AUDIT C #16: an engine's update was « Mise à jour 2.4.1 » (engine_state_update fed updateTo). */
    @Test fun `an update is announced without its number`() {
        val row = File(ui, "engines/EngineRow.kt").readText()
        assertTrue(row.contains("if (row.updateTo != null) parts += stringResource(R.string.f3_update_available)"))
    }

    @Test fun `no message anywhere in the app is formatted with a version`() {
        val fed = Regex("""\b(stringResource|str|getString)\(R\.string\.[a-z0-9_]+,[^\n]*(\b[A-Z_]*VERSION\b|\b\w*[vV]ersion\w*\b|"v\$)""")
        val bad = File(main, "java").walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> fed.containsMatchIn(l) && !l.trimStart().startsWith("//") && !l.trimStart().startsWith("*") }
                .map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }.toList()
        assertTrue("a message is formatted with a version:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `no string in the 7 locales carries a version number`() {
        val word = mapOf(
            "values" to Regex("""(?i)\bversion\s*%"""), "values-fr" to Regex("""(?i)\bversion\s*%"""),
            "values-es" to Regex("""(?i)versión\s*%"""), "values-ru" to Regex("""(?i)верси[яиюей]\s*%"""),
            "values-zh" to Regex("""版本\s*%"""), "values-hi" to Regex("""संस्करण\s*%"""), "values-ar" to Regex("""الإصدار\s*%"""),
        )
        val literal = Regex("""(?<![\d.])\d+\.\d+\.\d+(?![\d.])""")
        val prefixed = Regex("""(?<![A-Za-z])v%\d\$[sd]""")
        val bad = word.flatMap { (dir, w) ->
            File(main, "res/$dir").listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { f ->
                Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText())
                    .filter { m -> val v = m.groupValues[2]; w.containsMatchIn(v) || literal.containsMatchIn(v) || prefixed.containsMatchIn(v) }
                    .map { m -> "$dir/${f.name} ${m.groupValues[1]}: ${m.groupValues[2].take(80)}" }.toList()
            }
        }
        assertTrue("strings carrying a version:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
