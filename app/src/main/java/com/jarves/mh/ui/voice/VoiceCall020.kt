package com.jarves.mh.ui.voice

import com.jarves.mh.ui.theme.composerDisc
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.theme.OutlawTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * OUTLAW 0.2.0 lot R: a voice call with an agent — the phone's own recognition and voice. The call only SENDS the
 * person's sentences as messages (the same path as typing) and reads the agent's answers aloud; hanging up never stops
 * the work it started. After the call a pill « Appel · 3 min » sits in the thread and opens the transcript.
 */

/** R3: the call's settings — voice (null = the phone's default), speed 0.5× to 1.5×, language automatic or the app's. */
data class CallSettings(val voice: String? = null, val speed: Float = 1f, val autoLanguage: Boolean = true) {
    companion object {
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 1.5f
        fun clampSpeed(s: Float): Float = (Math.round(s.coerceIn(MIN_SPEED, MAX_SPEED) * 4f) / 4f)
    }
}

class CallPrefs(context: android.content.Context) {
    private val p = context.getSharedPreferences("outlaw_call", 0)
    fun read(): CallSettings = CallSettings(p.getString("voice", null), CallSettings.clampSpeed(p.getFloat("speed", 1f)), p.getBoolean("auto", true))
    fun write(s: CallSettings) { p.edit().putString("voice", s.voice).putFloat("speed", CallSettings.clampSpeed(s.speed)).putBoolean("auto", s.autoLanguage).apply() }
}

/** R4: one finished call — when, how long, the last message it left, and what was said (true = the person). */
data class CallRecord(val startedAt: Long, val durationMs: Long, val afterMessageId: String, val lines: List<Pair<Boolean, String>>) {
    /** Whole minutes, at least 1 (« Appel · 3 min »). */
    val minutes: Int get() = ((durationMs + 30_000) / 60_000).toInt().coerceAtLeast(1)
}

