package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.remote.CreateServerFlow
import com.jarves.mh.outlaw.remote.CreateServerState
import com.jarves.mh.outlaw.remote.RemoteFailure
import com.jarves.mh.outlaw.remote.RemoteKey
import com.jarves.mh.outlaw.remote.RemoteSetup
import com.jarves.mh.outlaw.remote.RemoteStep
import com.jarves.mh.outlaw.remote.RemoteTarget
import com.jarves.mh.outlaw.remote.StepState
import com.jarves.mh.outlaw.remote.StepStatus
import com.jarves.mh.outlaw.remote.monthlyLabel
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * OUTLAW 0.2.0 lots K1 + K2: the state behind « Connecter un serveur ». [setup] asks [ask] before every step; the screen
 * answers with Autoriser / Refuser on that step's row (never remembered: the next run asks again).
 */
class RemoteServerController(
    private val publicKey: suspend () -> String?,
    private val setupFor: (approve: suspend (RemoteStep) -> Boolean) -> RemoteSetup,
    val create: CreateServerFlow? = null,
) {
    data class Ui(
        val line: String? = null,
        val target: RemoteTarget? = null,
        val steps: List<StepState> = emptyList(),
        val asking: RemoteStep? = null,
        val running: Boolean = false,
    ) {
        val ready: Boolean get() = steps.isNotEmpty() && steps.all { it.status == StepStatus.DONE }
        val stoppedAt: StepState? get() = steps.firstOrNull { it.status == StepStatus.FAILED || it.status == StepStatus.REFUSED }
    }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()
    private var pending: CompletableDeferred<Boolean>? = null

    /** This phone's public key (the server's only login). */
    suspend fun key(): String? = runCatching { publicKey() }.getOrNull()

    suspend fun loadLine() {
        if (_ui.value.line != null) return
        val key = runCatching { publicKey() }.getOrNull() ?: return
        _ui.value = _ui.value.copy(line = runCatching { RemoteKey.oneLine(key) }.getOrNull())
    }

    /** Runs (or resumes at [from]) the checklist for [target]. */
    suspend fun start(target: RemoteTarget, from: RemoteStep = RemoteStep.CONNECT) {
        if (_ui.value.running) return
        _ui.value = _ui.value.copy(target = target, running = true)
        val setup = setupFor { step ->
            val d = CompletableDeferred<Boolean>()
            pending = d
            _ui.value = _ui.value.copy(asking = step)
            d.await().also { _ui.value = _ui.value.copy(asking = null); pending = null }
        }
        try {
            setup.run(target, from) { states -> _ui.value = _ui.value.copy(steps = states) }
        } finally {
            _ui.value = _ui.value.copy(running = false, asking = null)
        }
    }

    fun answer(allow: Boolean) { pending?.complete(allow) }

    /** Goldens only: a state as it would be mid-setup. */
    @androidx.annotation.VisibleForTesting internal fun show(ui: Ui) { _ui.value = ui }

    /** « Réessayer »: resumes at the step that stopped. */
    suspend fun retry() {
        val t = _ui.value.target ?: return
        val at = _ui.value.stoppedAt?.step ?: return
        start(t, at)
    }
}

const val V020_SERVER_SCREEN_TAG = "v020-server"
const val V020_SERVER_COPY_TAG = "v020-server-copy"
const val V020_SERVER_FIELD_TAG = "v020-server-field"
const val V020_SERVER_START_TAG = "v020-server-start"
const val V020_SERVER_ALLOW_TAG = "v020-server-allow"
const val V020_SERVER_REFUSE_TAG = "v020-server-refuse"
const val V020_SERVER_RETRY_TAG = "v020-server-retry"
const val V020_SERVER_CREATE_TAG = "v020-server-create"
const val V020_SERVER_PRICE_TAG = "v020-server-price"
const val V020_SERVER_CREATE_RETRY_TAG = "v020-server-create-retry"
const val V020_SERVER_PRICE_YES_TAG = "v020-server-price-yes"
const val V020_SERVER_PRICE_NO_TAG = "v020-server-price-no"

internal fun RemoteStep.labelRes(): Int = when (this) {
    RemoteStep.CONNECT -> R.string.v020_srv_step_connect
    RemoteStep.SECURE -> R.string.v020_srv_step_secure
    RemoteStep.TOOLS -> R.string.v020_srv_step_tools
    RemoteStep.SPEED -> R.string.v020_srv_step_speed
    RemoteStep.SWAP -> R.string.v020_srv_step_swap
}

