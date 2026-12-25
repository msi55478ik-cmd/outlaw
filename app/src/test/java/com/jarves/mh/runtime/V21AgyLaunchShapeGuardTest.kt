package com.jarves.mh.runtime

import com.jarves.mh.harness.AgyMode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v21 (critic v2j R4 S3, was R3 S5): a cheap guard for the agy launch parser. agy's network restarts (v2j) find agy's
 * processes by their argv ([AgyProcessReaper.launchesAgy]) and by the environment marker [RuntimeInstaller.process] adds
 * when that same parser says the command launches agy. A future launch shape the parser misses would silently lose BOTH.
 *
 * So every use of [RuntimeInstaller.AGY_GUEST_PATH] in the app's sources must be one of the shapes classified here, and
 * every launch shape is proven to parse as an agy launch. A new use (a new launcher, a script that names agy in the
 * middle, a path built another way) fails this test until its shape is added below with its proof.
 */
class V21AgyLaunchShapeGuardTest {
    private val agy = RuntimeInstaller.AGY_GUEST_PATH

    private enum class Shape {
        /** The constant itself, and the parser's own match on it. */
        DEFINITION,
        /** A file check on the installed binary (no process). */
        PATH_CHECK,
        /** argv[0] of a `listOf(...)` command. */
        ARGV_HEAD_LIST,
        /** argv[0] of a `buildList { add(...) ... }` command (the first add after the builder opens). */
        ARGV_HEAD_BUILD,
        /** The first word of a script run as `env bash -lc "<script>"` ([RuntimeInstaller] verifyGuest). */
        SHELL_SCRIPT_HEAD,
        /** The path handed to the MCP repository, which runs `listOf(agy) + args`. */
        MCP_AGY_PATH,
        /** v22-ag: argv[0] of the whole `return listOf(...)` of [agySlashReportCommand] (the /usage print run). */
        ARGV_HEAD_RETURN,
        /**
         * 0.2.1 engine updates: the NEW binary, still under its staged name beside agy, answers `--version` once (a few
         * seconds, through verifyGuest) before it replaces agy. It is not a turn: no network restart has to find it, and
         * when it fails the staged file is deleted. Only in RuntimeInstaller.kt, only `--version`.
         */
        STAGED_VERSION_CHECK,
    }

    private data class Use(val file: String, val line: Int, val code: String, val previousCode: String)

    private fun classify(use: Use): Shape? {
        val c = use.code
        val path = "(com\\.jarves\\.mh\\.runtime\\.)?(RuntimeInstaller\\.)?AGY_GUEST_PATH"
        return when {
            use.file == "RuntimeInstaller.kt" && c.matches(Regex("const val AGY_GUEST_PATH = \"/root/\\.local/bin/agy\"")) -> Shape.DEFINITION
            use.file == "AgyProcessReaper.kt" && c.startsWith("private fun isAgyBinary(word: String) = word == RuntimeInstaller.AGY_GUEST_PATH") -> Shape.DEFINITION
            Regex("GuestPaths\\.(canExecute|exists|isFile)\\(rootfs, $path\\)").containsMatchIn(c) ||
                Regex("File\\(rootfs, $path\\.removePrefix\\(\"/\"\\)\\)").containsMatchIn(c) -> Shape.PATH_CHECK
            // Critic R1 N3: the whole line is the argv list (an argument of a multi-line call), so `x + listOf(agy)`,
            // `wrap(listOf(agy))` or `listOf(agy) + y` are not taken for an argv whose head is agy.
            // Critic R2 N4: and it follows another argument of that call (`…,` on the line before), so the right side of a
            // `+` or the only argument of a wrapper call (`wrap(` on the line before) is not taken for argv either.
            Regex("^listOf\\($path(, \"[^\"]*\")*\\),?$").matches(c) && use.previousCode.endsWith(",") -> Shape.ARGV_HEAD_LIST
            Regex("^add\\($path\\)$").matches(c) && use.previousCode.endsWith("buildList {") -> Shape.ARGV_HEAD_BUILD
            Regex("\"\\$(\\{$path\\}|AGY_GUEST_PATH) ").containsMatchIn(c) &&
                Regex("^(if \\(agyInstalled\\) add\\()?\"\\$").containsMatchIn(c) -> Shape.SHELL_SCRIPT_HEAD
            use.file == "ToolsController.kt" && c.contains("isAgentInstalled(AgentKind.ANTIGRAVITY)) RuntimeInstaller.AGY_GUEST_PATH else null") -> Shape.MCP_AGY_PATH
            // v22-ag (beta-3 merge): the report run returns its whole argv; agy is its head, nothing is added before it.
            use.file == "RuntimeInstaller.kt" && c == "\"\${AGY_GUEST_PATH.substringBeforeLast('/')}/\${staged.name} --version\"," -> Shape.STAGED_VERSION_CHECK
            use.file == "AgySlash.kt" && Regex("^return listOf\\($path(, \"[^\"]*\")*\\)$").matches(c) -> Shape.ARGV_HEAD_RETURN
            else -> null
        }
    }

