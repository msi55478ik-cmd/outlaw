package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Scope 23 / MASTER_SPEC 1.6 — one item of the live todo list. */
data class TodoItem(val id: String, val text: String, val state: State) {
    enum class State { PENDING, IN_PROGRESS, DONE }
    val open: Boolean get() = state != State.DONE
}

/** The live todo list of each run (the Fil's checklist). Only the run's own `todo_write` calls change it. */
object TodoBoard {
    /** The Note title the Fil renders as a checklist ([TodoBoard.toJson] in the detail). */
    const val NOTE_TITLE = "outlaw.todo"
    private val lists = ConcurrentHashMap<String, List<TodoItem>>()

    fun get(runId: String): List<TodoItem> = lists[runId].orEmpty()
    fun set(runId: String, items: List<TodoItem>) { if (lists.size > 256) lists.clear(); lists[runId] = items }
    fun clear(runId: String) { lists.remove(runId) }

    fun toJson(items: List<TodoItem>): String = JSONArray().apply {
        items.forEach { put(JSONObject().put("id", it.id).put("text", it.text).put("state", it.state.name.lowercase())) }
    }.toString()

    fun parse(json: String): List<TodoItem> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val text = o.optString("text").trim()
            if (text.isEmpty()) return@mapNotNull null
            val state = when (o.optString("state").lowercase()) {
                "done", "completed", "complete" -> TodoItem.State.DONE
                "in_progress", "in-progress", "doing", "active" -> TodoItem.State.IN_PROGRESS
                else -> TodoItem.State.PENDING
            }
            TodoItem(o.optString("id").ifBlank { "${i + 1}" }, text.take(300), state)
        }.take(50)
    }.getOrDefault(emptyList())

    /** Plan mode's plan is the first todo list: every numbered or bulleted line of the plan text becomes an item. */
    fun fromPlan(plan: String): List<TodoItem> = plan.lines()
        .map { it.trim() }
        .filter { Regex("""^(\d+[.)]|[-*]|- \[[ xX]])\s+\S""").containsMatchIn(it) }
        .mapIndexed { i, l ->
            val done = l.startsWith("- [x]") || l.startsWith("- [X]")
            TodoItem("${i + 1}", l.replace(Regex("""^(\d+[.)]|- \[[ xX]]|[-*])\s+"""), "").take(300), if (done) TodoItem.State.DONE else TodoItem.State.PENDING)
        }
        .take(50)

    /** The reminder the loop gives the model every [REMIND_EVERY] steps while items are open; null when none is. */
    fun reminder(runId: String): String? {
        val open = get(runId).filter { it.open }
        if (open.isEmpty()) return null
        return "Rappel (liste de tâches) : il reste ${open.size} élément(s) ouvert(s) — " +
            open.joinToString("; ") { "[${it.id}] ${it.text}" } + ". Mets la liste à jour avec todo_write quand un élément avance."
    }

    const val REMIND_EVERY = 10
}

/** `todo_write(items[{id,text,state}])` — READ access: it only changes the run's own list, never the project. */
class TodoTool : Tool {
    override val spec = ToolSpec(
        name = NAME,
        description = "Write the whole live todo list of this task (replaces the previous one). Use it for any task with 3+ steps: " +
            "mark exactly one item in_progress while you work on it and done as soon as it is finished. The person sees the list live.",
        parametersSchema = """{"type":"object","properties":{"items":{"type":"array","items":{"type":"object","properties":{""" +
            """"id":{"type":"string"},"text":{"type":"string"},"state":{"type":"string","enum":["pending","in_progress","done"]}},""" +
            """"required":["text","state"]}}},"required":["items"]}""",
        access = ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) =
        ApprovalPreview(ApprovalKind.OTHER, "Liste de tâches", NAME)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val arr = runCatching { JSONObject(call.argumentsJson).optJSONArray("items") }.getOrNull()
            ?: return ToolOutcome("todo_write needs {\"items\":[{\"id\",\"text\",\"state\"}]}", "Liste de tâches invalide", isError = true)
        val items = TodoBoard.parse(arr.toString())
        TodoBoard.set(context.runId, items)
        val done = items.count { !it.open }
        val text = items.joinToString("\n") { "${mark(it.state)} [${it.id}] ${it.text}" }
        return ToolOutcome("Todo list updated ($done/${items.size} done):\n$text", "Tâches $done/${items.size}")
    }

    private fun mark(s: TodoItem.State) = when (s) { TodoItem.State.DONE -> "[x]"; TodoItem.State.IN_PROGRESS -> "[~]"; TodoItem.State.PENDING -> "[ ]" }

    companion object { const val NAME = "todo_write" }
}
