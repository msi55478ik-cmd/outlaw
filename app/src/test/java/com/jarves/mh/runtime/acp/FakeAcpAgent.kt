package com.jarves.mh.runtime.acp

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * L6: a scripted ACP agent (the stdio peer of the tests). It speaks newline-delimited JSON-RPC like `agent acp` /
 * `copilot --acp`: answers initialize and session/new, streams session/update during session/prompt, and asks
 * session/request_permission in the permission scenarios. It reports what the client answered as a message chunk
 * `OUTCOME:<optionId|cancelled|error>` so a test can read the client's decision off the chat stream.
 *
 * Runs in-process over [Peer] queues, or as a real child process through [main] (stdin/stdout).
 */
class FakeAcpAgent(private val scenario: String, private val peer: Peer) {
    interface Peer {
        fun read(): String?
        fun write(line: String)
        /** The agent ends abruptly (crash): its output stream closes with no answer. */
        fun crash()
    }

    private var sessionId = "sess-1"
    private var nextId = 100
    /** v2k: prompts answered so far (« deaf_after_first » stops answering anything after its first). */
    private var prompts = 0

    fun run() {
        while (true) {
            val line = peer.read() ?: return
            if (!line.trim().startsWith("{")) continue
            val msg = JSONObject(line)
            val method = msg.optString("method")
            // A CLI stuck at start-up (waiting on a login prompt, a lock, a slow disk): it never answers initialize.
            if (scenario == "silent" && method == "initialize") continue
            // v2k: a warm agent that stopped reading its stdin after one turn (hung, swapped out): it answers nothing more.
            if (scenario == "deaf_after_first" && prompts > 0) continue
            if (method == "session/prompt") prompts++
            when (method) {
                "initialize" -> reply(msg, JSONObject().put("protocolVersion", if (scenario == "protocol_v2") 2 else 1)
                    .put("authMethods", JSONArray().put(JSONObject().put("id", "cursor_login").put("name", "Cursor login")))
                    .put("agentCapabilities", JSONObject().put("loadSession", false)))
                "authenticate" -> reply(msg, JSONObject())
                "session/new" -> {
                    sessionId = "sess-" + scenario
                    reply(msg, JSONObject().put("sessionId", sessionId).put("modes", JSONObject()
                        .put("currentModeId", "agent")
                        .put("availableModes", JSONArray().put(JSONObject().put("id", "agent")).put(JSONObject().put("id", "plan")))))
                }
                "session/set_mode" -> { say("MODE:" + msg.getJSONObject("params").optString("modeId")); reply(msg, JSONObject()) }
                "session/prompt" -> if (!prompt(msg)) return
                "session/cancel" -> Unit
                else -> if (msg.has("id") && method.isNotEmpty()) {
                    peer.write(JSONObject().put("jsonrpc", "2.0").put("id", msg.get("id"))
                        .put("error", JSONObject().put("code", -32601).put("message", "nope")).toString())
                }
            }
        }
    }

