package com.jarves.mh.ui.voice

import com.jarves.mh.ui.design.OutlawIcons
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jarves.mh.R
import com.jarves.mh.ui.haptics.HapticEvent
import com.jarves.mh.ui.haptics.LocalHaptics
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionFadeIn
import com.jarves.mh.ui.motion.motionFadeOut
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme
import java.util.Locale

/** The microphone permission, behind an interface so its denied / permanently denied flows are tested. */
interface MicPermission {
    fun granted(): Boolean
    /** Asks Android; [onResult] says granted, and if not whether Android will no longer ask (« Ne plus demander »). */
    fun request(onResult: (granted: Boolean, permanentlyDenied: Boolean) -> Unit)
    fun openSettings()
}

/** Tests provide a fake; null = the real Android permission. */
val LocalMicPermission = staticCompositionLocalOf<MicPermission?> { null }

/** What the hint line under the field says when the mic cannot listen. */
enum class MicBlock { NO_RECOGNIZER, DENIED, DENIED_FOREVER }

/** The app's language for dictation: fr → fr-FR, a bare language gets its usual country, else the phone's locale. */
fun dictationLocale(appLocale: Locale?): Locale {
    val l = appLocale?.takeIf { it.language.isNotBlank() } ?: Locale.getDefault()
    if (l.country.isNotBlank()) return l
    return when (l.language) {
        "fr" -> Locale.FRANCE
        "en" -> Locale.US
        "es" -> Locale.forLanguageTag("es-ES")
        "ar" -> Locale.forLanguageTag("ar-SA")
        "hi" -> Locale.forLanguageTag("hi-IN")
        "ru" -> Locale.forLanguageTag("ru-RU")
        "zh" -> Locale.forLanguageTag("zh-CN")
        else -> l
    }
}

@Stable
class ComposerVoice internal constructor(
    internal val controller: VoiceInputController?,
    internal val available: Boolean,
    private val permission: MicPermission,
    /** 0.2.5 item 10b: the local model to offer once (null = nothing to offer: offered already, installed, or a test). */
    private val offerCheck: () -> LocalDictation.Model? = { null },
    private val onOffer: (LocalDictation.Model?, Boolean) -> Unit = { _, _ -> },
) {
    /** 0.2.5 item 10b: the one-time offer of local dictation shown before the mic's first use. */
    internal var offer by mutableStateOf<LocalDictation.Model?>(null)

    internal fun answerOffer(download: Boolean) {
        val m = offer
        offer = null
        onOffer(m, download)
        onMicTap()
    }

    internal var block by mutableStateOf<MicBlock?>(null)

    /** DS-E #46: true while the mic listens, so the composer hides its « Demande à Outlaw… » hint. */
    val isListening: Boolean
        @Composable get() = (controller?.state?.collectAsState()?.value ?: VoiceUi.Idle) is VoiceUi.Listening
    internal var rationale by mutableStateOf(false)

    /** DRFIX MUST 4: the words heard so far while the mic listens (blank before the first word), null when it does not. */
    val listeningPartial: String?
        @Composable get() = ((controller?.state?.collectAsState()?.value ?: VoiceUi.Idle) as? VoiceUi.Listening)?.partial

    /** DRFIX MUST 4: the live voice level (0..1) while listening, 0 otherwise; it drives the red dot. */
    val listeningLevel: Float
        @Composable get() = ((controller?.state?.collectAsState()?.value ?: VoiceUi.Idle) as? VoiceUi.Listening)?.level ?: 0f

    internal fun onMicTap() {
        val c = controller
        if (!available || c == null) {
            block = MicBlock.NO_RECOGNIZER
            return
        }
        if (c.isListening) {
            c.stop()
            return
        }
        offerCheck()?.let { m -> offer = m; return }
        c.dismiss()
        if (permission.granted()) {
            block = null
            c.start()
        } else {
            rationale = true
        }
    }

    internal fun onRationaleAccepted() {
        rationale = false
        permission.request { granted, forever ->
            if (granted) {
                block = null
                controller?.start()
            } else {
                block = if (forever) MicBlock.DENIED_FOREVER else MicBlock.DENIED
            }
        }
    }

    internal fun openSettings() = permission.openSettings()
}

