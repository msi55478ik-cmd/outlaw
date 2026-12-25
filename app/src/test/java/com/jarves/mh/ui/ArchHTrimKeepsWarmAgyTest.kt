package com.jarves.mh.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * RV-127 SHOULD-A: leaving the app (onTrimMemory UI_HIDDEN = 20) keeps the warm agy open; real memory pressure
 * (RUNNING_LOW 10, RUNNING_CRITICAL 15, BACKGROUND 40, COMPLETE 80) still shuts it. RUNS the real view model entry the
 * activity calls, with a fake parked agy (a sh process) in the real warm pool. New API (onTrimMemory on the view model):
 * red by construction on b71660fc, where every level ≥ 10 shut it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33]) // FIX128: up to API 33 BACKGROUND/COMPLETE still shut it; API 34+ is Fix128TrimApi34KeepsWarmAgyTest
class ArchHTrimKeepsWarmAgyTest {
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
    private fun parked(vm: MainViewModel): Boolean {
        val bridge = vm.antigravityRuntime
        val pool = bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge)!!
        val f = pool.javaClass.getDeclaredField("parked").apply { isAccessible = true }
        return f.get(pool) != null
    }
    private fun dead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }

    @Test
    fun anAppSwitchKeepsTheWarmAgyOpen() {
        val vm = MainViewModel(app)
        val p = parkFakeAgy(vm)
        vm.onTrimMemory(TrimLevels.UI_HIDDEN)
        // shutdown is synchronous (destroy on the caller's thread): a process still alive and still parked here was kept.
        assertTrue("UI_HIDDEN keeps the warm agy alive", p.isAlive)
        assertTrue("UI_HIDDEN keeps the warm agy parked", parked(vm))
        assertFalse(TrimLevels.shutsWarmAgy(TrimLevels.UI_HIDDEN))
    }

    @Test
    fun realMemoryPressureStillShutsTheWarmAgy() {
        for (level in listOf(10, 15, 40, 80)) {
            val vm = MainViewModel(app)
            val p = parkFakeAgy(vm)
            vm.onTrimMemory(level)
            assertTrue("level $level shuts the warm agy", dead(p))
        }
    }
}