class CallLog(private val file: File) {
    fun all(): List<CallRecord> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val l = o.getJSONArray("lines")
            CallRecord(o.getLong("at"), o.getLong("ms"), o.getString("after"), (0 until l.length()).map { k -> l.getJSONObject(k).let { it.getBoolean("me") to it.getString("t") } })
        }
    }.getOrDefault(emptyList())

    fun add(r: CallRecord) {
        val a = JSONArray()
        (all() + r).takeLast(200).forEach { c ->
            a.put(JSONObject().put("at", c.startedAt).put("ms", c.durationMs).put("after", c.afterMessageId)
                .put("lines", JSONArray().apply { c.lines.forEach { (me, t) -> put(JSONObject().put("me", me).put("t", t.take(2_000))) } }))
        }
        file.parentFile?.mkdirs()
        file.writeText(a.toString())
    }

    fun after(messageId: String): List<CallRecord> = all().filter { it.afterMessageId == messageId }

    companion object {
        fun forChat(filesDir: File, chatId: String): CallLog = CallLog(File(File(filesDir, "outlaw-calls"), chatId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json"))
    }
}

/** R1: opens a call in this chat (null outside an agent's chat: no wave button). */
val LocalStartCall = staticCompositionLocalOf<(() -> Unit)?> { null }

/** R4: the calls that end after a message (null = none drawn). */
val LocalCallsAfter = staticCompositionLocalOf<((String) -> List<CallRecord>)?> { null }

const val CALL_WAVE_TAG = "v020-call-wave"
const val CALL_SCREEN_TAG = "v020-call-screen"
const val CALL_HANGUP_TAG = "v020-call-hangup"
const val CALL_TIMER_TAG = "v020-call-timer"
const val CALL_TYPE_TAG = "v020-call-type"
const val CALL_PILL_TAG = "v020-call-pill"

/** « 3:07 » (minutes:seconds). */
fun callClock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

/** R1: the « onde » button that starts a call, where the arrow sits when the composer is empty. */
@Composable
fun CallWaveButton(onClick: () -> Unit) {
    val c = OutlawTheme.colors
    IconButton(onClick = onClick, modifier = Modifier.testTag(CALL_WAVE_TAG)) {
        // OUTLAW 0.2.2: emerald, the one action colour (it was a black disc).
        Box(Modifier.size(34.dp).clip(CircleShape).background(c.composerDisc()), contentAlignment = Alignment.Center) {
            Icon(OutlawIcons.AudioLines, stringResource(R.string.v020_call_start), tint = c.onSend, modifier = Modifier.size(18.dp))
        }
    }
}

/** What the call screen shows (the controller fills it; tests draw it directly). */
data class CallUi(val listening: Boolean, val speaking: Boolean, val level: Float, val elapsedMs: Long, val heard: String = "")

/**
 * R1/R2: the call screen — the agent's big mascot moving with the voice (still under reduced motion), the timer, what
 * was just heard, a field to type during the call (sent like any message), and the red hang-up.
 */
@Composable
fun VoiceCallScreen(agent: PersonalAgent?, ui: CallUi, onHangUp: () -> Unit, onType: (String) -> Unit, onSettings: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val pulse by animateFloatAsState(if (reduced) 1f else 1f + 0.12f * ui.level.coerceIn(0f, 1f), label = "callPulse")
    var typed by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().padding(20.dp).testTag(CALL_SCREEN_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(agent?.name ?: stringResource(R.string.app_name), style = IosType.headline, color = Color.White, modifier = Modifier.weight(1f))
            if (onSettings != null) IconButton(onClick = onSettings) { Icon(OutlawIcons.Settings, stringResource(R.string.v020_call_settings), tint = Color.White) }
        }
        Text(callClock(ui.elapsedMs), style = IosType.callout, color = Color(0xFFB0B0B8), modifier = Modifier.testTag(CALL_TIMER_TAG))
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(220.dp).scale(pulse), contentAlignment = Alignment.Center) {
            if (agent != null) com.jarves.mh.ui.myagents.AgentAvatar(agent, 200.dp, running = ui.speaking)
            else Box(Modifier.size(200.dp).clip(CircleShape).background(Color(0xFF2A2A2A)))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(if (ui.speaking) R.string.v020_call_speaking else if (ui.listening) R.string.v020_call_listening else R.string.v020_call_thinking),
            style = IosType.callout, color = Color(0xFFB0B0B8),
        )
        if (ui.heard.isNotBlank()) Text(ui.heard, style = IosType.body, color = Color.White, maxLines = 3, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.weight(1f))
        // R2: typing during the call — sent like any message; the call goes on.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = typed, onValueChange = { typed = it.take(4_000) }, singleLine = false, maxLines = 3,
                placeholder = { Text(stringResource(R.string.v020_call_type), color = Color(0xFF8A8A93)) },
                modifier = Modifier.weight(1f).testTag(CALL_TYPE_TAG),
            )
            IconButton(onClick = { if (typed.isNotBlank()) { onType(typed.trim()); typed = "" } }, enabled = typed.isNotBlank()) {
                Icon(OutlawIcons.ArrowUp, stringResource(R.string.v020_q_send), tint = Color.White)
            }
        }
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(Color(0xFFE5484D)).clickable(role = Role.Button, onClick = onHangUp).testTag(CALL_HANGUP_TAG),
            contentAlignment = Alignment.Center,
        ) { Icon(OutlawIcons.PhoneOff, stringResource(R.string.v020_call_hangup), tint = Color.White, modifier = Modifier.size(30.dp)) }
    }
}

