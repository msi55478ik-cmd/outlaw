package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.agent.ContextWindows
import com.jarves.mh.outlaw.provider.MetaModels
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MetaProviderTest {
    private val listed = listOf("muse-spark-1.3-contributor", "muse-spark-1.3", "muse-spark-1.2", "muse-wonder-1.0",
        "muse-spark-1.2-contributor", "muse-image-1.0", "muse-voice-transcribe-1.0", "sam-3.1")

    @Test fun metaIsWiredAfterOpenRouterWithTheApiHost() {
        assertEquals("meta", ProviderId.META.stableId)
        assertEquals("https://api.meta.ai", ProviderId.META.defaultBaseUrl)
        assertEquals(ProviderId.OPENROUTER.ordinal + 1, ProviderId.META.ordinal)
        assertEquals(ProviderId.GEMINI, ProviderId.values().first())
        assertEquals(1_000_000, ContextWindows.tokensFor(ProviderConfig(ProviderId.META, "muse-spark-1.3", "meta")))
    }

    @Test fun contributorModelsAreOptInAndNeverDefault() {
        assertEquals(listOf("muse-spark-1.3", "muse-spark-1.2", "muse-wonder-1.0"), MetaModels.visible(listed, contributorMode = false))
        assertEquals(5, MetaModels.visible(listed, contributorMode = true).size)
        assertEquals("muse-spark-1.3", MetaModels.defaultFrom(listed))
        assertFalse(MetaModels.isContributor(MetaModels.defaultFrom(listOf("muse-spark-1.3-contributor", "muse-spark-1.2"))))
        assertEquals("muse-spark-1.2", MetaModels.defaultFrom(listOf("muse-spark-1.3-contributor", "muse-spark-1.2")))
    }
}
