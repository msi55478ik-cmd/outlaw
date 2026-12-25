package com.jarves.mh.tools.impl

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * IDEAS-1d (RV-IDEAS1 MUST-2): a coroutine-context hook through which a [LinuxExec] hands out the OS process it started,
 * so a command moved to the background (« Passer en arrière-plan ») can later be stopped with its WHOLE process tree
 * ([com.jarves.mh.outlaw.tool.ProcessTree.kill]) instead of only cancelling the coroutine that waits on it.
 */
class ExecProcessSink(val onStart: (Process) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ExecProcessSink>
}