internal fun RemoteFailure.sentenceRes(): Int = when (this) {
    RemoteFailure.UNREACHABLE -> R.string.v020_srv_fail_unreachable
    RemoteFailure.KEY_NOT_ACCEPTED -> R.string.v020_srv_fail_key
    RemoteFailure.HOST_KEY_CHANGED -> R.string.v020_srv_fail_hostkey
    RemoteFailure.COMMAND_FAILED -> R.string.v020_srv_fail_command
}

/** « Connecter un serveur »: the one line + Copier, the address, then the checklist (one approval per step). */
@Composable
fun ConnectServerScreen(controller: RemoteServerController, onBack: () -> Unit, modifier: Modifier = Modifier, initialAddress: String = "") {
    val c = OutlawTheme.colors
    androidx.activity.compose.BackHandler(onBack = onBack)
    val ui by controller.ui.collectAsState()
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(controller) { controller.loadLine() }
    var address by rememberSaveable { mutableStateOf(initialAddress) }
    val parsed = RemoteTarget.parse(address)
    Column(modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding().testTag(V020_SERVER_SCREEN_TAG)) {
        SheetTopBar(
            title = stringResource(R.string.v020_srv_title),
            leading = { RoundGlyph(OutlawIcons.ChevronLeft, stringResource(R.string.f22c_back), onBack) },
            trailing = {},
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 1. The one line to paste on the server (it only adds this phone's public key).
            Text(stringResource(R.string.v020_srv_line_hint), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            ui.line?.let { line ->
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                var copied by remember { mutableStateOf(false) }
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                    Text(
                        line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = c.textPrimary, maxLines = 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.codeBackground).padding(12.dp),
                    )
                }
                androidx.compose.material3.FilledTonalButton(
                    onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(line)); copied = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(V020_SERVER_COPY_TAG),
                    shape = RoundedCornerShape(50),
                    colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = ObsidianFinesse.tonalFill(), contentColor = c.textPrimary),
                ) {
                    Icon(if (copied) OutlawIcons.Check else OutlawIcons.Copy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (copied) R.string.v020_srv_copied else R.string.v020_srv_copy))
                }
            }
            // 2. Where it is.
            OutlinedTextField(
                value = address, onValueChange = { address = it.trim() }, singleLine = true,
                label = { Text(stringResource(R.string.v020_srv_address)) },
                placeholder = { Text(stringResource(R.string.v020_srv_address_hint)) },
                isError = address.isNotEmpty() && parsed == null,
                supportingText = if (address.isNotEmpty() && parsed == null) ({ Text(stringResource(R.string.v020_srv_address_bad)) }) else null,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().testTag(V020_SERVER_FIELD_TAG),
            )
            if (ui.steps.isEmpty()) {
                ApproveButton(stringResource(R.string.v020_srv_start), enabled = parsed != null && !ui.running, tag = V020_SERVER_START_TAG) {
                    parsed?.let { t -> scope.launch { controller.start(t) } }
                }
            }
            // 3. The checklist.
            if (ui.steps.isNotEmpty()) ServerChecklist(ui, onAnswer = controller::answer, onRetry = { scope.launch { controller.retry() } })
            if (ui.ready) Text(stringResource(R.string.v020_srv_ready), style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
            // K2: no server yet → « Créer pour moi », the price first.
            controller.create?.let { flow -> if (ui.steps.isEmpty()) CreateForMe(flow, controller::key) { made -> address = made.target.toString() } }
        }
    }
}

@Composable
internal fun ServerChecklist(ui: RemoteServerController.Ui, onAnswer: (Boolean) -> Unit, onRetry: () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(ObsidianFinesse.tonalFill()).padding(vertical = 6.dp)) {
        ui.steps.forEach { s ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val (icon, tint) = when (s.status) {
                    StepStatus.DONE -> OutlawIcons.CheckCircle to c.success
                    StepStatus.FAILED -> OutlawIcons.AlertTriangle to c.danger
                    StepStatus.RUNNING -> OutlawIcons.Loader to c.textPrimary
                    StepStatus.REFUSED -> OutlawIcons.Close to c.textTertiary
                    StepStatus.PENDING -> OutlawIcons.CircleDot to c.textTertiary
                }
                Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                Text(stringResource(s.step.labelRes()), style = MaterialTheme.typography.bodyMedium, color = if (s.status == StepStatus.PENDING) c.textSecondary else c.textPrimary, modifier = Modifier.weight(1f))
                if (s.status == StepStatus.REFUSED) Text(stringResource(R.string.v020_srv_refused), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            if (ui.asking == s.step) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DecisionPair(
                    no = stringResource(R.string.v020_srv_refuse), yes = stringResource(R.string.v020_srv_allow),
                    noTag = V020_SERVER_REFUSE_TAG, yesTag = V020_SERVER_ALLOW_TAG, onNo = { onAnswer(false) }, onYes = { onAnswer(true) },
                )
            }
            if (s.status == StepStatus.FAILED) s.failure?.let { f ->
                Text(stringResource(f.sentenceRes()), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(start = 46.dp, end = 16.dp))
            }
        }
        val stopped = ui.stoppedAt
        if (stopped != null && !ui.running && stopped.failure != RemoteFailure.HOST_KEY_CHANGED) {
            androidx.compose.material3.TextButton(onClick = onRetry, modifier = Modifier.padding(start = 34.dp).heightIn(min = 48.dp).testTag(V020_SERVER_RETRY_TAG)) {
                Text(stringResource(R.string.v020_srv_retry), color = c.textPrimary)
            }
        }
    }
}

