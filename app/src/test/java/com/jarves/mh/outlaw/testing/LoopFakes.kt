package com.jarves.mh.outlaw.testing

import com.jarves.mh.outlaw.agent.GoalCheck
import com.jarves.mh.outlaw.agent.GoalSpec
import com.jarves.mh.outlaw.agent.GoalVerdict
import com.jarves.mh.outlaw.agent.VerifiedGate
import com.jarves.mh.outlaw.agent.VerifyVerdict
import com.jarves.mh.outlaw.context.CheckpointRef
import com.jarves.mh.outlaw.context.Checkpointer
import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.context.PreparedContext
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.tool.ToolContext

/**
 * Loop fakes added by H1 (additive file; the HX0 fixtures are unchanged). Every lane may read them.
 */

/** Sends the transcript as-is with a fixed project section; never compacts unless [compactAt] messages are reached. */
class PassthroughContext(
    private val system: String = "# Projet\nOUTLAW.md: rien.",
    private val compactAt: Int = Int.MAX_VALUE,
    /** Compacts whenever the loop asks with a window smaller than this (the CONTEXT_TOO_LONG retry halves it). */
    private val compactBelowWindow: Int = 0,
) : ContextManager {
    val prepared = mutableListOf<List<ModelMessage>>()
    val budgets = mutableListOf<ContextBudget>()

    override suspend fun prepare(context: ToolContext, transcript: List<ModelMessage>, budget: ContextBudget): PreparedContext {
        prepared += transcript
        budgets += budget
        if (transcript.size >= compactAt || budget.windowTokens < compactBelowWindow) {
            val kept = listOf(ModelMessage.User("[résumé] ${transcript.size - 1} messages")) + transcript.last()
            return PreparedContext(system, kept, 42, compacted = true)
        }
        return PreparedContext(system, transcript, transcript.sumOf { it.toString().length } / 4, compacted = false)
    }
}

class RecordingCheckpointer : Checkpointer {
    val labels = mutableListOf<String>()

    override suspend fun snapshot(context: ToolContext, label: String): CheckpointRef {
        labels += label
        return CheckpointRef("cp${labels.size}", label, labels.size.toLong())
    }

    override suspend fun restore(context: ToolContext, ref: CheckpointRef): List<String> = emptyList()

    override suspend fun list(context: ToolContext): List<CheckpointRef> = labels.mapIndexed { i, l -> CheckpointRef("cp${i + 1}", l, i + 1L) }
}

/** Answers the scripted verdicts in order, then repeats the last one. */
class ScriptedVerifiedGate(vararg verdicts: VerifyVerdict) : VerifiedGate {
    private val script = verdicts.toList()
    var calls = 0
        private set

    override suspend fun verify(context: ToolContext): VerifyVerdict = script[minOf(calls++, script.size - 1)]
}

class ScriptedGoalCheck(vararg verdicts: GoalVerdict) : GoalCheck {
    private val script = verdicts.toList()
    var calls = 0
        private set

    override suspend fun check(context: ToolContext, goal: GoalSpec): GoalVerdict = script[minOf(calls++, script.size - 1)]
}
