package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.jarves.mh.runtime.ReachabilityMonitor

/** Screenshot tests pin connectivity (Robolectric has no network); null = read the real one. */
internal val LocalOnlineOverride = staticCompositionLocalOf<Boolean?> { null }

/**
 * Live "is the internet really there" for the offline banner and queued messages: the same
 * process-wide [ReachabilityMonitor] the view model gates sends on (validated network + a real
 * 204 probe), so the banner and the queue always agree. Previews and screenshot tests are online.
 */
@Composable
internal fun rememberOnlineState(): Boolean {
    LocalOnlineOverride.current?.let { return it }
    if (LocalInspectionMode.current) return true
    val context = LocalContext.current
    val monitor = remember(context) { ReachabilityMonitor.get(context) }
    val online by monitor.online.collectAsState()
    return online
}
