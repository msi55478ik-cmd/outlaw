package com.jarves.mh.outlaw.tool.builtin


import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.outlaw.tool.mcp.McpTool
import com.jarves.mh.tools.ApprovalKind

/**
 * Lane MCP1 « MCP préinstallés »: one tool of a BUILT-IN MCP server. Built-ins run in-process (no PRoot start-up,
 * offline) and are named like any MCP tool (`mcp__<server>__<tool>`, [McpTool.wireName]) so the model and the Fil read
 * them the same way. Unlike a remote/stdio [McpTool] (always EXEC/NETWORK), a built-in declares its access PER TOOL:
 * reads are READ (run without a card), every write is WRITE/EXEC (asks in « Demander », refused in Plan), anything that
 * leaves the phone is NETWORK (asks in every mode). Tool surfaces follow modelcontextprotocol/servers (MIT) — behaviour
 * ported in Kotlin, no upstream code copied (THIRD_PARTY_NOTICES).
 */
/** Reads at most [max] bytes (InputStream.readNBytes is API 33; minSdk is lower). */
internal fun readUpTo(s: java.io.InputStream, max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < max) {
        val n = s.read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

abstract class BuiltinTool(
    val server: String,
    val tool: String,
    description: String,
    schema: String,
    access: ToolAccess,
) : Tool {
    final override val spec = ToolSpec(McpTool.wireName(server, tool), description, schema, access)

    protected fun args(call: ToolCall): Args? = Args.parse(call.argumentsJson.ifBlank { "{}" })
    protected fun err(message: String): ToolOutcome = toolError(spec.name, message)
    protected fun bad(problem: String, example: String): ToolOutcome = badArgs(spec.name, problem, example)

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(kindFor(spec.access), "$server · $tool", call.argumentsJson.take(400))

    companion object {
        fun kindFor(access: ToolAccess): ApprovalKind = when (access) {
            ToolAccess.WRITE -> ApprovalKind.FILE_EDIT
            ToolAccess.EXEC -> ApprovalKind.COMMAND
            ToolAccess.NETWORK -> ApprovalKind.NETWORK
            else -> ApprovalKind.OTHER
        }
    }
}