/** R3: voice, speed (0.5× to 1.5×), automatic language. [voices] are the phone's voice names for the language. */
@Composable
fun CallSettingsSection(settings: CallSettings, voices: List<String>, onChange: (CallSettings) -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.v020_call_settings), style = IosType.headline, color = c.textPrimary)
        Text(stringResource(R.string.v020_call_speed, "%.2f".format(settings.speed).trimEnd('0').trimEnd('.', ',') + "×"), style = IosType.callout, color = c.textPrimary)
        // OUTLAW 0.2.2 B2 (A3-9): the one Material 3 slider in emerald, shared with every other slider.
        com.jarves.mh.ui.design.ios.IosSlider(
            value = settings.speed, onValueChange = { onChange(settings.copy(speed = CallSettings.clampSpeed(it))) },
            valueRange = CallSettings.MIN_SPEED..CallSettings.MAX_SPEED, steps = 3,
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.v020_call_auto_lang), style = IosType.callout, color = c.textPrimary, modifier = Modifier.weight(1f))
            com.jarves.mh.ui.design.ios.OutlawSwitch(checked = settings.autoLanguage, onCheckedChange = { onChange(settings.copy(autoLanguage = it)) }, contentDescription = stringResource(R.string.v020_call_auto_lang))
        }
        Text(stringResource(R.string.v020_call_voice), style = IosType.footnote, color = c.textSecondary)
        // The phone's voice ids (« fr-fr-x-vlf-local ») are never shown: « Voix 1 », « Voix 2 »…
        (listOf<String?>(null) + voices.take(6)).forEachIndexed { n, v ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.RadioButton) { onChange(settings.copy(voice = v)) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (v == null) stringResource(R.string.v020_call_voice_default) else stringResource(R.string.v020_call_voice_n, n), style = IosType.callout, color = c.textPrimary, modifier = Modifier.weight(1f))
                if (settings.voice == v) Icon(OutlawIcons.Check, null, tint = c.accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** R4: « Appel · 3 min » under the message the call ended on; a tap shows what was said. */
@Composable
fun CallPill(record: CallRecord, agentName: String) {
    val c = OutlawTheme.colors
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.padding(vertical = 6.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f)).clickable(role = Role.Button) { open = !open }
                .padding(horizontal = 14.dp, vertical = 8.dp).testTag(CALL_PILL_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(OutlawIcons.Phone, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.v020_call_pill, record.minutes), style = IosType.footnote, color = c.textSecondary)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            record.lines.forEach { (me, t) ->
                Text((if (me) stringResource(R.string.v020_call_you) else agentName) + "\u202f: " + t, style = IosType.footnote, color = c.textPrimary)
            }
        }
    }
}


/**
 * R1/R2: one call's engine — listens with the phone's recognition, hands each sentence to [send] (the chat's own send),
 * reads [speakAnswer]ed text with the phone's voice at the chosen speed, then listens again. [hangUp] stops listening
 * and speaking only: the work the call started keeps running.
 */
class VoiceCallController(
    private val context: android.content.Context,
    private var settings: CallSettings,
    private val send: (String) -> Unit,
    private val engine: SpeechEngine = AndroidSpeechEngine(context),
) {
    private val startedAt = System.currentTimeMillis()
    val lines = mutableListOf<Pair<Boolean, String>>()
    var ui by mutableStateOf(CallUi(listening = false, speaking = false, level = 0f, elapsedMs = 0))
        private set
    private var tts: android.speech.tts.TextToSpeech? = null
    private var ended = false

    fun start() { listen() }

    /** R3: new settings apply from the next sentence read aloud. */
    fun apply(s: CallSettings) { settings = s }

    fun tick() { ui = ui.copy(elapsedMs = System.currentTimeMillis() - startedAt) }

    private fun locale(): java.util.Locale = if (settings.autoLanguage) java.util.Locale.getDefault() else context.resources.configuration.locales[0]

    private fun listen() {
        if (ended || !engine.isAvailable()) return
        ui = ui.copy(listening = true, speaking = false)
        engine.start(locale(), preferOffline = false, listener = object : SpeechEngine.Listener {
            override fun onLevel(level: Float) { ui = ui.copy(level = level) }
            override fun onPartial(text: String) { ui = ui.copy(heard = text) }
            override fun onFinal(candidates: List<String>) {
                val t = candidates.firstOrNull()?.trim().orEmpty()
                ui = ui.copy(listening = false, level = 0f, heard = t)
                if (t.isNotEmpty()) { lines += true to t; send(t) } else listen()
            }
            override fun onError(error: VoiceError) {
                ui = ui.copy(listening = false, level = 0f)
                if (error == VoiceError.NO_MATCH) listen()
            }
        })
    }

    /** R2: a typed line during the call — sent like any message, kept in the transcript. */
    fun typed(text: String) { lines += true to text; send(text) }

    /** The agent's answer: read aloud, then the call listens again. */
    fun speakAnswer(markdown: String) {
        if (ended) return
        val text = ReadAloudText.prepare(markdown).trim()
        if (text.isEmpty()) { listen(); return }
        lines += false to text
        engine.cancel()
        ui = ui.copy(listening = false, speaking = true, level = 0f)
        val t = tts
        if (t == null) {
            tts = android.speech.tts.TextToSpeech(context.applicationContext) { status ->
                if (status == android.speech.tts.TextToSpeech.SUCCESS) say(text) else { ui = ui.copy(speaking = false); listen() }
            }
        } else say(text)
    }

    private fun say(text: String) {
        val t = tts ?: return
        t.setSpeechRate(settings.speed)
        settings.voice?.let { name -> t.voices?.firstOrNull { it.name == name }?.let { t.voice = it } }
        t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId?.endsWith("#last") == true) android.os.Handler(android.os.Looper.getMainLooper()).post { ui = ui.copy(speaking = false); listen() } }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { android.os.Handler(android.os.Looper.getMainLooper()).post { ui = ui.copy(speaking = false); listen() } }
        })
        val parts = ReadAloudText.chunks(text)
        parts.forEachIndexed { i, p ->
            t.speak(p, if (i == 0) android.speech.tts.TextToSpeech.QUEUE_FLUSH else android.speech.tts.TextToSpeech.QUEUE_ADD, null, "call#$i" + if (i == parts.lastIndex) "#last" else "")
        }
    }

    /** Ends the call (listening and speaking stop; nothing else does). Returns how long it lasted. */
    fun hangUp(): Long {
        ended = true
        runCatching { engine.cancel(); engine.release() }
        runCatching { tts?.stop(); tts?.shutdown() }
        return System.currentTimeMillis() - startedAt
    }

    /** R3: the phone's voices for the call's language (empty until the voice engine is up). */
    fun voices(): List<String> = voicesOf(tts, locale())

    /** The phone's voice names for the language (for R3), empty when it has none. */
    companion object {
        fun voicesOf(tts: android.speech.tts.TextToSpeech?, locale: java.util.Locale): List<String> =
            runCatching { tts?.voices.orEmpty().filter { it.locale.language == locale.language && !it.isNetworkConnectionRequired }.map { it.name }.sorted() }.getOrDefault(emptyList())
    }
}

