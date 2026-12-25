package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.runtime.acp.AcpEngineGemini
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.runtime.acp.FakeAcpAgent
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * B4H2: a routine's own model reaches an ACP engine's launch line for that turn only ([AcpRuntimeBridge.modelForNextTurn]),
 * through the real bridge and the test-only spawn seam. The engine's saved model ([modelFor]) is what every other turn
 * launches with. Cursor's profile with Gemini CLI's model flag stands in for Gemini (no key, no policy files).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class B4H2AcpTurnModelTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var root: File
    private val spawners = mutableListOf<FakeCliProcess.Spawner>()
    private val profile = AcpEngines.of(AgentKind.CURSOR)!!.copy(modelFlag = AcpEngineGemini.GEMINI.modelFlag)

    @Before fun setUp() { root = File(app.filesDir, "b4h2-${System.nanoTime()}").apply { mkdirs() } }

    @After fun tearDown() {
        WarmCliSessions.shutdownAll()
        spawners.flatMap { it.spawned.toList() }.forEach { it.destroyForcibly() }
        root.deleteRecursively()
    }

    private fun bridge(saved: String): Pair<AcpRuntimeBridge, FakeCliProcess.Spawner> {
        val spawner = FakeCliProcess.Spawner(File(root, "out")) { { FakeAcpAgent("stream", acpPeer()).run() } }.also { spawners += it }
        val bridge = AcpRuntimeBridge(app, profile, tokenFor = { "cursor-test-token-not-real" }, modelFor = { saved })
        bridge.testSeam = spawner.seam(File(root, "rootfs"))
        return bridge to spawner
    }

    private fun turn(bridge: AcpRuntimeBridge, projectId: String = "p1") = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val collector = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { events += it } }
        withTimeout(30_000) { bridge.startSession(projectId, "demo", ProjectKind.PROJECT, "relis le README", emptyList(), ProviderProfile(ProviderKind.CLAUDE)) }
        eventually { events.any { it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed } }
        collector.cancel()
        WarmCliSessions.shutdownAll() // each turn its own launch line
    }

    private fun modelOf(command: List<String>): String? {
        val joined = command.joinToString(" ")
        return Regex("(?:^| )-m ([A-Za-z0-9._-]+)").find(joined)?.groupValues?.get(1)
    }

    @Test fun aRoutinesModelGoesOnItsOwnTurnsLaunchLineOnly() {
        val (bridge, spawner) = bridge(saved = "gemini-2.5-pro")
        bridge.modelForNextTurn("p1", "gemini-3-flash-preview")
        turn(bridge)
        assertEquals("the routine's turn", "gemini-3-flash-preview", modelOf(spawner.spawned[0].command))
        turn(bridge)
        assertEquals("the next turn: the engine's saved model again", "gemini-2.5-pro", modelOf(spawner.spawned[1].command))
    }

    @Test fun autoMeansNoFlagEvenOverASavedModel() {
        val (bridge, spawner) = bridge(saved = "gemini-2.5-pro")
        bridge.modelForNextTurn("p1", AcpEngineGemini.AUTO_MODEL)
        turn(bridge)
        assertEquals(null, modelOf(spawner.spawned[0].command))
        assertFalse(spawner.spawned[0].command.contains("gemini-2.5-pro"))
    }

    @Test fun anotherProjectsTurnNeverTakesIt() {
        val (bridge, spawner) = bridge(saved = "gemini-2.5-pro")
        bridge.modelForNextTurn("p1", "gemini-3-flash-preview")
        turn(bridge, projectId = "p2")
        assertEquals("gemini-2.5-pro", modelOf(spawner.spawned[0].command))
        turn(bridge, projectId = "p1")
        assertTrue("consumed by the p2 turn, never stale", modelOf(spawner.spawned[1].command) == "gemini-2.5-pro")
    }
}