/**
 * The composer's dictation + voice commands. [onInsert] receives the final words (the composer puts them at the cursor;
 * it never sends). Listening stops on a second tap, on an error, when the app goes to the background and when the
 * composer leaves the screen.
 */
@Composable
fun rememberComposerVoice(onInsert: (String) -> Unit): ComposerVoice {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val factory = LocalSpeechEngineFactory.current
    val targets = LocalVoiceTargets.current
    val haptics = LocalHaptics.current
    val permission = LocalMicPermission.current ?: rememberAndroidMicPermission()
    val appLocale = LocalConfiguration.current.locales.let { if (it.isEmpty) null else it[0] }
    val locale = dictationLocale(appLocale)
    val currentInsert = rememberUpdatedState(onInsert)
    val currentLocale = rememberUpdatedState(locale)
    val engine = remember(factory, inPreview) { if (inPreview) null else factory.create(context) }
    var offline by remember { mutableStateOf(false) }
    val controller = remember(engine, targets) {
        engine?.let {
            VoiceInputController(
                engine = it,
                targets = targets,
                insert = { text -> currentInsert.value(text) },
                locale = { currentLocale.value },
                preferOffline = { offline || !context.isOnline() },
                frenchUi = { currentLocale.value.language == "fr" },
                onCommand = { outcome ->
                    haptics.perform(
                        when (outcome) {
                            VoiceOutcome.ALLOWED, VoiceOutcome.RESUMED -> HapticEvent.Confirm
                            VoiceOutcome.DENIED, VoiceOutcome.STOPPED -> HapticEvent.Reject
                            else -> HapticEvent.Tick
                        },
                        explicitTap = true,
                    )
                },
            )
        }
    }
    val available = remember(engine) { engine?.isAvailable() == true }
    LaunchedEffect(engine, locale) {
        if (engine != null && available) engine.checkOffline(locale) { offline = it }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) controller?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller?.release()
        }
    }
    val offerCheck = remember(inPreview, factory) {
        {
            // A test's fake engine (or a preview) is never offered the download.
            if (inPreview || factory !== DefaultSpeechEngineFactory || LocalDictation.offered(context)) null
            else LocalDictation.modelFor(currentLocale.value)?.takeIf { !LocalDictation.installed(context, it) }
        }
    }
    val onOffer = remember { { m: LocalDictation.Model?, download: Boolean -> LocalDictation.setOffered(context); if (download && m != null) LocalDictation.download(context, m) } }
    return remember(controller, available, permission) { ComposerVoice(controller, available, permission, offerCheck, onOffer) }
}

/** The mic button, before Send. Its scale follows the voice level while listening (spring tokens, reduced motion aware). */
@Composable
fun ComposerMicButton(voice: ComposerVoice) {
    val c = OutlawTheme.colors
    val haptics = LocalHaptics.current
    val state = voice.controller?.state?.collectAsState()?.value ?: VoiceUi.Idle
    val listening = state is VoiceUi.Listening
    val level = (state as? VoiceUi.Listening)?.level ?: 0f
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(
        targetValue = if (listening && !reduced) 1f + 0.18f * level else 1f,
        animationSpec = motionSpec(OutlawSprings.press, reduced),
        label = "micLevel",
    )
    val description = stringResource(
        when {
            !voice.available -> R.string.v1_mic_unavailable
            listening -> R.string.v1_mic_stop
            else -> R.string.v1_mic_start
        },
    )
    IconButton(
        onClick = {
            haptics.perform(HapticEvent.Select, explicitTap = true)
            voice.onMicTap()
        },
        modifier = Modifier.testTag(MIC_TAG),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .scale(scale)
                // DS-E #46: stop = a textPrimary disc (primary), never an amber fill; amber stays for states.
                .background(if (listening) c.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when {
                    !voice.available -> OutlawIcons.MicOff
                    listening -> OutlawIcons.Stop
                    else -> OutlawIcons.Mic
                },
                contentDescription = description,
                tint = when {
                    listening -> c.onPrimary
                    !voice.available -> c.textTertiary
                    else -> c.textSecondary
                },
                modifier = Modifier.size(20.dp),
            )
        }
    }
    voice.offer?.let { m ->
        AlertDialog(
            onDismissRequest = { voice.answerOffer(false) },
            title = { Text(stringResource(R.string.v025_dict_offer_title)) },
            text = { Text(dictationOfferBody(m)) },
            confirmButton = { TextButton(onClick = { voice.answerOffer(true) }, modifier = Modifier.testTag("v025-dict-download")) { Text(stringResource(R.string.v025_dict_offer_yes)) } },
            dismissButton = { TextButton(onClick = { voice.answerOffer(false) }) { Text(stringResource(R.string.v025_dict_offer_no)) } },
        )
    }
    if (voice.rationale) {
        AlertDialog(
            onDismissRequest = { voice.rationale = false },
            title = { Text(stringResource(R.string.v1_mic_rationale_title)) },
            text = { Text(stringResource(R.string.v1_mic_rationale_body)) },
            confirmButton = { TextButton(onClick = { voice.onRationaleAccepted() }) { Text(stringResource(R.string.v1_mic_rationale_continue)) } },
            dismissButton = { TextButton(onClick = { voice.rationale = false }) { Text(stringResource(R.string.v1_mic_rationale_later)) } },
        )
    }
}

