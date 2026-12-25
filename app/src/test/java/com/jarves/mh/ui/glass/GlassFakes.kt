package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier

/** Lane M fakes for dependent lanes' tests. */
class FakeGlassEnvironment(var env: GlassEnvironment = ITEL_P55_PLUS) : GlassEnvironmentSource {
    override fun read(): GlassEnvironment = env

    companion object {
        /** Reference phone: itel P55+, Android 13 (API 33), 4 GB, 60 Hz, not isLowRamDevice, no probe yet. */
        val ITEL_P55_PLUS = GlassEnvironment(sdk = 33, isLowRamDevice = false, totalRamMb = 4096, refreshHz = 60f)
    }
}

class RecordingGlassLog : GlassLog {
    val changes = mutableListOf<Triple<GlassTier?, GlassTier, GlassReason>>()
    override fun tierChanged(from: GlassTier?, to: GlassTier, reason: GlassReason) { changes += Triple(from, to, reason) }
}