    /** false = the agent is gone (crash). */
    private fun prompt(msg: JSONObject): Boolean {
        when (scenario) {
            "stream", "deaf_after_first" -> {
                peer.write("[agent] warming up (a log line on the merged stream)")
                update(JSONObject().put("sessionUpdate", "agent_thought_chunk").put("content", text("thinking…")))
                update(JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", text("Hel")))
                update(JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", text("lo")))
                update(JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", "r1").put("title", "Read README.md").put("kind", "read").put("status", "completed"))
                update(JSONObject().put("sessionUpdate", "plan").put("entries", JSONArray().put(JSONObject().put("content", "step one"))))
                reply(msg, JSONObject().put("stopReason", "end_turn"))
            }
            "permission", "permission_read", "only_allow_always", "permission_plan" -> {
                val kind = if (scenario == "permission_read") "read" else "execute"
                update(JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", "t1").put("title", "npm test").put("kind", kind).put("status", "pending")
                    .put("rawInput", JSONObject().put("command", "npm test")))
                val options = if (scenario == "only_allow_always") {
                    JSONArray().put(option("allow-always", "allow_always")).put(option("reject-once", "reject_once"))
                } else {
                    JSONArray().put(option("allow-once", "allow_once")).put(option("allow-always", "allow_always")).put(option("reject-once", "reject_once"))
                }
                val answer = ask(JSONObject().put("sessionId", sessionId).put("options", options)
                    .put("toolCall", JSONObject().put("toolCallId", "t1").put("title", "npm test").put("kind", kind).put("rawInput", JSONObject().put("command", "npm test"))))
                    ?: return false
                val chosen = outcomeOf(answer)
                say("OUTCOME:$chosen")
                if (chosen.startsWith("allow")) {
                    update(JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", "t1").put("status", "in_progress"))
                    update(JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", "t1").put("status", "completed"))
                } else {
                    update(JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", "t1").put("status", "failed"))
                }
                reply(msg, JSONObject().put("stopReason", if (chosen == "cancelled") "cancelled" else "end_turn"))
            }
            "unasked" -> {
                update(JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", "e1").put("title", "Edit main.kt").put("kind", "edit").put("status", "in_progress"))
                // Keeps the turn open, as a CLI that edits without asking would; the client must stop it.
                while (true) { peer.read() ?: break }
                return false
            }
            "unasked_update" -> {
                // RV-ACP MUST 1: the real ACP shape. kind/title come once on tool_call (pending); the later
                // tool_call_update frames carry only what changed (status), with no permission ever asked.
                update(JSONObject().put("sessionUpdate", "tool_call").put("toolCallId", "e2").put("title", "Edit build.gradle").put("kind", "edit").put("status", "pending"))
                update(JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", "e2").put("status", "in_progress"))
                update(JSONObject().put("sessionUpdate", "tool_call_update").put("toolCallId", "e2").put("status", "completed"))
                say("AFTER_EDIT")
                while (true) { peer.read() ?: break }
                return false
            }
            "crash" -> {
                update(JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", text("partial")))
                peer.write("panic: fake agent crashed")
                peer.crash()
                return false
            }
            "cancel" -> {
                update(JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", text("working")))
                // A long tool that waits for a permission the person never gives; the client cancels the turn.
                val answer = ask(JSONObject().put("sessionId", sessionId).put("options", JSONArray().put(option("allow-once", "allow_once")).put(option("reject-once", "reject_once")))
                    .put("toolCall", JSONObject().put("toolCallId", "c1").put("title", "rm -rf build").put("kind", "execute")))
                    ?: return false
                say("OUTCOME:" + outcomeOf(answer))
                reply(msg, JSONObject().put("stopReason", "cancelled"))
            }
            "client_methods" -> {
                val fs = ask(JSONObject().put("sessionId", sessionId).put("path", "/etc/passwd"), method = "fs/read_text_file") ?: return false
                say("FS:" + (fs.optJSONObject("error")?.optInt("code") ?: 0))
                val q = ask(JSONObject().put("toolCallId", "q1").put("questions", JSONArray()), method = "cursor/ask_question") ?: return false
                say("ASK:" + q.optJSONObject("result")?.optJSONObject("outcome")?.optString("outcome"))
                val plan = ask(JSONObject().put("toolCallId", "p1").put("plan", "do it").put("todos", JSONArray()), method = "cursor/create_plan") ?: return false
                say("PLAN:" + plan.optJSONObject("result")?.optJSONObject("outcome")?.optString("outcome"))
                reply(msg, JSONObject().put("stopReason", "end_turn"))
            }
            else -> reply(msg, JSONObject().put("stopReason", "end_turn"))
        }
        return true
    }

    private fun outcomeOf(answer: JSONObject): String {
        val outcome = answer.optJSONObject("result")?.optJSONObject("outcome") ?: return "error"
        return if (outcome.optString("outcome") == "selected") outcome.optString("optionId") else outcome.optString("outcome")
    }

    /** Sends a request to the client and waits for its answer (other lines are skipped: notifications). */
    private fun ask(params: JSONObject, method: String = "session/request_permission"): JSONObject? {
        val id = nextId++
        peer.write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params).toString())
        while (true) {
            val line = peer.read() ?: return null
            val m = runCatching { JSONObject(line) }.getOrNull() ?: continue
            if (m.optInt("id", -1) == id && !m.has("method")) return m
        }
    }

    private fun option(id: String, kind: String) = JSONObject().put("optionId", id).put("name", id).put("kind", kind)
    private fun text(t: String) = JSONObject().put("type", "text").put("text", t)
    private fun say(t: String) = update(JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", text(t)))
    private fun update(u: JSONObject) {
        peer.write(JSONObject().put("jsonrpc", "2.0").put("method", "session/update").put("params", JSONObject().put("sessionId", sessionId).put("update", u)).toString())
    }
    private fun reply(msg: JSONObject, result: JSONObject) {
        peer.write(JSONObject().put("jsonrpc", "2.0").put("id", msg.get("id")).put("result", result).toString())
    }

    companion object {
        /** The real-process form: `java -cp <test classpath> com.jarves.mh.runtime.acp.FakeAcpAgent <scenario>`. */
        @JvmStatic
        fun main(args: Array<String>) {
            val input = BufferedReader(InputStreamReader(System.`in`, Charsets.UTF_8))
            val out = PrintStream(System.out, true, "UTF-8")
            FakeAcpAgent(args.firstOrNull() ?: "stream", object : Peer {
                override fun read(): String? = input.readLine()
                override fun write(line: String) { out.println(line); out.flush() }
                override fun crash() { out.flush(); Runtime.getRuntime().halt(3) }
            }).run()
        }
    }
}
