package com.jarves.mh.ui.agy

import com.jarves.mh.runtime.AgySlash
import com.jarves.mh.ui.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** v22-ag: the Antigravity composer's « / » source — the open project's and the guest's agy skills, and report runs. */
internal class VmAgyCommandSource(private val vm: MainViewModel) : AgyCommandSource {
    override suspend fun skills(): List<AgySlash.Skill> = withContext(Dispatchers.IO) {
        val ws = vm.state.value.activeProject?.let { runCatching { vm.projectWorkspaceRoot(it) }.getOrNull() }
        AgySlash.skills(ws, vm.antigravityRuntime.guestHome())
    }

    override suspend fun report(command: String): String = vm.antigravityRuntime.slashReport(command)

    override fun account(): String = vm.preferences.antigravityAccountEmail

    /** Critic R4 S1: the bridge's busy gate (a turn, a side call such as the chat title or the auto-review, a hello). */
    override fun turnRunning(): Boolean = vm.antigravityRuntime.agyBusy()
}
