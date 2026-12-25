package com.jarves.mh.ui

import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.OutlawTopBar
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.ui.theme.AppThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    lines: List<TerminalOutputLine>,
    isRunning: Boolean,
    onRun: (String) -> Unit,
    onInput: (String) -> Unit = {},
    onInterrupt: (() -> Unit)? = null,
    onClear: () -> Unit,
    onToggleTheme: () -> Unit,
    themeMode: AppThemeMode,
    title: String = stringResource(R.string.ws_terminal_linux_title),
    subtitle: String? = null,
    liveOutput: String = "",
    currentCommand: String? = null,
    commandDraft: String? = null,
    onCommandDraftConsumed: () -> Unit = {},
    promptPath: String = "/workspace",
    onStop: (() -> Unit)? = null,
    showThemeAction: Boolean = false,
    showQuickCommands: Boolean = true,
    compactHeader: Boolean = false,
    /** Lane S3: non-null inside the Terminal sheet — a « Fermer » (×) at the end of the header. */
    onClose: (() -> Unit)? = null,
) {
    var commandInput by remember { mutableStateOf(TextFieldValue()) }
    var commandHistory by remember { mutableStateOf(emptyList<String>()) }
    var historyIndex by remember { mutableIntStateOf(-1) }
    var altActive by rememberSaveable { mutableStateOf(false) }
    var ctrlActive by rememberSaveable { mutableStateOf(false) }
    val terminalScrollState = rememberScrollState()
    val inputFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val scope = rememberCoroutineScope()
    val terminalPromptPath = if (promptPath == "/workspace") "~" else "~${promptPath.removePrefix("/workspace")}" 
    val openTerminalKeyboard = {
        inputFocusRequester.requestFocus()
        scope.launch {
            delay(80)
            keyboardController?.show()
        }
    }
    val submitCommand = {
        if (commandInput.text.isNotBlank()) {
            val submitted = commandInput.text
            if (isRunning) {
                onInput(submitted)
            } else {
                onRun(submitted)
                commandHistory = (commandHistory + submitted).takeLast(50)
                historyIndex = -1
            }
            commandInput = TextFieldValue()
        }
    }

    LaunchedEffect(commandDraft) {
        if (!commandDraft.isNullOrBlank()) {
            commandInput = TextFieldValue(commandDraft, TextRange(commandDraft.length))
            historyIndex = -1
            onCommandDraftConsumed()
        }
    }

    // Auto-scroll to bottom whenever scrollable content grows
    LaunchedEffect(Unit) {
        snapshotFlow { terminalScrollState.maxValue }
            .collect { maxValue ->
                terminalScrollState.scrollTo(maxValue)
            }
    }
    // Also trigger scroll when key state changes (e.g. isRunning toggling)
    LaunchedEffect(lines.size, isRunning, commandInput.text.length) {
        delay(100)
        terminalScrollState.scrollTo(terminalScrollState.maxValue)
    }

    // 0.2.2 A3-8: « uname -a » removed (Guest's audit: a shortcut nobody needs).
    val quickCommands = listOf(
        "ls -la",
        "pwd",
        "node -v",
        "python3 --version",
        "df -h",
        "free -m",
        "git status",
    )

    val c = OutlawTheme.colors
    val promptColor = c.textSecondary
    val commandTextColor = c.textPrimary
    val outputTextColor = c.textSecondary
    // JetBrains Mono at 13 sp: readable on a 360 dp phone and still wraps sanely at 150 % text.
    val monoStyle = CodeTextStyle.copy(fontSize = TypeScale.labelMedium, lineHeight = 19.sp, textDirection = TextDirection.Ltr)
    val promptPrefix = if (isRunning) "" else "outlaw:$terminalPromptPath# "

    Scaffold(
        modifier = if (compactHeader) Modifier else Modifier.statusBarsPadding(),
        containerColor = c.background,
        contentColor = c.textPrimary,
        topBar = {
            val actions: @Composable RowScope.() -> Unit = {
                if (isRunning && onStop != null) {
                    IconButton(onClick = onStop) {
                        Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.d04_term_stop), tint = c.danger)
                    }
                }
                IconButton(onClick = onClear) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.ws_terminal_clear_output), tint = c.textSecondary)
                }
                if (showThemeAction) {
                    IconButton(onClick = onToggleTheme) {
                        Icon(
                            if (themeMode == AppThemeMode.DARK) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                            contentDescription = stringResource(R.string.theme_toggle),
                            tint = c.textSecondary,
                        )
                    }
                }
                // UXA DS-E #44: the one sheet × (SheetCloseButton), last on the right.
                if (onClose != null) com.jarves.mh.ui.sheets.SheetCloseButton(onClose)
            }
            Column {
                OutlawTopBar(title = title, subtitle = subtitle, actions = actions)
                HorizontalDivider(thickness = 1.dp, color = c.border)
            }
        },
    ) { padding ->
        // A terminal reads left to right in every locale.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .then(if (compactHeader) Modifier else Modifier.imePadding()),
        ) {
            if (showQuickCommands && !keyboardVisible) {
                // 0.1.1 (Stitch review, fr_light_d5_terminal: « python » cut flat at the edge): the row fades out at its end
                // while more shortcuts sit past it.
                val quickScroll = rememberScrollState()
                val fadeBg = c.background
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(TERMINAL_QUICK_ROW_TAG)
                        .drawWithContent {
                            drawContent()
                            if (quickScroll.canScrollForward) {
                                val band = 40.dp.toPx().coerceAtMost(size.width)
                                drawRect(
                                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                                        listOf(androidx.compose.ui.graphics.Color.Transparent, fadeBg),
                                        startX = size.width - band,
                                        endX = size.width,
                                    ),
                                    topLeft = androidx.compose.ui.geometry.Offset(size.width - band, 0f),
                                    size = androidx.compose.ui.geometry.Size(band, size.height),
                                )
                            }
                        }
                        .horizontalScroll(quickScroll)
                        .padding(horizontal = Space.s3, vertical = Space.s2),
                    horizontalArrangement = Arrangement.spacedBy(Space.s2),
                ) {
                    quickCommands.forEach { cmd ->
                        Box(
                            Modifier
                                // D8 a11y: a 48 dp target around the 36 dp chip (the strip keeps its look).
                                .clickable(enabled = !isRunning) { onRun(cmd) }
                                .sizeIn(minWidth = 48.dp, minHeight = Space.touchTarget)
                                .wrapContentHeight(Alignment.CenterVertically)
                                .heightIn(min = 36.dp)
                                .clip(Radius.shapeS)
                                .background(c.surface)
                                .border(1.dp, c.border, Radius.shapeS)
                                .padding(horizontal = Space.s3),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(cmd, style = monoStyle.copy(fontSize = TypeScale.caption), color = c.textSecondary, maxLines = 1)
                        }
                    }
                }
            }

            // Console: edge to edge on the code surface, no card margins (every dp counts at 360 dp).
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                color = c.codeBackground,
                contentColor = commandTextColor,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(terminalScrollState)
                        .padding(horizontal = Space.s4, vertical = Space.s3),
                    verticalArrangement = Arrangement.spacedBy(Space.s2),
                ) {
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.s3)) {
                            if (lines.isEmpty() && !isRunning) {
                            }
                            lines.forEach { item ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TerminalCommandPrompt(promptPath = terminalPromptPath, command = item.command, style = monoStyle)
                                    if (item.output.isNotEmpty()) {
                                        Text(
                                            text = sanitizeTerminalOutput(item.output),
                                            style = monoStyle,
                                            color = if (item.exitCode != 0) c.danger else outputTextColor,
                                        )
                                    }
                                    if (item.exitCode != 0) {
                                        Text(stringResource(R.string.d04_term_exit_code, item.exitCode), style = monoStyle.copy(fontSize = TypeScale.caption), color = c.danger)
                                    }
                                }
                            }
                            if (isRunning && currentCommand != null) {
                                TerminalCommandPrompt(promptPath = terminalPromptPath, command = currentCommand, style = monoStyle)
                            }
                            if (liveOutput.isNotBlank()) {
                                Text(sanitizeTerminalOutput(liveOutput), style = monoStyle, color = outputTextColor)
                            }
                        }
                    }
                    run {
                        // While a process is running, keep the input surface visually
                        // empty until the user types. A permanent prompt/cursor here
                        // changed the console height and made auto-scroll look like a
                        // full terminal refresh on every blink.
                        val prefix = promptPrefix
                        // 0.1.1 (Stitch review: nothing showed the terminal waits for a command): while the field is not
                        // focused, a still block cursor after the prompt (no blink, so the console never relayouts).
                        var inputFocused by remember { mutableStateOf(false) }
                        val idleCursor = !inputFocused && !isRunning
                        val cursorColor = c.accent
                        val prefixVisualTransformation = remember(prefix, promptColor, commandTextColor, idleCursor, cursorColor) {
                            VisualTransformation { text ->
                                val transformed = buildAnnotatedString {
                                    withStyle(SpanStyle(color = promptColor)) {
                                        append(prefix)
                                    }
                                    withStyle(SpanStyle(color = commandTextColor)) {
                                        append(text.text)
                                    }
                                    if (idleCursor) withStyle(SpanStyle(color = cursorColor)) { append(TERMINAL_IDLE_CURSOR) }
                                }
                                val offsetMapping = object : OffsetMapping {
                                    override fun originalToTransformed(offset: Int): Int =
                                        (offset + prefix.length).coerceIn(0, prefix.length + text.length)

                                    override fun transformedToOriginal(offset: Int): Int =
                                        (offset - prefix.length).coerceIn(0, text.length)
                                }
                                TransformedText(transformed, offsetMapping)
                            }
                        }

                        val inputLabel = stringResource(R.string.d8_a11y_terminal_input)
                        BasicTextField(
                            value = commandInput,
                            onValueChange = { next ->
                                if (ctrlActive && next.text.length > commandInput.text.length) {
                                    val inserted = next.text.substring(
                                        commandInput.selection.start.coerceAtMost(next.text.length),
                                        next.selection.end.coerceAtMost(next.text.length),
                                    )
                                    if (inserted.any { it.equals('c', ignoreCase = true) }) {
                                        if (isRunning) {
                                            onInterrupt?.invoke()
                                        } else {
                                            // A shell with no foreground process uses
                                            // Ctrl+C to cancel the current command line.
                                            commandInput = TextFieldValue()
                                        }
                                        ctrlActive = false
                                    } else {
                                        commandInput = next
                                        ctrlActive = false
                                    }
                                } else {
                                    commandInput = next
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Space.touchTarget)
                                .semantics { contentDescription = inputLabel }
                                .onFocusChanged { inputFocused = it.isFocused }
                                .focusRequester(inputFocusRequester),
                            singleLine = false,
                            visualTransformation = prefixVisualTransformation,
                            cursorBrush = SolidColor(c.accent),
                            textStyle = monoStyle.copy(color = commandTextColor),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = { submitCommand() },
                                onDone = { submitCommand() },
                                onGo = { submitCommand() },
                            ),
                        )
                    }
                    Spacer(Modifier.height(Space.s5))
                }
            }

            // Extra keys (Termux style), always shown — they matter most while the phone keyboard is up,
            // because Android keyboards have no Esc, Tab, Ctrl or arrows.
            HorizontalDivider(thickness = 1.dp, color = c.border)
            val insert: (String) -> Unit = { text ->
                val start = commandInput.selection.min
                val end = commandInput.selection.max
                val next = commandInput.text.replaceRange(start, end, text)
                commandInput = TextFieldValue(next, TextRange(start + text.length))
            }
            // 0.2.2 A3-8 (Guest 2:47 PM): the bar scrolled sideways, so « → » sat past the edge and Ctrl+C had no key. Two
            // Termux rows, every key an equal share of the width (≥ 48 dp at 360 dp), nothing past the edge.
            val previous = {
                commandHistory.getOrNull(if (historyIndex < 0) commandHistory.lastIndex else (historyIndex - 1).coerceAtLeast(0))?.let {
                    historyIndex = if (historyIndex < 0) commandHistory.lastIndex else (historyIndex - 1).coerceAtLeast(0)
                    commandInput = TextFieldValue(it, TextRange(it.length))
                }
                Unit
            }
            val nextCommand = {
                if (historyIndex >= 0) {
                    historyIndex = (historyIndex + 1).takeIf { it < commandHistory.size } ?: -1
                    val next = commandHistory.getOrNull(historyIndex) ?: ""
                    commandInput = TextFieldValue(next, TextRange(next.length))
                }
            }
            val ctrlC = {
                // Same as Ctrl then C: interrupt the running command, or drop the line being typed.
                if (isRunning) onInterrupt?.invoke() else commandInput = TextFieldValue()
                ctrlActive = false
            }
            Column(Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth()) {
                    TerminalKey("ESC", stringResource(R.string.ws_terminal_escape)) { commandInput = TextFieldValue() }
                    TerminalKey("TAB", stringResource(R.string.d04_term_tab)) { insert("\t") }
                    TerminalKey("CTRL", stringResource(R.string.ws_terminal_ctrl_modifier), active = ctrlActive) {
                        ctrlActive = !ctrlActive
                        if (ctrlActive) openTerminalKeyboard()
                    }
                    TerminalKey("←", stringResource(R.string.ws_terminal_cursor_left)) {
                        commandInput = commandInput.copy(selection = TextRange((commandInput.selection.start - 1).coerceAtLeast(0)))
                    }
                    TerminalKey("↑", stringResource(R.string.ws_terminal_previous_command), onClick = previous)
                    TerminalKey("↓", stringResource(R.string.ws_terminal_next_command), onClick = nextCommand)
                    TerminalKey("→", stringResource(R.string.ws_terminal_cursor_right)) {
                        commandInput = commandInput.copy(selection = TextRange((commandInput.selection.end + 1).coerceAtMost(commandInput.text.length)))
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    TerminalKey("^C", stringResource(R.string.v022d_ctrl_c), onClick = ctrlC)
                    TerminalKey("ALT", stringResource(R.string.ws_terminal_alt_modifier), active = altActive) { altActive = !altActive }
                    listOf("|", "/", "-", "~", "*").forEach { symbol ->
                        TerminalKey(symbol, symbol) { insert(symbol) }
                    }
                }
            }
        }
        }
    }
}

