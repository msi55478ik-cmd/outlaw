package com.jarves.mh.ui.smartui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import com.jarves.mh.ui.design.rightFadeCue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.smartui.SmartUi
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/** Tests find a drawn block by this tag, an interactive one's send button by [SMART_UI_SEND_TAG]. */
const val SMART_UI_TAG = "smart-ui"
const val SMART_UI_SEND_TAG = "smart-ui-send"
const val SMART_UI_FIELD_TAG = "o11-smart-ui-field"
const val SMART_UI_SLIDER_TAG = "o11-smart-ui-slider"
const val SMART_UI_OPTION_TAG = "smart-ui-option"

/**
 * B4.4 D « Interface intelligente »: one `outlaw-ui` block drawn with our own components (the catalogue of [SmartUi]).
 * Interactive blocks answer through [onAnswer] (the chat's next message, false = the chat refused it: the block still
 * asks) and remember what was sent in [answered] / [onAnswered] (the chat's card answers, so a block is never answered
 * twice); with no [onAnswer] (a preview) the controls are shown disabled. 48 dp targets, Lucide icons, no motion.
 */
@Composable
fun SmartUiView(
    ui: SmartUi.Ui,
    modifier: Modifier = Modifier,
    answered: (String) -> String? = { null },
    onAnswered: (id: String, text: String) -> Unit = { _, _ -> },
    onAnswer: ((String) -> Boolean)? = null,
) {
    // The blocks read in their own language's direction (a French card in the Arabic UI reads left to right).
    val ambient = androidx.compose.ui.platform.LocalLayoutDirection.current
    val direction = remember(ui) { firstStrongDirection(SmartUi.text(ui)) } ?: ambient
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides direction) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ui.blocks.forEach { b ->
            // 0.2.2: a form that asks for a key is the secure-key card (Muse + Hark), never the plain form.
            if (b is SmartUi.Form && SmartUi.isSecretForm(b)) {
                SecureFormBody(b, answered(b.id), onAnswer) { text -> onAnswered(b.id, text) }
                return@forEach
            }
            Shell {
                b.title?.let { Text(it, style = OutlawType.titleSmall.copy(fontWeight = FontWeight.W600), color = OutlawTheme.colors.textPrimary, modifier = Modifier.semantics { heading() }) }
                when (b) {
                    is SmartUi.Card -> CardBody(b)
                    is SmartUi.Table -> TableBody(b)
                    is SmartUi.Chart -> ChartBody(b)
                    is SmartUi.Steps -> StepsBody(b)
                    // 0.2.2 C (Guest: « pas jolies », ChatGPT style): a full-width row list instead of beige pills.
                    is SmartUi.Buttons -> OptionListBody(b, answered(b.id), onAnswer) { text -> onAnswered(b.id, text) }
                    is SmartUi.Checklist -> ChecklistBody(b, answered(b.id), onAnswer) { text -> onAnswered(b.id, text) }
                    is SmartUi.Form -> FormBody(b, answered(b.id), onAnswer) { text -> onAnswered(b.id, text) }
                    is com.jarves.mh.outlaw.smartui.SmartUiMore.Code -> CodeBody(b)
                    is com.jarves.mh.outlaw.smartui.SmartUiMore.Images -> ImagesBody(b)
                    is com.jarves.mh.outlaw.smartui.SmartUiMore.Link -> LinkBody(b)
                    is com.jarves.mh.outlaw.smartui.SmartUiMore.Progress -> ProgressBody(b)
                }
            }
        }
    }
    }
}

private fun firstStrongDirection(text: String): androidx.compose.ui.unit.LayoutDirection? {
    for (ch in text) when (Character.getDirectionality(ch)) {
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return androidx.compose.ui.unit.LayoutDirection.Ltr
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return androidx.compose.ui.unit.LayoutDirection.Rtl
    }
    return null
}

