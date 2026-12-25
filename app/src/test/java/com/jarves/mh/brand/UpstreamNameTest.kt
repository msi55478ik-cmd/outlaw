package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane B (débrander): no upstream product name (Mobile Harness, PocketDev, techjarves) is left in
 * a string resource or a Kotlin string literal the app can show, write or send. Comments, package names and the
 * « DeepSeek Harness » is NOT upstream branding: it is DeepSeek AI's own agent (dsh, github.com/deepseek-ai/deepseek-harness)
 * and keeps its product name, like « Claude Code ». The lowercase internal ids (`pocketdev-*-arm64` bundles, `.pocketdev/`, `POCKETDEV_` markers) are not scanned on purpose.
 */
class UpstreamNameTest {
    private val pattern = Regex("Mobile ?Harness|Mobile-Harness|Pocket ?Dev|techjarves|mobile-harness")

    /** Each entry is a literal that keeps an upstream name for a stated reason. */
    private val allowlist = mapOf(
        "Mobile Harness (base d’Outlaw)" to "licences row: the MIT notice of the upstream base must name it",
        "Resuming Mobile Harness setup" to "RuntimeSetupScreen matches both the upstream and the Outlaw setup line",
        "# Pocket Dev project" to "RuntimeInstaller.LEGACY_README: detects the upstream placeholder to replace it",
        "<title>Pocket Dev</title>" to "RuntimeInstaller.LEGACY_INDEX: detects the upstream placeholder to replace it",
    )

    private val module: File = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test
    fun noUpstreamNameInStringResources() {
        val hits = module.resolve("res").walkTopDown()
            .filter { it.isFile && it.extension == "xml" && it.parentFile?.name?.startsWith("values") == true }
            .flatMap { file -> file.readLines().mapIndexedNotNull { i, line -> if (pattern.containsMatchIn(line)) "${file.path}:${i + 1}: ${line.trim()}" else null } }
            .toList()
        assertEquals("upstream names in res/values*: $hits", emptyList<String>(), hits)
    }

    @Test
    fun noUpstreamNameInKotlinStringLiterals() {
        val hits = mutableListOf<String>()
        module.resolve("java").walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            for ((line, literal) in kotlinStringLiterals(file.readText())) {
                if (!pattern.containsMatchIn(literal)) continue
                if (allowlist.keys.any { literal.contains(it) }) continue
                hits += "${file.name}:$line: ${literal.take(120)}"
            }
        }
        assertEquals("upstream names in Kotlin literals: $hits", emptyList<String>(), hits)
    }

    @Test
    fun manifestUsesOutlawThemeAndAppIdPlaceholders() {
        val manifest = module.resolve("AndroidManifest.xml").readText()
        assertTrue(manifest.contains("@style/Theme.Outlaw\""))
        assertFalse(pattern.containsMatchIn(manifest))
    }

    @Test
    fun scannerSeesLiteralsNotComments() {
        val src = "// PocketDev comment\nval a = \"Mobile Harness\" /* DeepSeek Harness */\nval b = \"\"\"techjarves\"\"\"\nval c = '\"'"
        val literals = kotlinStringLiterals(src).map { it.second }
        assertEquals(listOf("Mobile Harness", "techjarves"), literals)
    }

    companion object {
        /** A small Kotlin lexer: string and raw-string literals with their line, skipping comments and char literals. */
        fun kotlinStringLiterals(src: String): List<Pair<Int, String>> {
            val out = mutableListOf<Pair<Int, String>>()
            var i = 0
            var line = 1
            val n = src.length
            while (i < n) {
                when {
                    src.startsWith("//", i) -> { val j = src.indexOf('\n', i); i = if (j < 0) n else j }
                    src.startsWith("/*", i) -> {
                        val j = src.indexOf("*/", i + 2).let { if (it < 0) n else it }
                        line += src.substring(i, j).count { it == '\n' }; i = minOf(n, j + 2)
                    }
                    src.startsWith("\"\"\"", i) -> {
                        var j = src.indexOf("\"\"\"", i + 3).let { if (it < 0) n else it }
                        while (j + 3 < n && src[j + 3] == '"') j++
                        out += line to src.substring(i + 3, j)
                        line += src.substring(i, j).count { it == '\n' }; i = minOf(n, j + 3)
                    }
                    src[i] == '\'' -> {
                        val close = src.indexOf('\'', if (src.getOrNull(i + 1) == '\\') i + 3 else i + 2)
                        i = if (close < 0) i + 1 else close + 1
                    }
                    src[i] == '"' -> {
                        val sb = StringBuilder(); var j = i + 1
                        while (j < n && src[j] != '"' && src[j] != '\n') {
                            if (src[j] == '\\' && j + 1 < n) { sb.append(src, j, j + 2); j += 2 } else { sb.append(src[j]); j++ }
                        }
                        out += line to sb.toString(); i = j + 1
                    }
                    else -> { if (src[i] == '\n') line++; i++ }
                }
            }
            return out
        }
    }
}