/**
 * R1: the call over the chat — starts listening, reads each finished answer of the agent, hangs up into a pill.
 * [messages] / [running] are the chat's; [onSend] its send. Nothing here stops a run.
 */
@Composable
fun VoiceCallHost(
    agent: PersonalAgent?,
    lastAnswer: Pair<String, String>?,
    running: Boolean,
    lastMessageId: () -> String?,
    onSend: (String) -> Unit,
    onEnded: (CallRecord?) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember { CallPrefs(context).read() }
    val controller = remember { VoiceCallController(context, settings, onSend) }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok -> if (ok) controller.start() }
    val startAnswer = remember { lastAnswer?.first }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) controller.start()
        else permission.launch(android.Manifest.permission.RECORD_AUDIO)
        while (true) { controller.tick(); kotlinx.coroutines.delay(500) }
    }
    // A finished answer that arrived during the call (not the one on screen when it began) is read aloud.
    androidx.compose.runtime.LaunchedEffect(lastAnswer?.first, running) {
        val a = lastAnswer ?: return@LaunchedEffect
        if (!running && a.first != startAnswer) controller.speakAnswer(a.second)
    }
    val end = {
        val ms = controller.hangUp()
        onEnded(lastMessageId()?.takeIf { controller.lines.isNotEmpty() }?.let { CallRecord(System.currentTimeMillis() - ms, ms, it, controller.lines.toList()) })
    }
    var showSettings by remember { mutableStateOf(false) }
    var callSettings by remember { mutableStateOf(settings) }
    androidx.activity.compose.BackHandler { end() }
    androidx.compose.ui.window.Dialog(onDismissRequest = end, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Box {
            VoiceCallScreen(agent, controller.ui, onHangUp = end, onType = { controller.typed(it) }, onSettings = { showSettings = true })
            // R3: voice, speed and language — kept for the next answers' voice and the next calls.
            if (showSettings) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable { showSettings = false }, contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(OutlawTheme.colors.background).clickable(enabled = false) {}) {
                    CallSettingsSection(callSettings, remember { controller.voices() }) { s -> callSettings = s; CallPrefs(context).write(s); controller.apply(s) }
                }
            }
        }
    }
}
