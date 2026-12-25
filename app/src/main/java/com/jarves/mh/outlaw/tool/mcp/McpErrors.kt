package com.jarves.mh.outlaw.tool.mcp

/**
 * NET11-c (RV-FINALB SHOULD-5 / NIT-3): the detail shown for a failure (« Tester », the run's MCP error, the project
 * MCP list). A blank message keeps the exception's class name instead of an empty detail, so « Tester » can say
 * « SSLPeerUnverifiedException » rather than nothing. Only the message the code already showed, or a class name: never a
 * URL query, a header, a token or a vault value is added here.
 */
object McpErrors {
    fun detail(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
}
