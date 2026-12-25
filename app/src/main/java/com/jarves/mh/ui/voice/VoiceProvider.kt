package com.jarves.mh.ui.voice

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jarves.mh.R
import com.jarves.mh.ui.haptics.HapticEvent
import com.jarves.mh.ui.haptics.LocalHaptics
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * V1: the chat screen's voice scope — the on-screen command targets (foreground = this screen is RESUMED) and one
 * read-aloud engine, stopped when the app goes to the background and released when the screen leaves.
 */
@Composable
fun ProvideVoice(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val targets = remember(lifecycle) { VoiceTargets(isForeground = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }) }
    val appLocale = LocalConfiguration.current.locales.let { if (it.isEmpty) null else it[0] }
    val locale = rememberUpdatedState(dictationLocale(appLocale))
    val readAloud = remember(context, inPreview) { if (inPreview) null else ReadAloudController(context) { locale.value } }
    DisposableEffect(lifecycle, readAloud) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) readAloud?.stop() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            readAloud?.release()
        }
    }
    CompositionLocalProvider(LocalVoiceTargets provides targets, LocalReadAloud provides readAloud, content = content)
}

/** « Lire » under a finished answer: reads its prose aloud (code skipped); the same button stops it. */
@Composable
fun ReadAloudButton(messageId: String, markdown: String) {
    val controller = LocalReadAloud.current ?: return
    val readable = remember(markdown) { ReadAloudText.prepare(markdown).isNotBlank() }
    if (!readable) return
    val speaking by controller.speaking.collectAsState()
    val unavailable by controller.unavailable.collectAsState()
    val haptics = LocalHaptics.current
    val on = speaking == messageId
    IconButton(
        onClick = {
            haptics.perform(HapticEvent.Select, explicitTap = true)
            controller.toggle(messageId, markdown)
        },
        enabled = !unavailable,
        modifier = Modifier.testTag(READ_TAG),
    ) {
        Icon(
            if (on) Icons.Default.StopCircle else Icons.AutoMirrored.Outlined.VolumeUp,
            contentDescription = stringResource(
                when {
                    unavailable -> R.string.v1_read_unavailable
                    on -> R.string.v1_read_stop
                    else -> R.string.v1_read_aloud
                },
            ),
            // 2.2 « pro »: the same 16 dp as the other message actions (copy, retry) beside it.
            modifier = Modifier.size(com.jarves.mh.ui.obsidian.ObsidianFinesse.messageActionIcon).testTag(READ_TAG + if (on) "_on" else "_off"),
            tint = if (on) OutlawTheme.colors.accent else OutlawTheme.colors.textTertiary,
        )
    }
}

const val READ_TAG = "read_aloud"
