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
 * UXA S1 (RV-FIX128 SHOULD-1, option b): on Android 14+ BACKGROUND (40) is the only trim level that arrives once Outlaw
 * is cached, so a warm agy that has sat idle for a minute or more is shut on it (a just-used one is kept, see
 * Fix128TrimApi34KeepsWarmAgyTest). RUNS the real view model entry the activity calls, with a fake parked agy (a sh
 * process) in the real warm pool, aged by setting its lastUsedAtMillis. Old API only (reflection), so it compiles on
 * 3f049946, where it is RED: 1.2.9 keeps the warm agy on every BACKGROUND from API 34, however long it was idle.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class UxAAgyIdleBackgroundRedTest {
    private val started = mutableListOf<Process>()
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
    }

    @Test
    fun onAndroid14BackgroundShutsAWarmAgyIdleForAMinute() {
        val vm = MainViewModel(app)
        val bridge = vm.antigravityRuntime
        val pool = bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge)!!
        val p = ProcessBuilder("sh", "-c", "while IFS= read -r l; do :; done").start().also { started += it }
        val out = File.createTempFile("agy-warm", ".jsonl").apply { deleteOnExit() }
        val sessionClass = Class.forName("com.jarves.mh.runtime.AgyWarmSession")
        val session = sessionClass.constructors.first { it.parameterCount == 5 }.newInstance("k".repeat(64), p, out, 0L, "conv-1")
        pool.javaClass.methods.first { it.name == "park" && it.parameterCount == 1 }.invoke(pool, session)
        sessionClass.getMethod("setLastUsedAtMillis", Long::class.javaPrimitiveType)
            .invoke(session, System.currentTimeMillis() - 61_000L)
        vm.onTrimMemory(TrimLevels.BACKGROUND)
        val parked = pool.javaClass.getDeclaredField("parked").apply { isAccessible = true }.get(pool)
        assertTrue("a warm agy idle for 61 s is no longer parked after BACKGROUND on API 35", parked == null)
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("a warm agy idle for 61 s is shut on BACKGROUND on API 35", !p.isAlive)
    }
}
