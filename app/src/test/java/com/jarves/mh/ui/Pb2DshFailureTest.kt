package com.jarves.mh.ui

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.runtime.DshFailure
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** PB2-3 (RV-B S3): every typed DeepSeek bridge failure is shown through a string resource, never its English log line. */
class Pb2DshFailureTest {
    private val reducer = AgentTurnReducer(object : TurnStrings {
        override fun str(id: Int, vararg args: Any) = "s$id"
        override fun agentTitle(kind: AgentKind) = kind.name
        override fun providerTitle(kind: ProviderKind) = kind.name
    }) { 0L }

    @Test fun everyDshFailureIsLocalized() {
        DshFailure.entries.forEach { assertNotEquals(it.name, it.message, reducer.localizedFailureReason(it.message)) }
    }
}
