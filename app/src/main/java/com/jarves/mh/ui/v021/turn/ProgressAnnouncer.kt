package com.jarves.mh.ui.v021.turn

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import kotlinx.coroutines.delay

/** OUTLAW 0.2.1 n°21: what the agent is doing, for TalkBack (Antigravity's status icons, spoken). */
sealed interface TurnProgress {
    data object Idle : TurnProgress
    /** Working since [startedAtMillis] (wall clock). */
    data class Working(val startedAtMillis: Long) : TurnProgress
    data object Done : TurnProgress
    data object Cancelled : TurnProgress
    data object Failed : TurnProgress

    companion object {
        /** The chat's state in these words: running → working; else how the last turn ended (stopped by you, failed, done). */
        fun of(isRunning: Boolean, startedAtMillis: Long?, lastTurnEnded: Boolean, stoppedByPerson: Boolean, failed: Boolean): TurnProgress = when {
            isRunning -> Working(startedAtMillis ?: System.currentTimeMillis())
            !lastTurnEnded -> Idle
            stoppedByPerson -> Cancelled
            failed -> Failed
            else -> Done
        }
    }
}

/** One thing to say: [seconds] is set for « Réfléchit depuis N s ». */
data class Announcement(val kind: Kind, val seconds: Long = 0L) {
    enum class Kind { WORKING, DONE, CANCELLED, FAILED }
}

/**
 * Pure policy (fake clocks in tests): while working, « Réfléchit depuis N s » at most every [intervalMs] (the first
 * after [intervalMs], so a quick answer is not talked over); each end is said once — « Réponse prête », « Annulé »,
 * « Échec » — and only after a turn this announcer saw start (opening a finished chat says nothing).
 */
class ProgressAnnouncements(private val intervalMs: Long = DEFAULT_INTERVAL_MS) {
    private var lastSaidAt: Long? = null
    private var workingSince: Long? = null
    private var sawWork = false
    private var lastEnd: TurnProgress? = null

    fun next(state: TurnProgress, now: Long): Announcement? = when (state) {
        is TurnProgress.Working -> {
            if (workingSince != state.startedAtMillis) { workingSince = state.startedAtMillis; lastSaidAt = state.startedAtMillis }
            sawWork = true; lastEnd = null
            val since = lastSaidAt ?: state.startedAtMillis
            if (now - since >= intervalMs) {
                lastSaidAt = now
                Announcement(Announcement.Kind.WORKING, ((now - state.startedAtMillis) / 1_000L).coerceAtLeast(1L))
            } else null
        }
        TurnProgress.Idle -> null
        else -> {
            if (!sawWork || lastEnd == state) null
            else {
                lastEnd = state; sawWork = false; workingSince = null
                Announcement(
                    when (state) {
                        TurnProgress.Cancelled -> Announcement.Kind.CANCELLED
                        TurnProgress.Failed -> Announcement.Kind.FAILED
                        else -> Announcement.Kind.DONE
                    },
                )
            }
        }
    }

    companion object { const val DEFAULT_INTERVAL_MS = 10_000L }
}

const val PROGRESS_ANNOUNCER_TAG = "v021t_progress_announcer"

/**
 * An invisible polite live region: TalkBack reads each new sentence without moving focus. The chat puts one beside
 * its live-work row and passes [TurnProgress.of]. Draws nothing and takes no touch.
 */
@Composable
fun ProgressAnnouncer(state: TurnProgress, clock: () -> Long = System::currentTimeMillis, tickMs: Long = 1_000L) {
    val policy = remember { ProgressAnnouncements() }
    val context = LocalContext.current
    var said by remember { mutableStateOf("") }
    fun words(a: Announcement): String = when (a.kind) {
        Announcement.Kind.WORKING -> context.getString(R.string.v021t_progress_working, durationWords(context, a.seconds))
        Announcement.Kind.DONE -> context.getString(R.string.v021t_progress_done)
        Announcement.Kind.CANCELLED -> context.getString(R.string.v021t_progress_cancelled)
        Announcement.Kind.FAILED -> context.getString(R.string.v021t_progress_failed)
    }
    LaunchedEffect(state) {
        policy.next(state, clock())?.let { said = words(it) }
        while (state is TurnProgress.Working) {
            delay(tickMs)
            policy.next(state, clock())?.let { said = words(it) }
        }
    }
    Box(
        Modifier.size(1.dp).testTag(PROGRESS_ANNOUNCER_TAG).semantics {
            liveRegion = LiveRegionMode.Polite
            if (said.isNotEmpty()) contentDescription = said
        },
    )
}

private fun durationWords(context: android.content.Context, seconds: Long): String = when {
    seconds >= 3_600 -> context.getString(R.string.ws_duration_hm, seconds / 3_600, (seconds % 3_600) / 60)
    seconds >= 60 -> context.getString(R.string.ws_duration_ms, seconds / 60, seconds % 60)
    else -> context.getString(R.string.ws_duration_s, seconds)
}
