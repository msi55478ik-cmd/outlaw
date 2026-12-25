package com.jarves.mh.ui.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/** What a spoken command did. Everything except the four *ED outcomes means: nothing happened. */
enum class VoiceOutcome {
    ALLOWED, DENIED, STOPPED, RESUMED,
    /** No card / no Stop / no « Reprendre » on screen for that word. */
    NO_TARGET,
    /** The app was not in the foreground when the word arrived. */
    BACKGROUND,
    /** The card on screen is not the one that was on screen when listening started (or it left). */
    CARD_CHANGED,
    /** Several cards are on screen: voice never picks one. */
    AMBIGUOUS,
}

/**
 * V1: the controls on screen right now that a spoken command may press — and only those.
 *
 * Safety contract (MASTER_SPEC §6.6, the 0.5 rule):
 * - a card registers here only while it is laid out inside the window ([voiceApprovalTarget]); it leaves on dispose
 *   or when it scrolls out of view;
 * - [snapshot] is taken when listening STARTS; ALLOW/DENY act only when exactly one card is on screen and it is that same
 *   card — a card that appeared, changed or left while the person spoke is never answered;
 * - nothing acts unless [isForeground] says the screen is resumed (no voice action in the background, ever);
 * - the action invoked is the card's own button lambda (the same `onDecision` / `onApproval` the tap calls, i.e. the
 *   same broker path with the same one-time answer); voice has no « Toujours » and no mode change;
 * - a snapshot answers at most one ALLOW/DENY.
 */
class VoiceTargets(private val isForeground: () -> Boolean = { true }) {
    class Card(val id: String, val allow: () -> Unit, val deny: () -> Unit)

    /** The approval card ids visible when listening started (one id, or none). */
    class Snapshot internal constructor(val cardId: String?, internal var used: Boolean = false)

    private val cards = LinkedHashMap<String, Card>()
    private var stop: (() -> Unit)? = null
    private var resume: (() -> Unit)? = null

    @Synchronized fun showCard(card: Card) { cards[card.id] = card }
    @Synchronized fun hideCard(id: String) { cards.remove(id) }
    @Synchronized fun setStop(action: (() -> Unit)?) { stop = action }
    @Synchronized fun setResume(action: (() -> Unit)?) { resume = action }

    @Synchronized fun visibleCardIds(): List<String> = cards.keys.toList()

    /** True when a spoken word could press something now (a card, Stop or « Reprendre » is on screen). */
    @Synchronized fun hasAnyTarget(): Boolean = cards.isNotEmpty() || stop != null || resume != null

    @Synchronized fun snapshot(): Snapshot = Snapshot(cards.keys.singleOrNull())

    @Synchronized fun dispatch(command: VoiceCommand, snapshot: Snapshot): VoiceOutcome {
        if (!isForeground()) return VoiceOutcome.BACKGROUND
        return when (command) {
            VoiceCommand.ALLOW, VoiceCommand.DENY -> {
                val id = snapshot.cardId ?: return if (cards.isEmpty()) VoiceOutcome.NO_TARGET else VoiceOutcome.CARD_CHANGED
                if (snapshot.used) return VoiceOutcome.CARD_CHANGED
                if (cards.size > 1) return VoiceOutcome.AMBIGUOUS
                val card = cards[id] ?: return if (cards.isEmpty()) VoiceOutcome.NO_TARGET else VoiceOutcome.CARD_CHANGED
                snapshot.used = true
                if (command == VoiceCommand.ALLOW) {
                    card.allow(); VoiceOutcome.ALLOWED
                } else {
                    card.deny(); VoiceOutcome.DENIED
                }
            }
            VoiceCommand.STOP -> stop?.let { it(); VoiceOutcome.STOPPED } ?: VoiceOutcome.NO_TARGET
            VoiceCommand.RESUME -> resume?.let { it(); VoiceOutcome.RESUMED } ?: VoiceOutcome.NO_TARGET
        }
    }
}

/** Null outside a chat (previews, other screens): the modifiers below then do nothing. */
val LocalVoiceTargets = staticCompositionLocalOf<VoiceTargets?> { null }

/**
 * Registers this approval card as the one a spoken « autorise » / « refuse » may press while it is laid out on screen.
 * [allow] / [deny] MUST be the very lambdas the card's buttons call.
 */
fun Modifier.voiceApprovalTarget(id: String, allow: () -> Unit, deny: () -> Unit): Modifier = composed {
    val targets = LocalVoiceTargets.current ?: return@composed this
    val currentAllow = rememberUpdatedState(allow)
    val currentDeny = rememberUpdatedState(deny)
    val card = androidx.compose.runtime.remember(id) {
        VoiceTargets.Card(id, allow = { currentAllow.value() }, deny = { currentDeny.value() })
    }
    DisposableEffect(targets, id) { onDispose { targets.hideCard(id) } }
    onGloballyPositioned { coords ->
        val b = coords.boundsInWindow()
        if (coords.isAttached && b.width > 0f && b.height > 0f) targets.showCard(card) else targets.hideCard(id)
    }
}

/** The composer's Stop while a run runs (null = no Stop on screen). */
@Composable
fun VoiceStopTarget(onStop: (() -> Unit)?) {
    val targets = LocalVoiceTargets.current ?: return
    val current = rememberUpdatedState(onStop)
    val visible = onStop != null
    SideEffect {
        val press: (() -> Unit)? = if (visible) {
            { current.value?.invoke() }
        } else {
            null
        }
        targets.setStop(press)
    }
    DisposableEffect(targets) { onDispose { targets.setStop(null) } }
}

/** The « Reprendre » button of an interrupted turn while it is on screen. */
fun Modifier.voiceResumeTarget(onResume: () -> Unit): Modifier = composed {
    val targets = LocalVoiceTargets.current ?: return@composed this
    val current = rememberUpdatedState(onResume)
    val action = androidx.compose.runtime.remember { { current.value() } }
    DisposableEffect(targets) { onDispose { targets.setResume(null) } }
    onGloballyPositioned { coords ->
        val b = coords.boundsInWindow()
        targets.setResume(if (coords.isAttached && b.width > 0f && b.height > 0f) action else null)
    }
}