/**
 * DRFIX MUST 4: what sits at the trailing end of the composer's bottom row. While the mic listens its stop disc takes
 * the place of Send (never beside a disabled Send); a running turn keeps its own Stop beside it.
 */
internal enum class ComposerTrailing { SEND_OR_STOP, STOP_SIDE_AND_SEND, MIC_STOP, RUN_STOP_AND_MIC_STOP }

internal fun composerTrailing(listening: Boolean, running: Boolean, canSend: Boolean): ComposerTrailing = when {
    listening && running -> ComposerTrailing.RUN_STOP_AND_MIC_STOP
    listening -> ComposerTrailing.MIC_STOP
    running && canSend -> ComposerTrailing.STOP_SIDE_AND_SEND
    else -> ComposerTrailing.SEND_OR_STOP
}

/** 0.2.0 F5 (WhatsApp, Dot): what the send slot holds when nothing is being dictated. */
internal enum class SendSlot { MIC_ONLY, SEND_ONLY, MIC_AND_SEND }

/**
 * 0.2.0 F5: in a chat with agents the mic and the send arrow share one slot — empty field: the mic alone (no grey arrow);
 * something to send: the emerald arrow alone (its bounce); a running turn: the mic beside Stop. Elsewhere (main and code
 * chats keep their design) the mic always sits beside the arrow, as before.
 */
internal fun composerSendSlot(swap: Boolean, running: Boolean, canSend: Boolean): SendSlot = when {
    running -> SendSlot.MIC_AND_SEND
    // Design loop r7 (judges r6 + r6b: a grey disabled arrow on the grey field reads as a broken button): an empty field
    // shows the mic alone in every chat (ChatGPT / Claude); the main chat keeps the mic beside the arrow once there is text.
    canSend -> if (swap) SendSlot.SEND_ONLY else SendSlot.MIC_AND_SEND
    else -> SendSlot.MIC_ONLY
}

/** DRFIX MUST 4: the first line of an empty composer while listening: the heard words, or « J’écoute… » before them. */
internal fun listeningLineText(partial: String?, placeholder: String): String = partial?.takeIf { it.isNotBlank() } ?: placeholder

/**
 * DRFIX MUST 4: line 1 of the field while the mic listens and nothing is typed: a red dot whose size follows the voice
 * level (a live meter, still under reduced motion) and the words heard at body size, else « J’écoute… ».
 */
