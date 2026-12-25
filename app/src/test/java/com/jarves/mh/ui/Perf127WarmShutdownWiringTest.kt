package com.jarves.mh.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * RV-127 S2: the warm agy is shut down on an engine switch, an Antigravity sign-out, deleting the Gemini key and a
 * memory trim. RUNS the real view model with a fake parked agy (a sh process) in the real warm pool (reflection, so this
 * fails red on sources without the pool).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Perf127WarmShutdownWiringTest {
    private val started = mutableListOf<Process>()
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
    }

    private fun parkFakeAgy(vm: MainViewModel): Process {
        val bridge = vm.antigravityRuntime
        val pool = bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge)!!
        val p = ProcessBuilder("sh", "-c", "while IFS= read -r l; do :; done").start().also { started += it }
        val out = File.createTempFile("agy-warm", ".jsonl").apply { deleteOnExit() }
        val session = Class.forName("com.jarves.mh.runtime.AgyWarmSession").constructors.first { it.parameterCount == 5 }
            .newInstance("k".repeat(64), p, out, 0L, "conv-1")
        pool.javaClass.methods.first { it.name == "park" && it.parameterCount == 1 }.invoke(pool, session)
        assertTrue("the fake agy is parked and alive", p.isAlive)
        return p
    }
    private fun dead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }

    @Test
    fun anEngineSwitchEndsTheWarmAgy() {
        val vm = MainViewModel(app)
        val other = if (vm.state.value.agentKind == AgentKind.OUTLAW) AgentKind.CLAUDE_CODE else AgentKind.OUTLAW
        val p = parkFakeAgy(vm)
        vm.selectAgent(other)
        assertTrue(dead(p))
    }

    @Test
    fun anAntigravitySignOutEndsTheWarmAgy() {
        val vm = MainViewModel(app)
        val p = parkFakeAgy(vm)
        vm.logoutAntigravity()
        assertTrue(dead(p))
    }

    @Test
    fun deletingTheGeminiKeyEndsTheWarmAgy() {
        val vm = MainViewModel(app)
        val p = parkFakeAgy(vm)
        runCatching { vm.agyKeys.forgetKey() }
        assertTrue(dead(p))
    }

    @Test
    fun aMemoryTrimEndsTheWarmAgy() {
        val vm = MainViewModel(app)
        val p = parkFakeAgy(vm)
        vm.releaseMemoryCaches()
        assertTrue(dead(p))
    }
}