    private fun srcDir(): File = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    private fun isComment(trimmed: String) = trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")

    /**
     * The agy binary named in code: the constant, its path, the tarball's `…/antigravity` binary, or a bare `"agy"` as
     * argv[0] (all three are agy to [AgyProcessReaper]; critic R1 N3). A log tag `"agy"` is not a command.
     */
    private fun namesAgyBinary(code: String) = code.contains("AGY_GUEST_PATH") || code.contains("/.local/bin/agy") ||
        code.contains("/antigravity\"") || Regex("(listOf|add|arrayOf)\\(\"agy\"").containsMatchIn(code)

    private fun uses(): List<Use> = srcDir().walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
        val lines = file.readLines()
        lines.mapIndexedNotNull { index, raw ->
            val code = raw.trim()
            if (isComment(code) || !namesAgyBinary(code)) return@mapIndexedNotNull null
            val previous = lines.take(index).map(String::trim).lastOrNull { it.isNotEmpty() && !isComment(it) }.orEmpty()
            Use(file.name, index + 1, code, previous)
        }
    }.toList()

    @Test
    fun everyUseOfTheAgyPathIsAClassifiedShape() {
        val all = uses()
        assertTrue("the scan found the agy launches (${all.size} uses)", all.size >= 10)
        val unknown = all.filter { classify(it) == null }
        assertTrue(
            "agy path used in a shape this guard does not know; add it with the proof that AgyProcessReaper.launchesAgy " +
                "matches it (else agy's network restart loses the process):\n" + unknown.joinToString("\n") { "${it.file}:${it.line}: ${it.code}" },
            unknown.isEmpty(),
        )
        val shapes = all.groupBy { classify(it)!! }
        // The launch shapes this release has; each one is proven below.
        assertTrue(shapes.containsKey(Shape.ARGV_HEAD_LIST))
        assertTrue(shapes.containsKey(Shape.ARGV_HEAD_BUILD))
        assertTrue(shapes.containsKey(Shape.SHELL_SCRIPT_HEAD))
    }

    @Test
    fun everyLaunchShapeParsesAsAnAgyLaunch() {
        // ARGV_HEAD_LIST / ARGV_HEAD_BUILD / MCP_AGY_PATH: agy is argv[0].
        assertTrue(AgyProcessReaper.launchesAgy(listOf(agy)))
        assertTrue(AgyProcessReaper.launchesAgy(listOf(agy, "models")))
        assertTrue(AgyProcessReaper.launchesAgy(listOf(agy, "mcp", "list")))
        // The turn launches themselves, every mode, hook-gated or not.
        for (mode in AgyMode.values()) {
            for (gated in listOf(false, true)) {
                val command = antigravityCommand("gemini-3.8-flash-medium", "medium", "conv-1", mode, hookGated = gated)
                assertEquals(agy, command.first())
                assertTrue("$mode gated=$gated", AgyProcessReaper.launchesAgy(command))
            }
        }
        // ARGV_HEAD_RETURN: the /usage report run (v22-ag) is an agy launch too, so a network restart finds it.
        val report = agySlashReportCommand("/usage")
        assertEquals(agy, report.first())
        assertTrue(report.toString(), AgyProcessReaper.launchesAgy(report))
        // SHELL_SCRIPT_HEAD: verifyGuest runs `env bash -lc "<script>"`.
        val scripts = LinuxHealthChecks.commands(agyInstalled = true, agySignedIn = true, openCodeInstalled = true).filter { agy in it } +
            "$agy --version"
        assertTrue(scripts.isNotEmpty())
        scripts.forEach { script -> assertTrue(script, AgyProcessReaper.launchesAgy(listOf("/usr/bin/env", "bash", "-lc", script))) }
    }

    @Test
    fun theGuardRejectsAShapeTheParserWouldMiss() {
        // The guard itself: a launcher that names agy anywhere but at the head of argv or of the script is unknown.
        val bad = listOf(
            Use("X.kt", 1, "val cmd = listOf(\"sh\", \"-c\", \"cd /w; \" + RuntimeInstaller.AGY_GUEST_PATH)", ""),
            Use("X.kt", 2, "add(RuntimeInstaller.AGY_GUEST_PATH)", "add(\"nice\")"),
            Use("X.kt", 3, "val script = \"cd /w && \${RuntimeInstaller.AGY_GUEST_PATH} models\"", ""),
            Use("X.kt", 4, "val p = \"/root/.local/bin/agy\"", ""),
            // Critic R1 N3: agy inside a list that is not argv's head.
            Use("X.kt", 5, "listOf(\"sh\", \"-c\") + listOf(RuntimeInstaller.AGY_GUEST_PATH),", ""),
            Use("X.kt", 6, "wrap(listOf(RuntimeInstaller.AGY_GUEST_PATH)),", ""),
            Use("X.kt", 7, "listOf(RuntimeInstaller.AGY_GUEST_PATH) + extra,", ""),
            Use("X.kt", 8, "listOf(\"/opt/agy/antigravity\", \"models\"),", ""),
            // Critic R2 N4: the same list on its own line, after a `+` or as a wrapper's argument.
            Use("X.kt", 9, "listOf(RuntimeInstaller.AGY_GUEST_PATH),", "listOf(\"sh\", \"-c\") +"),
            Use("X.kt", 10, "listOf(RuntimeInstaller.AGY_GUEST_PATH),", "wrap("),
        )
        // The launcher-argument shape itself is known.
        assertEquals(Shape.ARGV_HEAD_LIST, classify(Use("X.kt", 11, "listOf(RuntimeInstaller.AGY_GUEST_PATH, \"models\"),", "env,")))
        // The return shape is known only in AgySlash.kt, and only as a whole argv.
        assertEquals(Shape.ARGV_HEAD_RETURN, classify(Use("AgySlash.kt", 12, "return listOf(RuntimeInstaller.AGY_GUEST_PATH, \"--print\", \"/usage\")", "}")))
        assertEquals(null, classify(Use("X.kt", 13, "return listOf(RuntimeInstaller.AGY_GUEST_PATH, \"--print\")", "}")))
        assertEquals(null, classify(Use("AgySlash.kt", 14, "return listOf(RuntimeInstaller.AGY_GUEST_PATH) + extra", "}")))
        // 0.2.1: the staged binary's `--version` is known only in RuntimeInstaller.kt, and only as that exact check.
        val staged = "\"\${AGY_GUEST_PATH.substringBeforeLast('/')}/\${staged.name} --version\","
        assertEquals(Shape.STAGED_VERSION_CHECK, classify(Use("RuntimeInstaller.kt", 15, staged, "proot,")))
        assertEquals(null, classify(Use("X.kt", 16, staged, "proot,")))
        assertEquals(null, classify(Use("RuntimeInstaller.kt", 17, staged.replace("--version", "-p hi"), "proot,")))
        listOf(
            "listOf(\"agy\", \"models\")",
            "add(\"agy\")",
            "val bin = \"/opt/x/antigravity\"",
        ).forEach { assertTrue("the scan sees it: $it", namesAgyBinary(it)) }
        assertFalse("a log tag is not agy", namesAgyBinary("AgentDiagnostics.log(context, \"agy\", line)"))
        bad.forEach { assertEquals(it.code, null, classify(it)) }
    }
}
