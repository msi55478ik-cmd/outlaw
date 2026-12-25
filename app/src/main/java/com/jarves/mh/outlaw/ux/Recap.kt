package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.RunEnd
import java.util.concurrent.ConcurrentHashMap

/**
 * HA 42 — the one-line recap shown when the person comes back (Poste card, notification, `@run`). Built locally from
 * the run's own events: no model call, no network.
 */
object Recap {
    data class Trace(val request: String, val steps: MutableList<String> = ArrayList(), var lastText: String = "", var files: MutableSet<String> = LinkedHashSet())

    private val byProject = ConcurrentHashMap<String, String>()
    private val traces = ConcurrentHashMap<String, Trace>()

    fun start(runId: String, request: String) { if (traces.size > 64) traces.clear(); traces[runId] = Trace(request) }
    fun trace(runId: String): Trace? = traces[runId]
    fun step(runId: String, line: String) { traces[runId]?.steps?.let { if (it.size < 200) it += line } }
    fun text(runId: String, t: String) { traces[runId]?.let { it.lastText = (it.lastText + t).takeLast(4000) } }
    fun files(runId: String, paths: List<String>) { traces[runId]?.files?.addAll(paths.take(50)) }
    fun stepStarted(runId: String) { traces[runId]?.lastText = "" }

    /** « Terminé · 3 fichiers modifiés (a.kt, b.kt…) · 7 étapes — <first sentence of the answer> ». */
    fun line(trace: Trace, end: RunEnd, endLabel: String): String {
        val files = trace.files.toList()
        val f = when (files.size) {
            0 -> null
            1 -> "1 fichier modifié (${files[0].substringAfterLast('/')})"
            else -> "${files.size} fichiers modifiés (" + files.take(2).joinToString(", ") { it.substringAfterLast('/') } + if (files.size > 2) "…)" else ")"
        }
        val first = trace.lastText.trim().split(Regex("(?<=[.!?])\\s")).firstOrNull()?.trim()?.take(140).orEmpty()
        return listOfNotNull(endLabel, f, if (trace.steps.isEmpty() || end == RunEnd.CANCELLED) null else "${trace.steps.size} actions", first.ifBlank { null })
            .joinToString(" · ")
    }

    fun remember(projectId: String, recap: String) { byProject[projectId] = recap }
    fun last(projectId: String): String? = byProject[projectId]
    fun forget(runId: String) { traces.remove(runId) }
}
