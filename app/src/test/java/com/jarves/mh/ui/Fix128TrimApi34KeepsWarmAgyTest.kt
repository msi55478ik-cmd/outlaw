package com.jarves.mh.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * FIX128 (RV-ARCHH SHOULD-4): on Android 14+ (here API 35) only UI_HIDDEN and BACKGROUND are delivered, and BACKGROUND
 * follows a plain app switch once Outlaw is cached. It no longer shuts the warm agy there (the idle timeout bounds it);
 * RUNNING_LOW/CRITICAL still do. RUNS the real view model entry the activity calls, with a fake parked agy (a sh
 * process) in the real warm pool. Red on c0cf1dec: BACKGROUND shut it on every API.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Fix128TrimApi34KeepsWarmAgyTest {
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
    fun onAndroid14BackgroundKeepsTheWarmAgyOpen() {
        val vm = MainViewModel(app)
        val p = parkFakeAgy(vm)
        vm.onTrimMemory(TrimLevels.BACKGROUND)
        // shutdown is synchronous (destroy on the caller's thread): still alive and parked here means kept.
        assertTrue("API 35 BACKGROUND keeps the warm agy alive", p.isAlive)
        assertTrue("API 35 BACKGROUND keeps the warm agy parked", parked(vm))
    }

    /**
     * UXA S1: RUNNING_LOW/CRITICAL are never delivered on API 34+, so the old pressure case tested levels that cannot
     * arrive. What does arrive is BACKGROUND; it shuts a warm agy that has been idle for a minute.
     */
    @Test
    fun onAndroid14IdleBackgroundShutsIt() {
        val vm = MainViewModel(app)
        val p = parkFakeAgy(vm)
        val bridge = vm.antigravityRuntime
        val pool = bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge)!!
        // `parked` field, not parkedSession(): an internal function's JVM name carries the module suffix.
        val session = pool.javaClass.getDeclaredField("parked").apply { isAccessible = true }.get(pool)!!
        session.javaClass.getMethod("setLastUsedAtMillis", Long::class.javaPrimitiveType)
            .invoke(session, System.currentTimeMillis() - 61_000L)
        vm.onTrimMemory(TrimLevels.BACKGROUND)
        assertTrue("API 35 BACKGROUND shuts a warm agy idle for 61 s", dead(p))
    }
}