/** 0.2.2 A3-8: tag prefix of the extra keys (« term_key_→ »). */
internal const val TERMINAL_KEY_TAG = "term_key_"

/** One extra key: an equal share of its row (≥ 48 dp at 360 dp), Inter label, accent when the modifier is latched. */
@Composable
private fun RowScope.TerminalKey(label: String, description: String, active: Boolean = false, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        modifier = Modifier
            .weight(1f)
            .testTag(TERMINAL_KEY_TAG + label)
            .sizeIn(minWidth = 48.dp, minHeight = Space.touchTarget)
            .background(if (active) c.accent else Color.Transparent)
            .semantics { contentDescription = description }
            .clickable(onClick = onClick)
            .padding(horizontal = Space.s1),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            // Inter, not bold JetBrains Mono: bold mono rendered non-deterministically under Robolectric (golden flake).
            style = MaterialTheme.typography.labelLarge,
            // 0.2.2 A3-8: key caps are sized like a keyboard's (dp, not scaled by the text size): at 150 % « CTRL » no
            // longer fits its share of a 360 dp row, and the phone keyboard's own keys do not grow either.
            fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { 14.dp.toSp() },
            fontWeight = FontWeight.SemiBold,
            color = if (active) c.onAccent else c.textPrimary,
            maxLines = 1,
        )
    }
}

@Composable
private fun TerminalCommandPrompt(promptPath: String, command: String, style: androidx.compose.ui.text.TextStyle) {
    val c = OutlawTheme.colors
    val promptColor = c.textSecondary
    val commandColor = c.textPrimary
    val promptText = remember(promptPath, command, promptColor, commandColor) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = promptColor)) {
                append("outlaw:$promptPath# ")
            }
            withStyle(SpanStyle(color = commandColor)) {
                append(command)
            }
        }
    }
    Text(text = promptText, modifier = Modifier.fillMaxWidth(), style = style, softWrap = true)
}

/** 0.1.1: the terminal's shortcut row (fades out at its end while more chips sit past it). */
internal const val TERMINAL_QUICK_ROW_TAG = "o11-terminal-quick-row"
/** 0.1.1: the still block cursor shown after the prompt while the field is not focused. */
internal const val TERMINAL_IDLE_CURSOR = "▋"
