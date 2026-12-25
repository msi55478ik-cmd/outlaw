package com.jarves.mh.runtime

/**
 * Parses the human-readable output of `agy models` (the Antigravity CLI has no JSON flag).
 *
 * Observed with agy 1.3.4 when signed out (exit status 0!):
 *   Fetching available models...
 *   Error: Please sign in to view available models. Launch the CLI without arguments to sign in.
 * When signed in, the CLI prints an "Available models:" header followed by one model per line.
 * The exact per-line layout is not documented, so this parser accepts bullets, markers and
 * display names around the id and only keeps tokens shaped like model ids
 * (lowercase, starting with a letter, at least one '-', '.' or '_' separator).
 */
object AntigravityModelParser {
    class SignInRequiredException : IllegalStateException("Antigravity sign-in required to list models")

    private val ansi = Regex("\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007]*(?:\\u0007|\\u001B\\\\))")
    private val modelId = Regex("^[a-z][a-z0-9]*(?:[-._][a-z0-9]+)+$")
    private val token = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    private val header = Regex("(?i)available models\\s*:")
    private val signIn = Regex("(?i)(please sign in|sign in to|not signed in|not logged in|log ?in required|unauthenticated|authentication required)")
    private val noise = setOf("e.g", "i.e", "etc.", "v1.0")

    fun parse(rawOutput: String): List<String> {
        val lines = rawOutput.replace(ansi, "").replace("\r", "\n").lines()
        val headerIndex = lines.indexOfFirst { header.containsMatchIn(it) }
        val candidates = mutableListOf<String>()
        if (headerIndex >= 0) {
            // Same-line form, e.g. "...; available models: a, b, c"
            val rest = lines[headerIndex].substring(header.find(lines[headerIndex])!!.range.last + 1)
            rest.split(',', ';').forEach { piece -> firstModelId(piece)?.let(candidates::add) }
            lines.drop(headerIndex + 1).forEach { line -> firstModelId(line)?.let(candidates::add) }
        } else {
            lines.forEach { line ->
                if (line.trimStart().startsWith("Error", ignoreCase = true)) return@forEach
                firstModelId(line)?.let(candidates::add)
            }
        }
        val models = candidates.distinct()
        if (models.isEmpty() && signIn.containsMatchIn(rawOutput)) throw SignInRequiredException()
        return models
    }

    private fun firstModelId(line: String): String? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("Error", ignoreCase = true) || trimmed.startsWith("Usage", ignoreCase = true)) return null
        if (trimmed.contains("://")) return null
        return token.findAll(trimmed)
            .map { it.value.trimEnd('.', '-', '_') }
            .firstOrNull { it.matches(modelId) && it !in noise }
    }
}
