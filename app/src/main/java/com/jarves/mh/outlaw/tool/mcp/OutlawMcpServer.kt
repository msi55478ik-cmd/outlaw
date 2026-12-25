package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONObject

/** What the app provides behind Outlaw's own MCP tools (the andon card, the data meter, the network state). */
interface OutlawMcpHost {
    /** Shows the question as a card with [choices] (empty = free text); the person's answer, or null (no answer, stop). */
    suspend fun askUser(question: String, choices: List<String>): String?

    /**
     * 0.2.5 (CopilotKit / AG-UI human in the loop): a plan as [steps] the person ticks; the answer names the chosen and
     * skipped steps (AndonProtocol.stepsAnswer), or null. A host without a steps card asks the plain question.
     */
    suspend fun askSteps(question: String, steps: List<String>): String? = askUser(question, steps)

    /** Shows an information card in the Fil (no answer expected). */
    suspend fun showCard(title: String, body: String)

    /** Today's mobile data: {"usedBytes", "budgetBytes", "onWifi"} (H2/H6 meter). */
    fun dataBudget(): JSONObject

    /** Suspends until Wi-Fi is up or [timeoutMs] passes; true when on Wi-Fi. */
    suspend fun waitForWifi(timeoutMs: Long): Boolean
}

/**
 * Outlaw's own MCP server (MASTER_SPEC 7.5): `ask_user` (andon, multiple choice), `show_card`, `data_budget`,
 * `wait_for_wifi`. The native engine gets them as [nativeTools] (READ: they ask or inform the person, they change
 * nothing); CLI engines (Claude, agy, Cursor, Copilot) can reach the same tools over stdio through [serve].
 * The server only answers what it is asked; it never approves a tool call (no allow semantics anywhere here).
 */
class OutlawMcpServer(private val host: OutlawMcpHost, private val version: String = "1.0.0") {
    private data class Def(val name: String, val description: String, val schema: String)

    private val defs = listOf(
        Def(
            "ask_user",
            "Ask the person a question and wait for the answer (use when blocked or a choice is theirs). Give 2-4 short choices when possible. To propose a plan before a long or risky job, give its steps as choices with multiple=true: the person ticks the steps to run (up to 8).",
            """{"type":"object","properties":{"question":{"type":"string"},"choices":{"type":"array","items":{"type":"string"}},"multiple":{"type":"boolean","description":"true = choices are plan steps; the person ticks the ones to run"}},"required":["question"],"additionalProperties":false}""",
        ),
        Def(
            "show_card",
            "Show the person a short information card (progress, a result, a warning). Does not wait.",
            """{"type":"object","properties":{"title":{"type":"string"},"body":{"type":"string"}},"required":["title","body"],"additionalProperties":false}""",
        ),
        Def("data_budget", "Today's mobile data use and budget, and whether the phone is on Wi-Fi. Check before big downloads.", """{"type":"object","properties":{},"additionalProperties":false}"""),
        Def(
            "wait_for_wifi",
            "Wait (up to timeout_s, max 3600) for Wi-Fi before a big download or upload. Returns whether Wi-Fi is up.",
            """{"type":"object","properties":{"timeout_s":{"type":"integer"}},"additionalProperties":false}""",
        ),
    )

    /** One JSON-RPC message in; the response to send back (null for notifications). */
    suspend fun handle(msg: JSONObject): JSONObject? {
        if (!msg.has("id")) return null
        val id = msg.get("id")
        val params = msg.optJSONObject("params") ?: JSONObject()
        return try {
            val result = when (msg.optString("method")) {
                "initialize" -> JSONObject()
                    .put("protocolVersion", params.optString("protocolVersion").ifBlank { McpClient.PROTOCOL_VERSION })
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", "outlaw").put("version", version))
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools", JSONArray(defs.map { d -> JSONObject().put("name", d.name).put("description", d.description).put("inputSchema", JSONObject(d.schema)) }))
                "tools/call" -> {
                    val out = call(params.optString("name"), params.optJSONObject("arguments") ?: JSONObject())
                    JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", out.content))).put("isError", out.isError)
                }
                else -> return error(id, -32601, "Method not found")
            }
            JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)
        } catch (e: Exception) {
            error(id, -32603, e.message ?: "internal error")
        }
    }

    private fun error(id: Any, code: Int, message: String) =
        JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", JSONObject().put("code", code).put("message", message))

    suspend fun call(name: String, args: JSONObject): ToolOutcome = when (name) {
        "ask_user" -> {
            val q = args.optString("question").trim()
            if (q.isEmpty()) ToolOutcome("error: question is missing", "ask_user: no question", isError = true)
            else {
                val all = args.optJSONArray("choices")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
                val answer = if (args.optBoolean("multiple", false) && all.isNotEmpty()) host.askSteps(q, all.take(com.jarves.mh.hooks.AndonProtocol.MAX_STEPS))
                else host.askUser(q, all.take(6))
                if (answer == null) ToolOutcome("the person did not answer (stopped or timed out); do not assume an answer", "pas de réponse", isError = true)
                else ToolOutcome("the person answered: $answer", "réponse : ${answer.take(80)}")
            }
        }
        "show_card" -> { host.showCard(args.optString("title").take(120), args.optString("body").take(2_000)); ToolOutcome("shown", "carte affichée") }
        "data_budget" -> ToolOutcome(host.dataBudget().toString(), "budget data")
        "wait_for_wifi" -> {
            val s = args.optLong("timeout_s", 600).coerceIn(1, 3_600)
            val ok = host.waitForWifi(s * 1000)
            ToolOutcome(if (ok) "on Wi-Fi" else "still no Wi-Fi after ${s}s", if (ok) "Wi-Fi" else "pas de Wi-Fi", isError = !ok)
        }
        else -> ToolOutcome("error: unknown tool $name", "outil inconnu", isError = true)
    }

    /** The same tools for the native loop (READ: they ask or inform; nothing on the phone changes). */
    fun nativeTools(): List<Tool> = defs.map { d ->
        object : Tool {
            override val spec = ToolSpec(d.name, d.description, d.schema, ToolAccess.READ)
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, d.name, d.name)
            override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
                val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrElse {
                    return ToolOutcome("error: arguments must be a JSON object", "${d.name}: invalid arguments", isError = true)
                }
                return this@OutlawMcpServer.call(d.name, args)
            }
        }
    }

    /** Serves newline-delimited JSON-RPC on [input]/[output] until EOF (a CLI engine's stdio MCP connection). */
    suspend fun serve(input: InputStream, output: OutputStream) {
        val reader = input.bufferedReader()
        while (true) {
            val line = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { reader.readLine() } ?: break
            val msg = runCatching { JSONObject(line) }.getOrNull() ?: continue
            val reply = handle(msg) ?: continue
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                output.write((reply.toString() + "\n").toByteArray())
                output.flush()
            }
        }
    }

    val toolNames: List<String> get() = defs.map { it.name }
}
