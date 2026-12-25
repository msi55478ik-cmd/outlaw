package com.jarves.mh.runtime

import com.jarves.mh.model.AgentKind
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HF126d (RV-126 #2): DeepSeek Harness must not claim interactive approvals (it has none); the other engines keep theirs. */
class Hf126dDshNoApprovalsCapabilityTest {
    private fun fake(): RuntimeBridge = Proxy.newProxyInstance(RuntimeBridge::class.java.classLoader, arrayOf(RuntimeBridge::class.java)) { proxy, m, args ->
        when (m.name) {
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "fake-bridge"
            else -> null
        }
    } as RuntimeBridge

    private val registry = AgentRegistry.builtIns(fake(), fake(), fake(), fake(), fake(), fake(), fake(), fake(), fake(), fake())

    @Test
    fun deepSeekHarnessDoesNotClaimInteractiveApprovals() {
        val caps = registry.require(AgentKind.DEEPSEEK_HARNESS).capabilities
        assertFalse(AgentCapability.INTERACTIVE_APPROVALS in caps)
        assertEquals(setOf(AgentCapability.API_KEY, AgentCapability.PROVIDER_PICKER, AgentCapability.MODEL_PICKER, AgentCapability.RESUME), caps)
    }

    @Test
    fun theEnginesThatAskKeepTheCapability() {
        listOf(AgentKind.CLAUDE_CODE, AgentKind.CURSOR, AgentKind.COPILOT, AgentKind.OUTLAW).forEach {
            assertTrue("$it", AgentCapability.INTERACTIVE_APPROVALS in registry.require(it).capabilities)
        }
    }
}
