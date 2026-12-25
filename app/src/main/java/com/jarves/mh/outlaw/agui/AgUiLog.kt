package com.jarves.mh.outlaw.agui

import com.jarves.mh.outlaw.core.EngineEvent
import java.io.File

/**
 * 0.2.5 item 7: each native run also written as AG-UI JSON lines in the project (`.outlaw/agui/<runId>.jsonl`), so an
 * AG-UI client (CopilotKit, a desktop viewer) can replay what the agent did. Bounded: 2 MB per run, the 20 newest runs.
 */
object AgUiLog {
    const val DIR = ".outlaw/agui"
    const val MAX_BYTES = 2L * 1024 * 1024
    const val KEEP_RUNS = 20

    private val adapters = HashMap<String, EngineEventAdapter>()

    @Synchronized
    fun write(workspace: File, threadId: String, event: EngineEvent) {
        if (!workspace.isDirectory) return
        val runId = event.runId
        val adapter = adapters.getOrPut(runId) { EngineEventAdapter(threadId) }
        val lines = adapter.map(event)
        if (event is EngineEvent.RunEnded) adapters.remove(runId)
        if (lines.isEmpty()) return
        val dir = File(workspace, DIR).apply { mkdirs() }
        val f = File(dir, runId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".jsonl")
        if (f.length() > MAX_BYTES) return
        if (event is EngineEvent.RunStarted) prune(dir)
        f.appendText(lines.joinToString("") { it.toJson().toString() + "\n" })
    }

    private fun prune(dir: File) {
        val runs = dir.listFiles { x -> x.name.endsWith(".jsonl") }?.sortedByDescending { it.lastModified() } ?: return
        runs.drop(KEEP_RUNS - 1).forEach { it.delete() }
    }
}