/** The 50/50 pair of the approval card: tonal « no », filled emerald « yes ». */
@Composable
internal fun androidx.compose.foundation.layout.RowScope.DecisionPair(no: String, yes: String, noTag: String, yesTag: String, onNo: () -> Unit, onYes: () -> Unit) {
    val c = OutlawTheme.colors
    androidx.compose.material3.FilledTonalButton(
        onClick = onNo, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(noTag), shape = RoundedCornerShape(50),
        colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = ObsidianFinesse.agentBubbleFill(), contentColor = c.textPrimary),
    ) { Text(no, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
    androidx.compose.material3.Button(
        onClick = onYes, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(yesTag), shape = RoundedCornerShape(50),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = c.success, contentColor = if (c.isDark) c.background else Color.White),
    ) { Text(yes, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

@Composable
internal fun ApproveButton(text: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    androidx.compose.material3.Button(
        onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag), shape = RoundedCornerShape(50),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = c.success, contentColor = if (c.isDark) c.background else Color.White),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

/** K2 « Créer pour moi »: the person's own token → the price card → Oui creates exactly that, Annuler calls nothing. */
@Composable
internal fun CreateForMe(flow: CreateServerFlow, publicKey: suspend () -> String?, onCreated: (com.jarves.mh.outlaw.remote.CreatedServer) -> Unit) {
    val c = OutlawTheme.colors
    val state by flow.state.collectAsState()
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(state !is CreateServerState.Idle) }
    var token by remember { mutableStateOf("") }
    if (!open) {
        androidx.compose.material3.TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp).testTag(V020_SERVER_CREATE_TAG)) {
            Icon(OutlawIcons.Server, null, Modifier.size(18.dp), tint = c.textSecondary); Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.v020_srv_create), color = c.textPrimary)
        }
        return
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(ObsidianFinesse.tonalFill()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.v020_srv_create), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
        when (val s = state) {
            CreateServerState.Idle, CreateServerState.TokenRefused, CreateServerState.Pricing -> {
                OutlinedTextField(
                    value = token, onValueChange = { token = it }, singleLine = true,
                    label = { Text(stringResource(R.string.v020_srv_token)) },
                    visualTransformation = PasswordVisualTransformation(),
                    isError = s == CreateServerState.TokenRefused,
                    supportingText = if (s == CreateServerState.TokenRefused) ({ Text(stringResource(R.string.v020_srv_token_refused)) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                ApproveButton(stringResource(R.string.v020_srv_see_price), enabled = token.isNotBlank() && s != CreateServerState.Pricing, tag = V020_SERVER_PRICE_TAG) {
                    scope.launch { flow.price(token) }
                }
            }
            is CreateServerState.Priced -> {
                Column(Modifier.testTag(V020_SERVER_PRICE_TAG + "-card")) {
                    Text(s.offer.monthlyLabel(), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
                    Text(stringResource(R.string.v020_srv_per_month), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.v020_srv_specs, s.offer.cores, s.offer.memoryGb, s.offer.diskGb), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DecisionPair(
                        no = stringResource(R.string.v020_srv_cancel), yes = stringResource(R.string.v020_srv_create_yes),
                        noTag = V020_SERVER_PRICE_NO_TAG, yesTag = V020_SERVER_PRICE_YES_TAG,
                        onNo = { flow.cancel(); token = ""; open = false },
                        onYes = { scope.launch { val k = publicKey() ?: return@launch; flow.confirm(k)?.let(onCreated) } },
                    )
                }
            }
            CreateServerState.Creating -> Text(stringResource(R.string.v020_srv_creating), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            is CreateServerState.Created -> Text(stringResource(R.string.v020_srv_created), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
            // Gauntlet R2 (code S4): not a dead end — « Réessayer » starts over from the token (it was forgotten).
            CreateServerState.Failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.v020_srv_create_failed), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                ApproveButton(stringResource(R.string.v020_srv_retry), enabled = true, tag = V020_SERVER_CREATE_RETRY_TAG) { flow.cancel(); token = "" }
            }
        }
    }
}