@Composable
fun ComposerListeningLine(partial: String?, level: Float) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val dot by animateFloatAsState(
        targetValue = if (reduced) 1f else 0.75f + 0.5f * level.coerceIn(0f, 1f),
        animationSpec = motionSpec(OutlawSprings.press, reduced),
        label = "listeningDot",
    )
    val placeholder = stringResource(R.string.v1_listening)
    Row(
        Modifier.testTag(LISTENING_LINE_TAG).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(LISTENING_DOT).scale(dot).background(c.danger, CircleShape))
        Spacer(Modifier.width(8.dp))
        // 0.2.3 (x-refs/videos/grokbot-dictation): the words write themselves while the person speaks — the newest word,
        // still being recognised, is paler; a small live waveform follows the voice at the end of the line.
        val heard = listeningLineText(partial, placeholder)
        val (settled, newest) = if (partial.isNullOrBlank()) heard to "" else streamingSplit(heard)
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(settled)
                if (newest.isNotEmpty()) {
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = c.textTertiary))
                    append(newest)
                    pop()
                }
            },
            style = MaterialTheme.typography.bodyLarge,
            color = if (partial.isNullOrBlank()) c.textTertiary else c.textPrimary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (!partial.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            DictationWave(level, reduced)
        }
    }
}

/** 0.2.3: « …ask Evan why » + « there »: the settled words and the newest one (with its leading space), for the paler tail. */
internal fun streamingSplit(text: String): Pair<String, String> {
    val t = text.trimEnd()
    val at = t.lastIndexOf(' ')
    return if (at <= 0) "" to t else t.substring(0, at) to t.substring(at)
}

/** 0.2.3: five thin bars that follow the voice level (Grok Bot's composer waveform); still under reduced motion. */
@Composable
private fun DictationWave(level: Float, reduced: Boolean) {
    val c = OutlawTheme.colors
    val history = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateListOf(0f, 0f, 0f, 0f, 0f) }
    androidx.compose.runtime.LaunchedEffect(level) {
        history.removeAt(0); history.add(level.coerceIn(0f, 1f))
    }
    Row(Modifier.height(16.dp).testTag(DICTATION_WAVE_TAG), verticalAlignment = Alignment.CenterVertically) {
        history.forEachIndexed { i, v ->
            if (i > 0) Spacer(Modifier.width(2.dp))
            val h = if (reduced) 8f else 4f + 12f * v
            // Springs only (SPEC): each bar eases to the new level; under reduced motion the bars stay still.
            val hd by androidx.compose.animation.core.animateDpAsState(
                h.dp,
                com.jarves.mh.ui.motion.outlawSpring(com.jarves.mh.ui.motion.OutlawSprings.ticker),
                label = "wave$i",
            )
            Box(Modifier.width(2.dp).height(if (reduced) h.dp else hd).background(c.textSecondary, CircleShape))
        }
    }
}

const val DICTATION_WAVE_TAG = "dictation-wave"


/**
 * One line under the field: the words being heard, the command heard and what it did, or why the mic cannot listen.
 * DRFIX MUST 4: [showListening] false when the heard words already sit on line 1 of an empty field.
 */
@Composable
fun ComposerVoiceHint(voice: ComposerVoice, showListening: Boolean = true) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val state = voice.controller?.state?.collectAsState()?.value ?: VoiceUi.Idle
    val block = voice.block
    val listeningText = stringResource(R.string.v1_listening)
    val line: String? = when {
        state is VoiceUi.Listening -> if (showListening) state.partial.ifBlank { listeningText } else null
        state is VoiceUi.Heard -> stringResource(R.string.v1_heard, state.word, stringResource(outcomeRes(state.command, state.outcome)))
        state is VoiceUi.Failed -> stringResource(errorRes(state.error))
        block != null -> stringResource(
            when (block) {
                MicBlock.NO_RECOGNIZER -> R.string.v1_no_recognizer
                MicBlock.DENIED -> R.string.v1_mic_denied
                MicBlock.DENIED_FOREVER -> R.string.v1_mic_denied_forever
            },
        )
        else -> null
    }
    if (state is VoiceUi.Heard || state is VoiceUi.Failed) {
        LaunchedEffect(state) {
            kotlinx.coroutines.delay(FEEDBACK_MS)
            voice.controller?.dismiss()
        }
    }
    AnimatedVisibility(
        visible = line != null,
        enter = motionFadeIn(OutlawSprings.enter, reduced),
        exit = motionFadeOut(OutlawSprings.dismiss, reduced),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(HINT_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                line.orEmpty(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                // DS-E #46: the words being heard are the main text while listening (the field hint is hidden).
                color = if (state is VoiceUi.Listening) c.textPrimary else c.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (block == MicBlock.DENIED || block == MicBlock.DENIED_FOREVER) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { voice.openSettings() }) { Text(stringResource(R.string.v1_open_settings)) }
            }
            // FA-1 (FEATURE_AUDIT #11): no recogniser (common on Tecno/Infinix without Google services) is no longer a
            // dead end: one tap opens the store page of Google's speech service. Nothing installs on its own.
            if (block == MicBlock.NO_RECOGNIZER) {
                val context = androidx.compose.ui.platform.LocalContext.current
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { openSpeechServiceStore(context) }) { Text(stringResource(R.string.v1_install_speech)) }
            }
        }
    }
}

