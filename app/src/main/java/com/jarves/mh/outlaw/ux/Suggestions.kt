package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.provider.ModelProvider
import org.json.JSONArray
import java.io.File

/**
 * HA 44 — 2-3 suggested replies after each answer (one tap instead of typing on a phone). Computed on the phone from
 * what the run did (structured, no extra model call): files changed → « lance les tests », tests passed → « commit »…
 */
object Suggestions {
    const val NOTE_TITLE = "outlaw.suggestions"

    fun after(end: RunEnd, toolNames: List<String>, filesChanged: Int, lastText: String): List<String> {
        val out = ArrayList<String>()
        val ranTests = toolNames.any { it == "shell" } && Regex("(?i)test|pytest|gradle|jest|vitest|cargo test").containsMatchIn(lastText)
        when (end) {
            RunEnd.FAILED, RunEnd.STEP_LIMIT, RunEnd.TIME_LIMIT -> { out += "Réessaie"; out += "Explique ce qui a bloqué" }
            RunEnd.PARKED -> out += "Continue"
            RunEnd.CANCELLED -> out += "Reprends"
            else -> {
                if (filesChanged > 0 && !ranTests) out += "Lance les tests"
                if (filesChanged > 0) out += "/review"
                if (filesChanged > 0 && (ranTests || end == RunEnd.VERIFIED)) out += "/commit"
                if (lastText.trimEnd().endsWith("?")) out.add(0, "Oui, vas-y")
                if (out.isEmpty()) out += "Continue"
            }
        }
        return out.distinct().take(3)
    }

    fun toJson(chips: List<String>): String = JSONArray(chips).toString()
    fun parse(json: String): List<String> = runCatching { JSONArray(json).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
}

/** HA 60 — code actions on a selection in the file viewer; the result comes back as a diff (a normal WRITE ask). */
object CodeActions {
    enum class Kind { EXPLAIN, FIX, IMPROVE }

    fun prompt(kind: Kind, path: String, startLine: Int, selection: String): String {
        val where = "$path:$startLine"
        val code = "```\n${selection.take(8000)}\n```"
        return when (kind) {
            Kind.EXPLAIN -> "Explique ce passage de $where, simplement, sans rien modifier :\n$code"
            Kind.FIX -> "Corrige les bugs de ce passage de $where (modifie le fichier ; la modification te sera demandée) :\n$code"
            Kind.IMPROVE -> "Améliore la lisibilité de ce passage de $where sans changer son comportement (modifie le fichier) :\n$code"
        }
    }
}

/** HA 69 — ✨ rewrite a vague prompt into a precise one with a (cheap) model; the person sees it before sending. */
object PromptEnhancer {
    private const val SYSTEM = "Tu réécris la demande d'un développeur pour un agent de code. Garde la langue de la demande. " +
        "Rends-la précise : objectif, fichiers ou zones concernés si on les devine, critères de fin, contraintes. " +
        "Réponds uniquement par la demande réécrite, sans préambule."

    suspend fun enhance(provider: ModelProvider, model: String, draft: String): String? {
        if (draft.isBlank()) return null
        val sb = StringBuilder()
        var failed = false
        provider.stream(ModelRequest(model, SYSTEM, listOf(ModelMessage.User(draft.take(4000))), emptyList(), maxOutputTokens = 600)).collect { e ->
            when (e) {
                is ModelEvent.TextDelta -> sb.append(e.text)
                is ModelEvent.Failed -> failed = true
                else -> Unit
            }
        }
        return if (failed) null else sb.toString().trim().ifBlank { null }
    }
}

/**
 * HA 76 — copy-paste bridge to a web chat when no API quota is left: a compact context to paste in the Gemini/ChatGPT
 * app, and the edits pasted back parsed into whole-file proposals the person reviews hunk by hunk before applying.
 */
object WebChatBridge {
    data class Proposal(val path: String, val newText: String)

    fun context(root: File, request: String, files: List<String>, maxChars: Int = 24_000): String = buildString {
        append("Tu aides sur un projet de code. Demande : ").append(request.trim()).append("\n\n")
        append("Réponds avec chaque fichier modifié en entier, au format :\nFILE: chemin/relatif\n```\ncontenu complet\n```\n\n")
        for (rel in files) {
            val f = Mentions.inside(root, rel) ?: continue
            if (!f.isFile) continue
            val text = runCatching { f.readText() }.getOrDefault("")
            if (length + text.length > maxChars) { append("(… autres fichiers omis)\n"); break }
            append("FILE: ").append(rel).append("\n```\n").append(text).append("\n```\n\n")
        }
    }

    private val BLOCK = Regex("""FILE:\s*(\S+)\s*\n```[^\n]*\n([\s\S]*?)\n```""")

    fun parse(pasted: String): List<Proposal> = BLOCK.findAll(pasted).map { Proposal(it.groupValues[1].trim(), it.groupValues[2] + "\n") }.toList()
}
