package com.jarves.mh.outlaw.testing

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind

/** A tool that records every call it really ran ([ran]) and answers [answer]. Nothing touches disk or network. */
class FakeTool(
    name: String,
    access: ToolAccess,
    private val kind: ApprovalKind = ApprovalKind.OTHER,
    private val answer: (ToolCall) -> ToolOutcome = { ToolOutcome(content = "ok", summary = "ok") },
) : Tool {
    override val spec = ToolSpec(
        name = name,
        description = "fake $name",
        parametersSchema = """{"type":"object","properties":{"path":{"type":"string"}}}""",
        access = access,
    )
    val previews = mutableListOf<ToolCall>()
    val ran = mutableListOf<ToolCall>()

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        previews += call
        return ApprovalPreview(kind = kind, summary = "${spec.name} ${call.argumentsJson}", commandOrPath = call.argumentsJson)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        ran += call
        return answer(call)
    }
}
