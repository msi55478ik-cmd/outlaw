package com.jarves.mh.ui

import com.jarves.mh.tools.impl.ExecOutput

/**
 * C1: a shell command stopped at the output cap ends its tool-card summary with the English word
 * [ExecOutput.TOO_LONG_SUMMARY] (tools have no Context); the chat shows it in the person's language
 * (« sortie trop longue »), like the bridges' English placeholders.
 */
object ToolSummaryText {
    private const val ARROW_SUFFIX = " → " + ExecOutput.TOO_LONG_SUMMARY

    fun localize(summary: String, tooLong: String): String =
        if (summary.endsWith(ARROW_SUFFIX)) summary.dropLast(ExecOutput.TOO_LONG_SUMMARY.length) + tooLong else summary
}