/** FA-1: the store page of Google's speech recognition service (Play Store app, else the web page). */
internal const val SPEECH_SERVICE_PACKAGE = "com.google.android.tts"

private fun openSpeechServiceStore(context: android.content.Context) {
    val market = Intent(Intent.ACTION_VIEW, "market://details?id=$SPEECH_SERVICE_PACKAGE".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val web = Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$SPEECH_SERVICE_PACKAGE".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(market) }.onFailure { runCatching { context.startActivity(web) } }
}

private fun outcomeRes(command: VoiceCommand, outcome: VoiceOutcome): Int = when (outcome) {
    VoiceOutcome.ALLOWED -> R.string.v1_did_allow
    VoiceOutcome.DENIED -> R.string.v1_did_deny
    VoiceOutcome.STOPPED -> R.string.v1_did_stop
    VoiceOutcome.RESUMED -> R.string.v1_did_resume
    VoiceOutcome.BACKGROUND, VoiceOutcome.CARD_CHANGED -> R.string.v1_nothing_card_changed
    VoiceOutcome.AMBIGUOUS -> R.string.v1_nothing_several_cards
    VoiceOutcome.NO_TARGET -> when (command) {
        VoiceCommand.ALLOW, VoiceCommand.DENY -> R.string.v1_nothing_no_card
        VoiceCommand.STOP -> R.string.v1_nothing_no_run
        VoiceCommand.RESUME -> R.string.v1_nothing_no_resume
    }
}

private fun errorRes(error: VoiceError): Int = when (error) {
    VoiceError.NO_MATCH -> R.string.v1_err_no_match
    VoiceError.NETWORK -> R.string.v1_err_network
    VoiceError.NO_PERMISSION -> R.string.v1_mic_denied
    VoiceError.BUSY -> R.string.v1_err_busy
    VoiceError.AUDIO -> R.string.v1_err_audio
    VoiceError.LANGUAGE -> R.string.v1_err_language
    VoiceError.OTHER -> R.string.v1_err_other
}

const val MIC_TAG = "composer_mic"
const val HINT_TAG = "composer_voice_hint"
const val LISTENING_LINE_TAG = "composer_listening_line"
internal val LISTENING_DOT = 8.dp
private const val FEEDBACK_MS = 4_000L

private fun Context.isOnline(): Boolean = runCatching {
    val cm = getSystemService(ConnectivityManager::class.java)
    cm?.activeNetwork != null
}.getOrDefault(true)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun rememberAndroidMicPermission(): MicPermission {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<((Boolean, Boolean) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val activity = context.findActivity()
        // After a refusal Android only shows the rationale flag while it will still ask; false = « Ne plus demander ».
        val forever = !granted && activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        pending?.invoke(granted, forever)
        pending = null
    }
    return remember(context, launcher) {
        object : MicPermission {
            override fun granted(): Boolean =
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

            override fun request(onResult: (granted: Boolean, permanentlyDenied: Boolean) -> Unit) {
                pending = onResult
                runCatching { launcher.launch(Manifest.permission.RECORD_AUDIO) }.onFailure {
                    pending = null
                    onResult(false, false)
                }
            }

            override fun openSettings() {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:" + context.packageName).toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
    }
}
