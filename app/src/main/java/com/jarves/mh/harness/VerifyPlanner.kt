package com.jarves.mh.harness

import org.json.JSONObject
import java.io.File

/**
 * The "verify" half of plan -> act -> verify -> fix (0.3): picks the cheapest command that proves
 * a change works in this project, and turns a failed run into a precise fix request for the agent.
 * Pure logic, no Android: unit-tested on the JVM.
 */
object VerifyPlanner {
    const val MAX_AUTO_FIXES = 2
    private const val NPM_DEFAULT_TEST = "no test specified"

    /** Detects a verify command from the project root, or null when nothing sensible exists. */
    fun detect(root: File): String? {
        if (!root.isDirectory) return null
        val names = root.list()?.toSet().orEmpty()
        fun read(name: String) = File(root, name).takeIf { it.isFile && it.length() < 512 * 1024 }?.readText()
        return detectFrom(
            names = names,
            packageJson = if ("package.json" in names) read("package.json") else null,
            pyproject = if ("pyproject.toml" in names) read("pyproject.toml") else null,
            requirements = if ("requirements.txt" in names) read("requirements.txt") else null,
            makefile = if ("Makefile" in names) read("Makefile") else null,
            hasTestsDir = "tests" in names || "test" in names,
        )
    }

    fun detectFrom(
        names: Set<String>,
        packageJson: String? = null,
        pyproject: String? = null,
        requirements: String? = null,
        makefile: String? = null,
        hasTestsDir: Boolean = false,
    ): String? {
        if (packageJson != null) {
            val scripts = runCatching { JSONObject(packageJson).optJSONObject("scripts") }.getOrNull()
            val runner = when {
                "pnpm-lock.yaml" in names -> "pnpm"
                "yarn.lock" in names -> "yarn"
                "bun.lockb" in names || "bun.lock" in names -> "bun"
                else -> "npm"
            }
            val script = listOf("test", "typecheck", "check", "build", "lint").firstOrNull { name ->
                val body = scripts?.optString(name).orEmpty()
                body.isNotBlank() && !(name == "test" && body.contains(NPM_DEFAULT_TEST)) && !body.contains("--watch")
            }
            if (script != null) {
                return when (runner) {
                    "npm" -> if (script == "test") "npm test --silent" else "npm run $script --silent"
                    "yarn" -> "yarn -s $script"
                    else -> "$runner run $script"
                }
            }
            if ("tsconfig.json" in names) return "npx --no-install tsc --noEmit"
        }
        if ("Cargo.toml" in names) return "cargo check --quiet"
        if ("go.mod" in names) return "go vet ./... && go test ./..."
        val python = pyproject != null || requirements != null || "setup.py" in names
        if (python) {
            val usesPytest = hasTestsDir || pyproject?.contains("pytest") == true || requirements?.contains("pytest") == true ||
                "pytest.ini" in names || "conftest.py" in names
            return if (usesPytest) "python3 -m pytest -q -x" else "python3 -m compileall -q ."
        }
        if (makefile != null && Regex("(?m)^test\\s*:").containsMatchIn(makefile)) return "make test"
        // Gradle/Android: a full build takes minutes on a phone; Outlaw's own Android panel covers it.
        return null
    }

    /**
     * Keeps what a fixer needs from a long log: the last lines, plus earlier lines that look like
     * errors (file:line, "error", "FAILED", tracebacks), within [maxChars].
     */
    fun focusLog(log: String, maxChars: Int = 3_500): String {
        val clean = log.replace(Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]"), "").trimEnd()
        if (clean.length <= maxChars) return clean
        val lines = clean.lines()
        val errorLike = Regex("(?i)(error|failed|failure|exception|traceback|assert|\\.(kt|ts|tsx|js|py|rs|go):\\d+)")
        val tail = ArrayDeque<String>()
        var used = 0
        for (line in lines.asReversed()) {
            if (used + line.length + 1 > maxChars * 2 / 3) break
            tail.addFirst(line); used += line.length + 1
        }
        val head = lines.dropLast(tail.size).filter { errorLike.containsMatchIn(it) }
            .map { it.take(300) }
            .fold(mutableListOf<String>()) { acc, line ->
                if (acc.sumOf { it.length + 1 } + line.length + 1 <= maxChars - used - 40) acc += line
                acc
            }
        return buildString {
            if (head.isNotEmpty()) { head.forEach(::appendLine); appendLine("…") }
            append(tail.joinToString("\n"))
        }
    }

    /** The request sent to the agent after a failed check (kept in English: it is for the agent). */
    fun fixPrompt(command: String, exitCode: Int, log: String, attempt: Int): String = buildString {
        appendLine("Automatic verification failed (attempt $attempt of $MAX_AUTO_FIXES).")
        appendLine("Command: `$command` exited with code $exitCode.")
        appendLine("Output (trimmed):")
        appendLine("```")
        appendLine(focusLog(log))
        appendLine("```")
        append("Find the root cause and fix it with the smallest correct change. Do not weaken or delete tests to make them pass. ")
        append("When done, say in one line what was wrong.")
    }
}