/** What was sent, under an answered checklist or form: the answer's own lines (its « [outlaw-ui:id] » head dropped). */
@Composable
private fun SentSummary(answer: String) {
    val c = OutlawTheme.colors
    answer.lines().drop(1).forEach { raw ->
        val line = raw.removePrefix("- ")
        val box = line.startsWith("[x] ") || line.startsWith("[ ] ")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (box) {
                val on = line.startsWith("[x] ")
                Icon(if (on) OutlawIcons.Check else OutlawIcons.Dot, null, Modifier.size(16.dp), tint = if (on) c.success else c.textTertiary)
            }
            Text(if (box) line.drop(4) else line, style = OutlawType.bodySmall, color = c.textPrimary)
        }
    }
    SentLine()
}

@Composable
private fun Shell(content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    val shape = ContinuousCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(if (c.isDark) c.surfaceRaised else c.surface).border(0.5.dp, c.border, shape)
            .padding(16.dp).testTag(SMART_UI_TAG),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun CardBody(b: SmartUi.Card) {
    val c = OutlawTheme.colors
    b.subtitle?.let { Text(it, style = OutlawType.labelMedium, color = c.textSecondary, modifier = Modifier.padding(top = 0.dp)) }
    b.fields.forEach { f ->
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(f.label, style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(f.value, style = OutlawType.bodySmall.copy(fontWeight = FontWeight.W600), color = c.textPrimary, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun TableBody(b: SmartUi.Table) {
    val c = OutlawTheme.colors
    // Rows share each column's width (its widest cell, 56–200 dp), so a wrapped cell never breaks the row lines.
    val widths = remember(b) {
        b.columns.indices.map { j -> ((listOf(b.columns[j]) + b.rows.map { it[j] }).maxOf { it.length } * 7.5f + 4f).coerceIn(56f, 200f).dp }
    }
    // 0.2.2 K (Guest's screenshot: a table cut at « Compo… »): it scrolls sideways with the same right-edge fade as code.
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().rightFadeCue(scroll, c.surfaceRaised, maxAlpha = 0.85f).horizontalScroll(scroll)) {
        Row(Modifier.semantics(mergeDescendants = true) { heading() }.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            b.columns.forEachIndexed { j, col -> Text(col, style = OutlawType.labelMedium.copy(fontWeight = FontWeight.W600), color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(widths[j])) }
        }
        b.rows.forEach { r ->
            Box(Modifier.width(widths.fold(0.dp) { a, w -> a + w } + 16.dp * (widths.size - 1)).height(0.5.dp).background(c.border))
            Row(
                Modifier.padding(vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = b.columns.indices.joinToString(", ") { j -> b.columns[j] + ": " + r[j] } },
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                r.forEachIndexed { j, cell -> Text(cell.ifEmpty { " " }, style = OutlawType.bodySmall, color = c.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(widths[j])) }
            }
        }
    }
}

private fun seriesColors(c: com.jarves.mh.ui.theme.OutlawColors) = listOf(c.accent, c.info, c.success, c.warning)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartBody(b: SmartUi.Chart) {
    val c = OutlawTheme.colors
    val colors = seriesColors(c)
    val measurer = rememberTextMeasurer()
    val locale = currentLocale()
    val labelStyle = OutlawType.labelSmall.copy(color = c.textSecondary, fontWeight = FontWeight.W500)
    val valueStyle = OutlawType.labelSmall.copy(color = c.textPrimary, fontWeight = FontWeight.W600)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val all = b.series.flatMap { it.values }
    val top = (all.maxOrNull() ?: 0.0).coerceAtLeast(0.0)
    val bottom = (all.minOrNull() ?: 0.0).coerceAtMost(0.0)
    val span = (top - bottom).takeIf { it > 0 } ?: 1.0
    // Each value is written on its bar or point when they fit (≤ 16 of them); TalkBack reads them all.
    val showValues = b.labels.size * b.series.size <= 16
    val summary = SmartUi.text(SmartUi.Ui(listOf(b.copy(title = null))))
    val described = if (b.title != null) stringResource(R.string.b44_ui_chart_cd, b.title, summary) else stringResource(R.string.b44_ui_chart_cd_untitled, summary)
    b.unit?.let { Text(stringResource(R.string.b44_ui_chart_unit, it), style = OutlawType.labelSmall, color = c.textSecondary) }
    Canvas(Modifier.fillMaxWidth().height(170.dp).semantics { contentDescription = described }) {
        val labelH = 18.dp.toPx()
        val valueH = if (showValues) 16.dp.toPx() else 0f
        val plotH = size.height - labelH - valueH
        val n = b.labels.size
        val slot = size.width / n
        // Right to left content runs its x-axis from the right.
        fun x(px: Float, w: Float = 0f) = if (rtl) size.width - px - w else px
        val zeroY = valueH + (plotH * (top / span)).toFloat()
        drawLine(c.border, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1.dp.toPx())
        fun value(v: Double, cx: Float, y: Float) {
            if (!showValues) return
            val m = measurer.measure(SmartUi.displayNumber(v, locale), valueStyle, maxLines = 1)
            drawText(m, topLeft = Offset(cx - m.size.width / 2f, (y - m.size.height - 2.dp.toPx()).coerceAtLeast(0f)))
        }
        when (b.kind) {
            SmartUi.ChartKind.BAR -> {
                val group = slot * 0.7f
                val barW = group / b.series.size
                b.series.forEachIndexed { s, series ->
                    series.values.forEachIndexed { i, v ->
                        val h = (plotH * (kotlin.math.abs(v) / span)).toFloat()
                        val left = x(i * slot + (slot - group) / 2 + s * barW, barW)
                        val y = if (v >= 0) zeroY - h else zeroY
                        drawRoundRect(colors[s % colors.size], Offset(left + 1.dp.toPx(), y), Size((barW - 2.dp.toPx()).coerceAtLeast(1f), h.coerceAtLeast(1f)), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                        value(v, left + barW / 2, if (v >= 0) y else zeroY)
                    }
                }
            }
            SmartUi.ChartKind.LINE -> b.series.forEachIndexed { s, series ->
                val path = Path()
                series.values.forEachIndexed { i, v ->
                    val px = x(i * slot + slot / 2)
                    val y = valueH + (plotH * ((top - v) / span)).toFloat()
                    if (i == 0) path.moveTo(px, y) else path.lineTo(px, y)
                    drawCircle(colors[s % colors.size], 3.dp.toPx(), Offset(px, y))
                    value(v, px, y - 3.dp.toPx())
                }
                drawPath(path, colors[s % colors.size], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        // Labels under the plot: every k-th one when they would not fit.
        val every = kotlin.math.max(1, kotlin.math.ceil(n * 40.dp.toPx() / size.width).toInt())
        b.labels.forEachIndexed { i, label ->
            if (i % every != 0) return@forEachIndexed
            val m = measurer.measure(label, labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = (slot * every).toInt().coerceAtLeast(1)))
            drawText(m, topLeft = Offset(x(i * slot + slot / 2) - m.size.width / 2f, size.height - labelH + 2.dp.toPx()))
        }
    }
    if (b.series.size > 1 || b.series.first().name.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            b.series.forEachIndexed { s, series ->
                if (series.name.isEmpty()) return@forEachIndexed
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(colors[s % colors.size]))
                    Text(series.name, style = OutlawType.labelSmall, color = c.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun currentLocale(): java.util.Locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]

@Composable
private fun answerLabels(): SmartUi.AnswerLabels = SmartUi.AnswerLabels(
    yes = stringResource(R.string.b44_ui_yes),
    no = stringResource(R.string.b44_ui_no),
    field = stringResource(R.string.b44_ui_field_value),
    locale = currentLocale(),
    secretKept = stringResource(R.string.v022_key_in_vault),
)

/** 0.2.2: the vault a secure form stores its key in (tests give an in-memory one; null = the app's Keystore vault). */
val LocalSmartUiVault = androidx.compose.runtime.staticCompositionLocalOf<com.jarves.mh.outlaw.vault.SecretVault?> { null }

/**
 * 0.2.2 (root decision): the engine of the chat a secure form is drawn in. A key saved from the card is bound to it and
 * injected into its process environment at each launch ([com.jarves.mh.outlaw.vault.EngineKeyEnv]). Null = the key stays
 * in the Coffre only. [store] null = the phone's bindings.
 */
data class SmartUiKeyEngine(val id: String, val label: String, val store: com.jarves.mh.outlaw.vault.EngineKeyEnv.Store? = null)
val LocalSmartUiKeyEngine = androidx.compose.runtime.staticCompositionLocalOf<SmartUiKeyEngine?> { null }
const val SMART_UI_KEY_USED_TAG = "v022-smart-ui-key-used"

const val SMART_UI_SECRET_TAG = "v022-smart-ui-secret"

/**
 * 0.2.2 (Guest 3 Nov « Revoit les cartes sécuriser copie Meta Muse »): an agent's form that asks for a key, drawn as the
 * secure-key card — the service, one masked field with « Coller », the lock line, a choice as small chips, a toggle as
 * one row, « Enregistrer ». The key goes to the vault on the phone; the answer the agent and the thread get says only
 * that it is stored (never the value). A refused save keeps the card and says « Pas enregistrée, réessaie ».
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecureFormBody(f: SmartUi.Form, answer: String?, onAnswer: ((String) -> Boolean)?, sent: (String) -> Unit) {
    val c = OutlawTheme.colors
    val labels = answerLabels()
    val context = androidx.compose.ui.platform.LocalContext.current
    val injected = LocalSmartUiVault.current
    val service = remember(f) { SmartUi.serviceOf(f) }
    var done by rememberSaveable(f.id) { mutableStateOf(answer) }
    var last4 by rememberSaveable(f.id) { mutableStateOf<String?>(null) }
    var failed by remember(f.id) { mutableStateOf(false) }
    val values = remember(f.id) { mutableStateMapOf<String, String>().apply { putAll(SmartUi.initialValues(f)) } }
    val live = onAnswer != null
    val secretField = f.fields.first { it.secret }
    val engine = LocalSmartUiKeyEngine.current
    val envName = remember(f) { com.jarves.mh.outlaw.vault.EngineKeyEnv.nameFor(secretField.env, service) }
    fun keyStore() = engine?.store ?: com.jarves.mh.outlaw.vault.EngineKeyEnv.PrefsStore(
        context.getSharedPreferences(com.jarves.mh.outlaw.vault.EngineKeyEnv.PrefsStore.FILE, android.content.Context.MODE_PRIVATE),
    )
    var bound by rememberSaveable(f.id) { mutableStateOf(false) }
    if (done != null) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            com.jarves.mh.ui.approval.SecureKeySavedLine(service, last4)
            if (bound && engine != null) com.jarves.mh.ui.approval.SecureKeyUsedByLine(engine.label, tag = SMART_UI_KEY_USED_TAG) {
                runCatching { keyStore().remove(engine.id, envName) }
                bound = false
            }
        }
        return
    }
    com.jarves.mh.ui.approval.SecureKeyShell(service = service, why = null, tag = com.jarves.mh.ui.approval.SECURE_KEY_CARD_TAG) {
        f.fields.forEach { field ->
            val v = values[field.id].orEmpty()
            when {
                field.secret -> com.jarves.mh.ui.approval.SecureKeyInput(
                    value = v,
                    onValueChange = { values[field.id] = it; failed = false },
                    placeholder = field.placeholder ?: field.label,
                    tag = SMART_UI_SECRET_TAG,
                )
                // No scope chips or toggles on a key card (agreed with Guest): they keep the agent's starting value.
                field.kind == SmartUi.FieldKind.CHOICE || field.kind == SmartUi.FieldKind.TOGGLE -> Unit
                field.kind == SmartUi.FieldKind.SLIDER -> Unit // keeps its starting value; a key card has no room for a slider
                else -> com.jarves.mh.ui.design.OutlawTextField(
                    value = v,
                    onValueChange = { values[field.id] = it.take(SmartUi.MAX_TEXT) },
                    label = field.label,
                    placeholder = field.placeholder,
                    enabled = live,
                    modifier = Modifier.fillMaxWidth().testTag(SMART_UI_FIELD_TAG),
                    filled = true,
                )
            }
        }
        com.jarves.mh.ui.approval.SecureLockLine()
        if (failed) Text(
            stringResource(R.string.f5_vault_not_saved), style = OutlawType.bodySmall, color = c.danger,
            modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
        )
        com.jarves.mh.ui.approval.SecureKeyActions(
            onCancel = null,
            onSave = {
                val chars = values[secretField.id].orEmpty().toCharArray()
                val tail = if (chars.size >= 8) String(chars, chars.size - 4, 4) else ""
                val handle = runCatching {
                    val vault = injected ?: com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(context)
                    vault.store("user", com.jarves.mh.outlaw.tool.builtin.RequestSecretTool.slotFor(service), secretField.label, chars, service)
                }.getOrNull()
                chars.fill('\u0000')
                if (handle == null) { failed = true; return@SecureKeyActions }
                // The engine reads it from its environment at each launch; only the variable's name is ever told to it.
                if (engine != null) bound = runCatching { com.jarves.mh.outlaw.vault.EngineKeyEnv.bind(keyStore(), engine.id, envName, handle, service) }.isSuccess
                values[secretField.id] = ""
                // Only « dans le Coffre » leaves: the answer never carries the key.
                send(onAnswer, SmartUi.answer(f, values.toMap(), labels)) { done = it; last4 = tail; sent(it) }
            },
            saveEnabled = live && values[secretField.id]?.isNotBlank() == true,
            cancelTag = SMART_UI_SECRET_TAG + "_cancel",
            saveTag = SMART_UI_SEND_TAG,
            saveLabel = f.submit?.takeIf { it.length <= 14 },
        )
    }
}

@Composable
private fun StepsBody(b: SmartUi.Steps) {
    val c = OutlawTheme.colors
    val done = stringResource(R.string.b44_ui_step_done)
    val active = stringResource(R.string.b44_ui_step_active)
    val todo = stringResource(R.string.b44_ui_step_todo)
    b.steps.forEach { s ->
        val state = when (s.state) { SmartUi.StepState.DONE -> done; SmartUi.StepState.ACTIVE -> active; SmartUi.StepState.TODO -> todo }
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = state },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val (icon, tint) = when (s.state) {
                SmartUi.StepState.DONE -> OutlawIcons.CheckCircle to c.success
                SmartUi.StepState.ACTIVE -> OutlawIcons.CircleDot to c.accentText
                SmartUi.StepState.TODO -> OutlawIcons.Dot to c.textTertiary
            }
            Icon(icon, null, Modifier.size(20.dp), tint = tint)
            Text(
                s.label,
                style = OutlawType.bodySmall.copy(fontWeight = if (s.state == SmartUi.StepState.ACTIVE) FontWeight.W600 else FontWeight.W400),
                color = if (s.state == SmartUi.StepState.TODO) c.textSecondary else c.textPrimary,
            )
        }
    }
}

/** The line under a block once it was answered: what left, so the person sees their answer was taken. */
@Composable
private fun SentLine() {
    val c = OutlawTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(OutlawIcons.Check, null, Modifier.size(16.dp), tint = c.success)
        Text(stringResource(R.string.b44_ui_sent), style = OutlawType.labelMedium, color = c.textSecondary)
    }
}

private fun send(onAnswer: ((String) -> Boolean)?, text: String, sent: (String) -> Unit) {
    if (onAnswer != null && onAnswer(text)) sent(text)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonsBody(b: SmartUi.Buttons, answer: String?, onAnswer: ((String) -> Boolean)?, sent: (String) -> Unit) {
    var done by rememberSaveable(b.id) { mutableStateOf(answer) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        b.options.forEach { o ->
            val text = SmartUi.answer(b, o)
            val picked = done == text
            OutlawButton(
                o.label,
                // Once answered, the pick keeps its colours (it reads as the answer), the others grey out; nothing taps.
                onClick = { if (done == null) send(onAnswer, text) { done = it; sent(it) } },
                modifier = Modifier.testTag(SMART_UI_OPTION_TAG).semantics {
                    selected = picked
                    if (done != null) disabled()
                },
                kind = if (picked) ButtonKind.Accent else ButtonKind.Secondary,
                icon = if (picked) OutlawIcons.Check else null,
                enabled = picked || (done == null && onAnswer != null),
            )
        }
    }
    if (done != null) SentLine()
}

@Composable
private fun ChecklistBody(b: SmartUi.Checklist, answer: String?, onAnswer: ((String) -> Boolean)?, sent: (String) -> Unit) {
    val c = OutlawTheme.colors
    var done by rememberSaveable(b.id) { mutableStateOf(answer) }
    val checked = remember(b.id) { mutableStateMapOf<String, Boolean>().apply { b.items.forEach { put(it.id, it.checked) } } }
    val live = done == null && onAnswer != null
    val sentText = done
    if (sentText != null) {
        SentSummary(sentText)
        return
    }
    Column {
        b.items.forEach { item ->
            val on = checked[item.id] == true
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ContinuousCornerShape(10.dp))
                    .toggleable(value = on, enabled = live, role = Role.Checkbox) { checked[item.id] = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(on, onCheckedChange = null, enabled = live, colors = CheckboxDefaults.colors(checkedColor = c.primary, checkmarkColor = c.onPrimary, uncheckedColor = c.textTertiary))
                Text(item.label, style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    OutlawButton(
        b.submit ?: stringResource(R.string.b44_ui_send),
        onClick = { send(onAnswer, SmartUi.answer(b, checked.filterValues { it }.keys)) { done = it; sent(it) } },
        modifier = Modifier.fillMaxWidth().testTag(SMART_UI_SEND_TAG),
        kind = ButtonKind.Accent,
        enabled = live,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormBody(f: SmartUi.Form, answer: String?, onAnswer: ((String) -> Boolean)?, sent: (String) -> Unit) {
    val c = OutlawTheme.colors
    val labels = answerLabels()
    val locale = currentLocale()
    var done by rememberSaveable(f.id) { mutableStateOf(answer) }
    val values = remember(f.id) { mutableStateMapOf<String, String>().apply { putAll(SmartUi.initialValues(f)) } }
    val live = done == null && onAnswer != null
    val sentText = done
    if (sentText != null) {
        SentSummary(sentText)
        return
    }
    f.fields.forEach { field ->
        val v = values[field.id].orEmpty()
        // 0.2.2 C: a date / time picker field and a segmented control.
        if (field.style == "date" || field.style == "time") {
            DateTimeField(field.label, field.style, v, live) { values[field.id] = it }
            return@forEach
        }
        if (field.style == "segmented" && field.options.size in 2..4) {
            SegmentedField(field.label, field.options, v, live) { values[field.id] = it }
            return@forEach
        }
        when (field.kind) {
            // 0.1.1 (Stitch review): the app's borderless filled field (like « Créer un agent »), not a Material outline.
            SmartUi.FieldKind.TEXT, SmartUi.FieldKind.NUMBER -> com.jarves.mh.ui.design.OutlawTextField(
                value = v,
                onValueChange = { values[field.id] = it.take(SmartUi.MAX_TEXT) },
                label = field.label,
                placeholder = field.placeholder,
                enabled = live,
                keyboardOptions = KeyboardOptions(keyboardType = if (field.kind == SmartUi.FieldKind.NUMBER) KeyboardType.Decimal else KeyboardType.Text),
                modifier = Modifier.fillMaxWidth().testTag(SMART_UI_FIELD_TAG),
                // 0.2.0 ST8: a grey filled block with no outline, as Stitch asked.
                filled = true,
            )
            SmartUi.FieldKind.CHOICE -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(field.label, style = OutlawType.labelMedium, color = c.textSecondary)
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    field.options.forEach { o ->
                        val on = v == o
                        OutlawButton(
                            o, onClick = { values[field.id] = o },
                            modifier = Modifier.semantics { selected = on },
                            kind = if (on) ButtonKind.Accent else ButtonKind.Secondary, icon = if (on) OutlawIcons.Check else null, enabled = live,
                        )
                    }
                }
            }
            SmartUi.FieldKind.TOGGLE -> Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = v == "true", enabled = live, role = Role.Switch) { values[field.id] = it.toString() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(field.label, style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f))
                // The app's one switch (UxA P2); the row carries the toggle and its state.
                com.jarves.mh.ui.design.ios.OutlawSwitch(checked = v == "true", onCheckedChange = null, enabled = live)
            }
            SmartUi.FieldKind.SLIDER -> Column {
                val num = v.toDoubleOrNull() ?: field.min
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(field.label, style = OutlawType.labelMedium, color = c.textSecondary, modifier = Modifier.weight(1f))
                    Text(com.jarves.mh.ui.v2arch.ltrIsland(SmartUi.displayNumber(num, locale)), style = OutlawType.labelMedium.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
                }
                val steps = (((field.max - field.min) / field.step).toInt() - 1).coerceIn(0, 999)
                // 0.1.1 (Stitch review): the iOS slider — a thin track, a round white thumb with a soft shadow.
                com.jarves.mh.ui.design.ios.IosSlider(
                    value = num.toFloat(),
                    onValueChange = { x -> values[field.id] = SmartUi.numberText(field.min + Math.round((x - field.min) / field.step) * field.step) },
                    valueRange = field.min.toFloat()..field.max.toFloat(),
                    steps = steps,
                    enabled = live,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(SMART_UI_SLIDER_TAG).semantics { contentDescription = field.label },
                )
            }
        }
    }
    OutlawButton(
        f.submit ?: stringResource(R.string.b44_ui_send),
        onClick = { send(onAnswer, SmartUi.answer(f, values.toMap(), labels)) { done = it; sent(it) } },
        modifier = Modifier.fillMaxWidth().testTag(SMART_UI_SEND_TAG),
        kind = ButtonKind.Accent,
        // Nothing typed or picked yet: nothing to send.
        enabled = live && SmartUi.canSend(f, values),
    )
}

/**
 * The block in a chat message: the open chat's answers and its agent-card handler (a tap is the chat's next message:
 * the person's bubble shows their words, the agent also reads the « [outlaw-ui:id] » head). Outside a message (no
 * message id) the block is a preview: nothing to answer.
 */
@Composable
fun SmartUiBlock(ui: SmartUi.Ui, scope: String?, modifier: Modifier = Modifier) {
    val handler = com.jarves.mh.ui.myagents.LocalAgentCardHandler.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    SmartUiView(
        ui,
        modifier,
        answered = { id -> scope?.let { answers?.get(com.jarves.mh.ui.f5.CardAnswerStore.smartUiKey(it, id)) } },
        onAnswered = { id, text -> scope?.let { answers?.put(com.jarves.mh.ui.f5.CardAnswerStore.smartUiKey(it, id), text) } },
        onAnswer = if (handler == null || scope == null) null else { text ->
            val (head, words) = SmartUi.splitAnswer(text)
            handler.onUiAnswer(head, words)
        },
    )
}
