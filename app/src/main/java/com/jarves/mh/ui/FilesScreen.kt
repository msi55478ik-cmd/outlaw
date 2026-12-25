package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.jarves.mh.ui.design.JetBrainsMono
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SkeletonRows
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.material3.TriStateCheckbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.model.WorkspaceEntry
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.jarves.mh.ui.theme.PocketOrange
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import com.jarves.mh.R
import com.jarves.mh.ui.design.ellipsisIsIntended
import com.jarves.mh.ui.design.MiddleEllipsisText
import com.jarves.mh.ui.design.isLargeText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileViewerScreen(
    file: OpenedFileState,
    editingAllowed: Boolean,
    onClose: () -> Unit,
    onBeginEdit: () -> Unit,
    onDraftChange: (String) -> Unit,
    onCancelEdit: () -> Unit,
    onSave: () -> Unit,
    onReload: () -> Unit,
    onDismissConflict: () -> Unit,
) {
    val fileName = file.path.substringAfterLast('/')
    val ext = fileName.substringAfterLast('.', "")
    val isMarkdown = ext == "md"
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showFind by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var editorValue by remember(file.path, file.editing) { mutableStateOf(TextFieldValue(file.draft)) }
    var undoHistory by remember(file.path, file.editing) { mutableStateOf(emptyList<TextFieldValue>()) }
    var redoHistory by remember(file.path, file.editing) { mutableStateOf(emptyList<TextFieldValue>()) }
    val matches = remember(editorValue.text, findQuery) {
        if (findQuery.isBlank()) emptyList() else buildList {
            var start = 0
            while (start <= editorValue.text.length - findQuery.length) {
                val index = editorValue.text.indexOf(findQuery, start, ignoreCase = true)
                if (index < 0) break
                add(index)
                start = index + findQuery.length.coerceAtLeast(1)
            }
        }
    }
    val currentMatch = matches.indexOfFirst { it >= editorValue.selection.start }.let { if (it < 0 && matches.isNotEmpty()) 0 else it }

    fun leaveEditor() {
        if (file.dirty) showUnsavedDialog = true else onCancelEdit()
    }

    BackHandler {
        if (file.editing) leaveEditor() else onClose()
    }

    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text(stringResource(R.string.unsaved_changes)) },
            text = { Text(stringResource(R.string.unsaved_changes_description)) },
            confirmButton = {
                TextButton(onClick = { showUnsavedDialog = false; onSave() }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showUnsavedDialog = false; onCancelEdit() }) { Text(stringResource(R.string.discard)) }
                    TextButton(onClick = { showUnsavedDialog = false }) { Text(stringResource(R.string.keep_editing)) }
                }
            },
        )
    }

    if (file.conflict) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.file_changed_title)) },
            text = { Text(stringResource(R.string.file_changed_description)) },
            confirmButton = { TextButton(onClick = onReload) { Text(stringResource(R.string.reload)) } },
            dismissButton = { TextButton(onClick = onDismissConflict) { Text(stringResource(R.string.cancel)) } },
        )
    }

    // 0.4 D5: the code surface tokens shared with chat code blocks (MarkdownText), no fixed palette.
    val outlaw = OutlawTheme.colors
    val codeBackground = outlaw.codeBackground
    val codeText = outlaw.textPrimary
    val gutterText = outlaw.textTertiary
    val toolbarBackground = outlaw.surface

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(fileName, Modifier.ellipsisIsIntended(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // FD4: the path keeps its start and its end ("/workspace/…/panier/page.tsx").
                        MiddleEllipsisText(
                            file.path,
                            style = CodeTextStyle.copy(fontSize = TypeScale.caption, textDirection = TextDirection.Ltr),
                            color = outlaw.textTertiary,
                        )
                    }
                },
                navigationIcon = {
                    // DRFIX8 (DR-DRFIX6 M2): the one back link, naming the parent.
                    // DRFIX10 (RV-DRFIX8 SHOULD 2/3): in edit mode the link goes back to this file's viewer, so it names the file;
                    // otherwise « ‹ Fichiers », spoken « Fichiers, Fermer le fichier » (the visible word first).
                    if (file.editing) {
                        com.jarves.mh.ui.engines.IosBackLink(file.path.substringAfterLast('/'), onBack = ::leaveEditor)
                    } else {
                        com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.tab_files), description = stringResource(R.string.close_file), onBack = onClose)
                    }
                },
                actions = {
                    if (file.editing) {
                        TextButton(onClick = ::leaveEditor, enabled = !file.saving) { Text(stringResource(R.string.cancel)) }
                        IconButton(onClick = onSave, enabled = file.dirty && !file.saving && editingAllowed) {
                            if (file.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Icon(OutlawIcons.Save, stringResource(R.string.save_file))
                        }
                    } else if (file.content != null) {
                        // Empty files (e.g. just created) can still be edited; there is just nothing to copy.
                        if (file.content.isNotEmpty()) {
                            IconButton(onClick = {
                                clipboard.setText(AnnotatedString(file.content))
                                copied = true
                                scope.launch { delay(2000); copied = false }
                            }) {
                                Icon(
                                    if (copied) OutlawIcons.Check else OutlawIcons.Copy,
                                    stringResource(R.string.copy_file_contents),
                                    tint = if (copied) outlaw.accentText else outlaw.textSecondary,
                                )
                            }
                        }
                        if (file.readOnlyReason == null) {
                            IconButton(onClick = onBeginEdit, enabled = editingAllowed) {
                                Icon(OutlawIcons.Pencil, stringResource(R.string.edit_file))
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        // Code reads left to right in every locale (Arabic included).
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                file.loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = outlaw.accent)
                    }
                }
                file.content == null -> {
                    val reason = when (file.readOnlyReason) {
                        FileReadOnlyReason.BINARY -> R.string.file_binary_description
                        FileReadOnlyReason.INVALID_UTF8 -> R.string.file_invalid_utf8_description
                        FileReadOnlyReason.UNSAFE -> R.string.file_unsafe_description
                        else -> R.string.file_could_not_read
                    }
                    EmptyState(Icons.Outlined.Description, stringResource(R.string.no_content), error = stringResource(reason))
                }
                file.editing -> {
                    val vertical = rememberScrollState()
                    val horizontal = rememberScrollState()
                    Column(Modifier.fillMaxSize().background(codeBackground)) {
                        CompositionLocalProvider(LocalContentColor provides codeText) {
                        Row(
                            Modifier.fillMaxWidth().background(toolbarBackground).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    val previous = undoHistory.lastOrNull() ?: return@IconButton
                                    undoHistory = undoHistory.dropLast(1)
                                    redoHistory = (redoHistory + editorValue).takeLast(50)
                                    editorValue = previous
                                    onDraftChange(previous.text)
                                },
                                enabled = undoHistory.isNotEmpty(),
                            ) { Icon(Icons.AutoMirrored.Outlined.Undo, stringResource(R.string.undo)) }
                            IconButton(
                                onClick = {
                                    val next = redoHistory.lastOrNull() ?: return@IconButton
                                    redoHistory = redoHistory.dropLast(1)
                                    undoHistory = (undoHistory + editorValue).takeLast(50)
                                    editorValue = next
                                    onDraftChange(next.text)
                                },
                                enabled = redoHistory.isNotEmpty(),
                            ) { Icon(Icons.AutoMirrored.Outlined.Redo, stringResource(R.string.redo)) }
                            IconButton(onClick = { showFind = !showFind }) {
                                Icon(Icons.Outlined.Search, stringResource(R.string.find_in_file))
                            }
                            Text(
                                if (file.dirty) stringResource(R.string.unsaved) else stringResource(R.string.saved),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = TypeScale.caption,
                            )
                        }
                        if (showFind) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = findQuery,
                                    onValueChange = { findQuery = it },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    label = { Text(stringResource(R.string.find)) },
                                )
                                Text(
                                    if (matches.isEmpty()) "0/0" else "${currentMatch + 1}/${matches.size}",
                                    Modifier.padding(horizontal = 8.dp),
                                    fontSize = TypeScale.caption,
                                    color = codeText,
                                )
                                IconButton(onClick = {
                                    if (matches.isNotEmpty()) {
                                        val index = if (currentMatch <= 0) matches.lastIndex else currentMatch - 1
                                        editorValue = editorValue.copy(selection = TextRange(matches[index], matches[index] + findQuery.length))
                                    }
                                }) { Icon(OutlawIcons.ChevronUp, stringResource(R.string.previous_match)) }
                                IconButton(onClick = {
                                    if (matches.isNotEmpty()) {
                                        val index = if (currentMatch >= matches.lastIndex) 0 else currentMatch + 1
                                        editorValue = editorValue.copy(selection = TextRange(matches[index], matches[index] + findQuery.length))
                                    }
                                }) { Icon(OutlawIcons.ChevronDown, stringResource(R.string.next_match)) }
                            }
                        }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        Row(
                            Modifier.fillMaxSize().verticalScroll(vertical),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                (1..editorValue.text.count { it == '\n' } + 1).joinToString("\n"),
                                modifier = Modifier.width(48.dp).padding(horizontal = 8.dp, vertical = 10.dp),
                                fontFamily = JetBrainsMono,
                                fontSize = TypeScale.labelMedium,
                                lineHeight = 20.sp,
                                color = gutterText,
                                textAlign = TextAlign.End,
                            )
                            BasicTextField(
                                value = editorValue,
                                onValueChange = { next ->
                                    if (next.text != editorValue.text) {
                                        undoHistory = (undoHistory + editorValue).takeLast(50)
                                        redoHistory = emptyList()
                                    }
                                    editorValue = next
                                    onDraftChange(next.text)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(horizontal)
                                    .widthIn(min = 720.dp)
                                    .padding(vertical = 10.dp, horizontal = 8.dp),
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    fontFamily = JetBrainsMono,
                                    fontFeatureSettings = "liga 0, calt 0",
                                    fontSize = TypeScale.labelMedium,
                                    lineHeight = 20.sp,
                                    color = codeText,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                }
                isMarkdown -> {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item { MarkdownText(markdown = file.content, color = MaterialTheme.colorScheme.onSurface) }
                    }
                }
                else -> {
                    // Code / plain-text viewer
                    val codeListState = rememberLazyListState()
                    val targetIndex = file.targetLine?.minus(1)?.coerceAtLeast(0)
                    LaunchedEffect(file.path, targetIndex) {
                        if (targetIndex != null) codeListState.scrollToItem(targetIndex)
                    }
                    LazyColumn(
                        state = codeListState,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .background(codeBackground),
                    ) {
                        val lines = file.content.lines()
                        items(lines.size) { idx ->
                            val isTargetLine = idx == targetIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (isTargetLine) outlaw.accent.copy(alpha = 0.18f) else Color.Transparent)
                                    .padding(vertical = 1.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    modifier = Modifier
                                        .width(42.dp)
                                        .padding(start = 8.dp, end = 6.dp),
                                    fontFamily = JetBrainsMono,
                                    fontSize = TypeScale.caption,
                                    color = gutterText,
                                    textAlign = TextAlign.End,
                                )
                                Text(
                                    text = lines[idx],
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp),
                                    style = CodeTextStyle,
                                    fontFamily = JetBrainsMono,
                                    fontSize = TypeScale.labelMedium,
                                    lineHeight = 19.sp,
                                    color = codeText,
                                )
                            }
                        }
                    }
                }
            }
            if (!file.editing && file.readOnlyReason == FileReadOnlyReason.TOO_LARGE) {
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = Radius.shapeM,
                ) {
                    Text(stringResource(R.string.file_too_large_description), Modifier.padding(12.dp), fontSize = TypeScale.caption)
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FilesTab(
    files: List<WorkspaceEntry>,
    loading: Boolean,
    suggestedProjectRoot: String?,
    onRefresh: () -> Unit,
    onLoadDirectory: (String) -> Unit,
    onOpenFile: (WorkspaceEntry) -> Unit,
    onUseSuggestedProjectRoot: () -> Unit,
    selectionMode: Boolean,
    exportSelection: ExportSelection,
    exportRunning: Boolean,
    exportEnabled: Boolean,
    onEnterSelection: () -> Unit,
    onCancelSelection: () -> Unit,
    onToggleSelection: (WorkspaceEntry) -> Unit,
    onSelectAll: () -> Unit,
    onDownloadSelection: () -> Unit,
    fileOpsEnabled: Boolean = false,
    onCreateEntry: (parentPath: String, name: String, isDirectory: Boolean) -> Unit = { _, _, _ -> },
    onRenameEntry: (path: String, newName: String) -> Unit = { _, _ -> },
    onDeleteEntry: (path: String) -> Unit = {},
    onUploadInto: (parentPath: String) -> Unit = {},
    onShareFile: (path: String) -> Unit = {},
    onSaveFileCopy: (path: String) -> Unit = {},
) {
    // 0.4 D5: breadcrumb navigation, one folder at a time like a phone file manager ("" = project root).
    // The VM still loads a folder's children on demand (onLoadDirectory); this only changes what is shown.
    var currentDir by rememberSaveable { mutableStateOf("") }
    var nameDialog by remember { mutableStateOf<FileNameDialog?>(null) }
    var deleteTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var rootMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(files.map { it.path }, loading) {
        // The folder disappeared (deleted, renamed, project switched): fall back to the root.
        if (!loading && currentDir.isNotEmpty() && files.isNotEmpty() && files.none { it.isDirectory && it.path == currentDir }) currentDir = ""
    }
    BackHandler(enabled = currentDir.isNotEmpty()) { currentDir = currentDir.substringBeforeLast('/', "") }
    val openDirectory: (String) -> Unit = { path ->
        if (path.isNotEmpty() && files.none { it.path.startsWith("$path/") }) onLoadDirectory(path)
        currentDir = path
    }
    val visibleFiles = files.filter { it.path.substringBeforeLast('/', "") == currentDir }
    fun selectionState(entry: WorkspaceEntry): ToggleableState {
        if (!entry.isDirectory) return if (exportSelection.includes(entry.path)) ToggleableState.On else ToggleableState.Off
        val descendants = files.filter { it.path == entry.path || it.path.startsWith("${entry.path}/") }
        val selected = descendants.count { exportSelection.includes(it.path) }
        return when {
            selected == 0 -> ToggleableState.Off
            selected == descendants.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    }
    val hasSelection = files.any { !it.isDirectory && exportSelection.includes(it.path) } ||
        files.any { it.isDirectory && selectionState(it) != ToggleableState.Off }
    val c = OutlawTheme.colors

    // FD4 R4-M7: at 150 % text "Sélectionner des fichiers" + two text buttons don't share one line: the title goes above.
    val stackedTitle = selectionMode && isLargeText()
    val headerTitle = stringResource(if (selectionMode) R.string.select_files else R.string.workspace_files)
    // UXA DS-E #45 (DESIGN_AUDIT #45): inside the Fichiers sheet the sheet header already says « Fichiers »; the inner
    // bar keeps only its actions (the selection title « Sélectionner des fichiers » still shows, it says something new).
    val showHeaderTitle = selectionMode || !com.jarves.mh.ui.sheets.LocalInOutlawSheet.current
    Column(Modifier.fillMaxSize()) {
        if (stackedTitle) {
            Text(
                headerTitle,
                Modifier.fillMaxWidth().padding(start = Space.screen, end = Space.screen, top = Space.s3),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Space.screen, end = Space.s1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (stackedTitle || !showHeaderTitle) Spacer(Modifier.weight(1f)) else Text(
                headerTitle,
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
            )
            if (selectionMode) {
                TextButton(onClick = onSelectAll, modifier = Modifier.heightIn(min = Space.touchTarget)) { Text(stringResource(R.string.select_all)) }
                TextButton(onClick = onCancelSelection, enabled = !exportRunning, modifier = Modifier.heightIn(min = Space.touchTarget)) { Text(stringResource(R.string.cancel)) }
            } else {
                Box {
                    IconButton(onClick = { rootMenuOpen = true }, enabled = fileOpsEnabled) {
                        Icon(OutlawIcons.Plus, stringResource(R.string.fm_new), tint = c.textSecondary)
                    }
                    DropdownMenu(expanded = rootMenuOpen, onDismissRequest = { rootMenuOpen = false }) {
                        FolderActionItems(
                            onNewFile = { rootMenuOpen = false; nameDialog = FileNameDialog.Create(currentDir, isDirectory = false) },
                            onNewFolder = { rootMenuOpen = false; nameDialog = FileNameDialog.Create(currentDir, isDirectory = true) },
                            onUpload = { rootMenuOpen = false; onUploadInto(currentDir) },
                        )
                    }
                }
                if (!loading && files.any { !it.isDirectory }) {
                    IconButton(onClick = onEnterSelection, enabled = exportEnabled) {
                        Icon(OutlawIcons.Download, stringResource(R.string.export_project_zip), tint = c.textSecondary)
                    }
                }
                if (loading) {
                    Box(Modifier.size(Space.touchTarget), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent)
                    }
                } else {
                    IconButton(onClick = onRefresh) { Icon(OutlawIcons.RefreshCw, stringResource(R.string.ws_refresh_files), tint = c.textSecondary) }
                }
            }
        }
        FilesBreadcrumb(path = currentDir, onNavigate = openDirectory)
        HorizontalDivider(thickness = 1.dp, color = c.border)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.s4)) {
            if (suggestedProjectRoot != null && currentDir.isEmpty()) {
                item(key = "suggested-project-root") {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s3),
                        shape = Radius.shapeM,
                        color = c.surface,
                        contentColor = c.textPrimary,
                        border = BorderStroke(1.dp, c.border),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                            Text(stringResource(R.string.ws_project_folder_detected), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            PrimaryButton(
                                text = stringResource(R.string.ws_use_project_root, suggestedProjectRoot),
                                onClick = onUseSuggestedProjectRoot,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            if (visibleFiles.isEmpty()) {
                item(key = "state") {
                    when {
                        loading -> SkeletonRows(Modifier.padding(top = Space.s3), count = 6)
                        currentDir.isEmpty() -> EmptyState(Icons.Outlined.Folder, stringResource(R.string.workspace_no_files))
                        else -> EmptyState(Icons.Outlined.FolderOpen, stringResource(R.string.d04_files_folder_empty))
                    }
                }
            }
            items(visibleFiles, key = { it.path }) { entry ->
                var entryMenuOpen by remember { mutableStateOf(false) }
                FileRow(
                    entry = entry,
                    selectionMode = selectionMode,
                    selection = selectionState(entry),
                    onClick = {
                        when {
                            selectionMode -> onToggleSelection(entry)
                            entry.isDirectory -> openDirectory(entry.path)
                            else -> onOpenFile(entry)
                        }
                    },
                    onLongClick = { if (!selectionMode && fileOpsEnabled) entryMenuOpen = true },
                    onToggle = { onToggleSelection(entry) },
                    onOpenFolder = { openDirectory(entry.path) },
                ) {
                    if (!selectionMode && fileOpsEnabled) {
                        Box {
                            IconButton(onClick = { entryMenuOpen = true }) {
                                Icon(
                                    Icons.Outlined.MoreVert,
                                    stringResource(R.string.fm_more_actions, entry.name),
                                    modifier = Modifier.size(20.dp),
                                    tint = c.textTertiary,
                                )
                            }
                            DropdownMenu(expanded = entryMenuOpen, onDismissRequest = { entryMenuOpen = false }) {
                                if (entry.isDirectory) {
                                    FolderActionItems(
                                        onNewFile = { entryMenuOpen = false; nameDialog = FileNameDialog.Create(entry.path, isDirectory = false) },
                                        onNewFolder = { entryMenuOpen = false; nameDialog = FileNameDialog.Create(entry.path, isDirectory = true) },
                                        onUpload = { entryMenuOpen = false; onUploadInto(entry.path) },
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.fm_share)) },
                                        leadingIcon = { Icon(Icons.Outlined.Share, null) },
                                        onClick = { entryMenuOpen = false; onShareFile(entry.path) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.fm_save_copy)) },
                                        leadingIcon = { Icon(OutlawIcons.Download, null) },
                                        onClick = { entryMenuOpen = false; onSaveFileCopy(entry.path) },
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.fm_rename)) },
                                    leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) },
                                    onClick = { entryMenuOpen = false; nameDialog = FileNameDialog.Rename(entry.path, entry.name) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.fm_delete), color = c.danger) },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = c.danger) },
                                    onClick = { entryMenuOpen = false; deleteTarget = entry },
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(start = 54.dp), thickness = 1.dp, color = c.border)
            }
            if (selectionMode) {
                item(key = "download-selection") {
                    PrimaryButton(
                        text = stringResource(if (exportRunning) R.string.creating_zip else R.string.download_zip),
                        onClick = onDownloadSelection,
                        icon = OutlawIcons.Download,
                        enabled = hasSelection && !exportRunning && exportEnabled,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.screen, vertical = Space.s4).navigationBarsPadding(),
                    )
                }
            }
        }
    }

    nameDialog?.let { dialog ->
        var name by remember(dialog) {
            val initial = (dialog as? FileNameDialog.Rename)?.currentName.orEmpty()
            // Preselect the stem so typing replaces the name but keeps the extension.
            mutableStateOf(TextFieldValue(initial, TextRange(0, initial.substringBeforeLast('.', initial).length)))
        }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(dialog) { focusRequester.requestFocus() }
        val title = when (dialog) {
            is FileNameDialog.Create -> stringResource(if (dialog.isDirectory) R.string.fm_new_folder else R.string.fm_new_file)
            is FileNameDialog.Rename -> stringResource(R.string.fm_rename)
        }
        val confirm = {
            when (dialog) {
                is FileNameDialog.Create -> onCreateEntry(dialog.parentPath, name.text, dialog.isDirectory)
                is FileNameDialog.Rename -> onRenameEntry(dialog.path, name.text)
            }
            nameDialog = null
        }
        AlertDialog(
            onDismissRequest = { nameDialog = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val parent = when (dialog) {
                        is FileNameDialog.Create -> dialog.parentPath
                        is FileNameDialog.Rename -> dialog.path.substringBeforeLast('/', "")
                    }
                    Text(
                        "/" + parent,
                        fontFamily = FontFamily.Monospace,
                        fontSize = TypeScale.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.fm_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (name.text.isNotBlank()) confirm() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = confirm, enabled = name.text.isNotBlank()) {
                    Text(stringResource(if (dialog is FileNameDialog.Rename) R.string.fm_rename else R.string.fm_create))
                }
            },
            dismissButton = { TextButton(onClick = { nameDialog = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    deleteTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.fm_delete_title, entry.name)) },
            text = { Text(stringResource(if (entry.isDirectory) R.string.fm_delete_folder_desc else R.string.fm_delete_file_desc)) },
            confirmButton = {
                TextButton(onClick = { onDeleteEntry(entry.path); deleteTarget = null }) {
                    Text(stringResource(R.string.fm_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private sealed interface FileNameDialog {
    data class Create(val parentPath: String, val isDirectory: Boolean) : FileNameDialog
    data class Rename(val path: String, val currentName: String) : FileNameDialog
}

/** Project › app › panier: each segment is a 48 dp target. Paths read left to right, also in Arabic. */
@Composable
private fun FilesBreadcrumb(path: String, onNavigate: (String) -> Unit) {
    val c = OutlawTheme.colors
    val scroll = rememberScrollState()
    LaunchedEffect(path) { scroll.scrollTo(scroll.maxValue) }
    val segments = if (path.isEmpty()) emptyList() else path.split('/')
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = Space.s2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BreadcrumbSegment(stringResource(R.string.d04_files_root), current = segments.isEmpty(), icon = Icons.Outlined.Folder) { onNavigate("") }
            segments.forEachIndexed { i, name ->
                Text("/", color = c.textTertiary, style = CodeTextStyle)
                BreadcrumbSegment(name, current = i == segments.lastIndex) { onNavigate(segments.take(i + 1).joinToString("/")) }
            }
        }
    }
}

@Composable
private fun BreadcrumbSegment(label: String, current: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier
            .heightIn(min = Space.touchTarget)
            .clip(Radius.shapeS)
            .clickable(enabled = !current, onClick = onClick)
            .padding(horizontal = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = if (current) c.textPrimary else c.textTertiary)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            color = if (current) c.textPrimary else c.textSecondary,
            maxLines = 1,
            softWrap = false, // the crumb row scrolls sideways: a segment is never cut
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileRow(
    entry: WorkspaceEntry,
    selectionMode: Boolean,
    selection: ToggleableState,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggle: () -> Unit,
    onOpenFolder: () -> Unit,
    actions: @Composable () -> Unit,
) {
    val c = OutlawTheme.colors
    val context = LocalContext.current
    val meta = if (entry.isDirectory) {
        entry.childCount?.let { pluralStringResource(R.plurals.d04_files_items, it, it) } ?: stringResource(R.string.d04_files_counting)
    } else {
        val size = localizedFileSize(entry.sizeBytes)
        if (entry.modifiedMillis > 0) {
            val date = android.text.format.DateUtils.getRelativeTimeSpanString(
                entry.modifiedMillis, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
                android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE,
            )
            com.jarves.mh.ui.design.joinParts(size, date.toString())
        } else size
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = if (selectionMode) Space.s1 else Space.screen, end = Space.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            val selectLabel = stringResource(R.string.d8_a11y_select_file, entry.name)
            TriStateCheckbox(state = selection, onClick = onToggle, modifier = Modifier.semantics { contentDescription = selectLabel })
        }
        Icon(
            if (entry.isDirectory) Icons.Outlined.Folder else fileTypeIcon(entry.name),
            null,
            Modifier.size(22.dp),
            tint = if (entry.isDirectory) c.textPrimary else c.textSecondary,
        )
        Spacer(Modifier.width(Space.s4))
        Column(Modifier.weight(1f).padding(vertical = Space.s2)) {
            Text(
                entry.name,
                // FD4: a long file name may end in "…" on its one line; the row opens the file.
                // INT1 (design R11 M3): at large text the name wraps to 2 lines (« waveSignature.ts » stays
                // readable, extension included) and the row grows; the size/change line stays under it.
                Modifier.ellipsisIsIntended(),
                style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                color = c.textPrimary,
                maxLines = if (com.jarves.mh.ui.design.isLargeText()) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(meta, style = MaterialTheme.typography.bodySmall, color = c.textTertiary)
        }
        actions()
        if (entry.isDirectory) {
            if (selectionMode) {
                IconButton(onClick = onOpenFolder) {
                    Icon(OutlawIcons.ChevronRight, stringResource(R.string.d04_files_open_folder, entry.name), tint = c.textTertiary)
                }
            } else {
                Icon(OutlawIcons.ChevronRight, null, Modifier.padding(end = Space.s2).size(20.dp), tint = c.textTertiary)
            }
        }
    }
}

/** "318 o", "1,8 Ko", "2,4 Mo", "1,5 Go" in French, a no-break space before the unit; units from strings_d04, decimals from the locale. */
@Composable
internal fun localizedFileSize(bytes: Long): String {
    // DRFIX14 (DR-DRFIX12 SHOULD N1): the UI language's digits (first run and Files read the same way).
    val locale = com.jarves.mh.ui.design.currentLocale()
    val nf = remember(locale) { java.text.NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1; minimumFractionDigits = 0 } }
    return when {
        // UXB1 (RV-DRFIX14 SHOULD 1): never four digits (1 023,5 Kio reads « 1 Mo », 1 500 Mio « 1,5 Go »);
        // the d04_size_* / fd4_size_gb templates carry the no-break space (U+202F in French, like « 42 % »).
        bytes < 1_000 -> stringResource(R.string.d04_size_bytes, bytes.toInt())
        bytes / 1_024.0 < 999.95 -> stringResource(R.string.d04_size_kb, nf.format(bytes / 1_024.0))
        bytes / 1_048_576.0 < 999.95 -> stringResource(R.string.d04_size_mb, nf.format(bytes / 1_048_576.0))
        else -> stringResource(R.string.fd4_size_gb, nf.format(bytes / 1_073_741_824.0))
    }
}

private fun fileTypeIcon(name: String): ImageVector = when (name.substringAfterLast('.', "").lowercase()) {
    "md", "txt", "rst" -> Icons.Outlined.Description
    "png", "jpg", "jpeg", "gif", "webp", "svg", "ico" -> Icons.Outlined.Image
    // DRFIX6 (DR-UXA MUST 9): data files (package.json…) get braces, not a settings gear.
    "json", "yaml", "yml", "toml" -> Icons.Outlined.DataObject
    "xml", "lock", "env", "gradle", "properties" -> Icons.Outlined.Settings
    "zip", "tar", "gz", "tgz", "apk" -> Icons.Outlined.Inventory2
    else -> Icons.Outlined.Code
}

@Composable
private fun FolderActionItems(onNewFile: () -> Unit, onNewFolder: () -> Unit, onUpload: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.fm_new_file)) },
        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, null) },
        onClick = onNewFile,
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.fm_new_folder)) },
        leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) },
        onClick = onNewFolder,
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.fm_upload_here)) },
        leadingIcon = { Icon(OutlawIcons.Upload, null) },
        onClick = onUpload,
    )
}

/** Creates an empty file in the app cache for the camera app to write into, shared via FileProvider. */
internal fun createCameraPhotoUri(context: Context): Uri {
    val folder = File(context.cacheDir, "camera").apply { mkdirs() }
    // Photos are copied into the project as attachments, so older captures are no longer needed.
    val staleBefore = System.currentTimeMillis() - 60 * 60 * 1000L
    folder.listFiles()?.filter { it.lastModified() < staleBefore }?.forEach { it.delete() }
    val file = File(folder, "photo-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

/** UXA DS-E #38: the one byte-size formatter, in the app language (LocaleHelper keeps Locale.getDefault() on it). */
internal fun formatFileSize(bytes: Long): String = ByteSize.format(bytes, Locale.getDefault())
