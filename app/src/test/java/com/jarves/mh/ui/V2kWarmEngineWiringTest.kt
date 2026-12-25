package com.jarves.mh.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.runtime.CliWarmPool
import com.jarves.mh.runtime.ProcessWarmSession
import com.jarves.mh.runtime.WarmCliSessions
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * v2k: the app-wide rules of every warm engine (Claude Code, dsh, ACP), RUN through the real view model with a fake
 * parked CLI (a sh process) in the bridges' real warm pools: an engine switch, a deleted or changed key, a forgotten
 * token, « Libérer » and real memory pressure end it; an app switch (UI_HIDDEN) keeps it; from Android 14 BACKGROUND
 * keeps a session idle for less than a minute; one warm CLI on the phone (an agy turn ends it; agy itself keeps exactly
 * its PERF127 rules); any vault change and « Vider le cache » end it. SECURITY row of MY/GAUNTLET.md: no warm CLI
 * outlives its key.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V2kWarmEngineWiringTest {
    private val started = mutableListOf<Process>()
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After
    fun tearDown() {
        WarmCliSessions.shutdownAll()
        started.forEach { runCatching { it.destroyForcibly() } }
    }

    private fun fakeCli(): Pair<Process, File> {
        val p = ProcessBuilder("sh", "-c", "while IFS= read -r l; do :; done").start().also { started += it }
        return p to File.createTempFile("cli-warm", ".jsonl").apply { deleteOnExit() }
    }

    @Suppress("UNCHECKED_CAST")
    private fun pool(bridge: Any): CliWarmPool<ProcessWarmSession> =
        bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge) as CliWarmPool<ProcessWarmSession>

    /** A fake Claude Code / dsh parked in [bridge]'s real pool, as after a good turn. */
    private fun park(bridge: Any): Process {
        val (p, out) = fakeCli()
        pool(bridge).let { it.park(ProcessWarmSession("k".repeat(64), p, out, 0L, "chat-A", wireSessionId = "wire-1"), it.turnEpoch()) }
        assertTrue("the fake CLI is parked and alive", p.isAlive)
        return p
    }

    private fun parkFakeAgy(vm: MainViewModel): Process {
        val bridge = vm.antigravityRuntime
        val pool = bridge.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(bridge)!!
        val (p, out) = fakeCli()
        val session = Class.forName("com.jarves.mh.runtime.AgyWarmSession").constructors.first { it.parameterCount == 5 }
            .newInstance("k".repeat(64), p, out, 0L, "conv-1")
        pool.javaClass.methods.first { it.name == "park" && it.parameterCount == 1 }.invoke(pool, session)
        return p
    }

    /**
     * v21 (critic v2k R3 S4): « still warm » without a bare sleep. Every shutdown path these tests reach (trim, engine
     * switch, key events, [WarmCliSessions.turnStarting]) runs synchronously on the calling thread and takes the session
     * out of its pool before it stops the process, so the pool still holding exactly [p] right after the call IS the
     * verdict. The process is then watched for [KEEP_WATCH_MILLIS] in case something stopped it from another thread:
     * the positive cases above see a stopped fake CLI gone within a few tens of milliseconds ([dead] polls the same way),
     * so a kill that happened would show up well inside that window.
     */
    private fun keptWarm(poolOwner: Any, p: Process): Boolean {
        val pool = poolOwner.javaClass.getDeclaredField("warmPool").apply { isAccessible = true }.get(poolOwner)!!
        val parked = pool.javaClass.methods.first { it.name.startsWith("parkedSession") && it.parameterCount == 0 }.invoke(pool)
        val parkedProcess = parked?.javaClass?.methods?.first { it.name == "getProcess" }?.invoke(parked)
        if (parkedProcess !== p) return false
        val until = System.currentTimeMillis() + KEEP_WATCH_MILLIS
        while (System.currentTimeMillis() < until) {
            if (!p.isAlive) return false
            Thread.sleep(20)
        }
        return p.isAlive
    }

    private fun dead(p: Process): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return !p.isAlive
    }

    @Test
    fun anEngineSwitchEndsTheWarmClaude() {
        val vm = MainViewModel(app)
        val other = if (vm.state.value.agentKind == AgentKind.OUTLAW) AgentKind.DEEPSEEK_HARNESS else AgentKind.OUTLAW
        val p = park(vm.claudeRuntime)
        vm.selectAgent(other)
        assertTrue(dead(p))
    }

    @Test
    fun deletingOrChangingAProviderKeyEndsTheWarmCli() {
        val vm = MainViewModel(app)
        val p = park(vm.claudeRuntime)
        runCatching { vm.removeApiKey(ProviderKind.CLAUDE, "no-such-key") }
        assertTrue("a key delete ends the warm Claude", dead(p))
        val d = park(vm.dshRuntime)
        runCatching { vm.activateApiKey(ProviderKind.DEEPSEEK, "no-such-key") }
        assertTrue("a key change ends the warm dsh", dead(d))
    }

    @Test
    fun forgettingAnAgentTokenEndsTheWarmCli() {
        val vm = MainViewModel(app)
        val p = park(vm.dshRuntime)
        vm.acpAuth.forgetToken(AgentKind.CURSOR)
        assertTrue(dead(p))
    }

    @Test
    fun releaseAndRealMemoryPressureEndItAnAppSwitchKeepsIt() {
        val vm = MainViewModel(app)
        val p = park(vm.claudeRuntime)
        vm.onTrimMemory(TrimLevels.UI_HIDDEN)
        assertTrue("UI_HIDDEN keeps the warm Claude", keptWarm(vm.claudeRuntime, p))
        vm.onTrimMemory(TrimLevels.RUNNING_LOW)
        assertTrue(dead(p))
        val d = park(vm.dshRuntime)
        vm.releaseMemoryCaches()
        assertTrue("« Libérer » ends the warm dsh", dead(d))
    }

    @Test
    @Config(sdk = [34])
    fun android14BackgroundKeepsASessionIdleForLessThanAMinute() {
        val vm = MainViewModel(app)
        val p = park(vm.claudeRuntime)
        vm.onTrimMemory(TrimLevels.BACKGROUND)
        assertTrue(keptWarm(vm.claudeRuntime, p))
    }

    @Test
    @Config(sdk = [33])
    fun upToAndroid13BackgroundEndsIt() {
        val vm = MainViewModel(app)
        val p = park(vm.claudeRuntime)
        vm.onTrimMemory(TrimLevels.BACKGROUND)
        assertTrue(dead(p))
    }

    @Test
    fun oneWarmEngineProcessOnThePhone() {
        val vm = MainViewModel(app)
        val agy = parkFakeAgy(vm)
        val claude = park(vm.claudeRuntime)
        assertTrue("agy keeps exactly its PERF127 rules: a parked Claude never ends it (critic S9)", keptWarm(vm.antigravityRuntime, agy))
        WarmCliSessions.turnStarting(vm.antigravityRuntime)
        assertTrue("an agy turn ends the warm Claude", dead(claude))
        val dsh = park(vm.dshRuntime)
        WarmCliSessions.turnStarting(vm.dshRuntime)
        assertTrue("a dsh turn keeps dsh's own warm process", keptWarm(vm.dshRuntime, dsh))
    }

    @Test
    fun anyKeyChangeInTheVaultEndsTheWarmCliWhicheverScreenDidIt() {
        // Critic M2: the Coffre, connector or provider screens write the vault directly, not through the view model.
        val vm = MainViewModel(app)
        val claude = park(vm.claudeRuntime)
        vm.vault.remove("V2K_TEST_PROVIDER")
        assertTrue("a key delete from any screen ends the warm Claude", dead(claude))
        val dsh = park(vm.dshRuntime)
        com.jarves.mh.data.ApiKeyVault(app).remove("V2K_OTHER_VAULT_INSTANCE")
        assertTrue("another vault instance (connectors, MCP) too", dead(dsh))
    }

    @Test
    fun clearingTheRuntimeCacheEndsTheWarmCliBeforeItsOutputFileGoes() {
        // Critic M3: « Vider le cache » deleted the parked CLI's runtime-output file under it.
        val vm = MainViewModel(app)
        val agy = parkFakeAgy(vm)
        val claude = park(vm.claudeRuntime)
        vm.clearDeveloperRuntimeCache()
        assertTrue(dead(claude))
        assertTrue("the parked agy too (critic R2 S6), through its own shutdown", dead(agy))
    }

    private companion object {
        /** See [keptWarm]: a window, not a wait for something to happen. */
        const val KEEP_WATCH_MILLIS = 300L
    }
}
