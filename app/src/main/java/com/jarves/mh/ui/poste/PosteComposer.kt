package com.jarves.mh.ui.poste

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.ChatAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lane N: Poste's composer — a real brief box that starts a mission (a new chat) in the selected project and sends
 * the brief through the normal send path (sign-in check, queue, one run slot). [onSend] answers whether the brief
 * left; when it did not (a run busy in another project, sign-in missing…) the text stays in the box. SEAM: lane P replaces this composable
 * with the full composer (/ @ ! shortcuts, agent·model pill) through PosteScreen's `composer` slot.
 */
@Composable
fun PosteComposer(
    projectName: String?,
    onSend: (String) -> Boolean,
    modifier: Modifier = Modifier,
    /** The brief with the files picked from « + » (photo, video, file…): the new chat starts with them attached. */
    onSendWithAttachments: ((String, List<Uri>) -> Boolean)? = null,
    /** Design loop r13 (judges r12 + r12b: the home's empty composer had the mic only — Guest's voice-call circle missing): the
     *  wave opens the main agent's latest chat in a call, as the phone's assistant gesture does; null = no wave (no target). */
    onStartCall: (() -> Unit)? = null,
) {
    // UXV1 (AUDIT_GAPS G17): the home's brief is a brand-new chat with no id yet — kept on disk too, so a half-typed
    // brief survives the process being killed (the per-chat drafts already did; this one was lost).
    val draftStore = rememberPosteDraftStore()
    var text by rememberSaveable { mutableStateOf(draftStore?.draft(POSTE_DRAFT_KEY).orEmpty()) }
    if (draftStore != null) {
        LaunchedEffect(Unit) {
            snapshotFlow { text }.drop(1).collectLatest {
                delay(POSTE_DRAFT_DEBOUNCE_MS)
                // beta2 gauntlet R2 (code S7): a key typed in the brief never reaches the draft file.
                draftStore.saveDraft(POSTE_DRAFT_KEY, com.jarves.mh.outlaw.connect.KeyDetector.redact(it))
            }
        }
    }
    val context = LocalContext.current
    // Files picked before the chat exists: shown as the chat's own chips, copied into the new chat when it starts.
    // Code review SHOULD 7: kept across a rotation or an activity recreation (the share itself was already taken).
    var pickedUris by rememberSaveable { mutableStateOf(listOf<String>()) }
    var picked by remember { mutableStateOf(pickedUris.map(Uri::parse).map { it to describeUri(context, it) }) }
    LaunchedEffect(picked) { pickedUris = picked.map { it.first.toString() } }
    val addUris: (List<Uri>) -> Unit = { uris ->
        val room = (POSTE_MAX_ATTACHMENTS - picked.size).coerceAtLeast(0)
        picked = picked + uris.take(room).map { it to describeUri(context, it) }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> addUris(uris) }
    // B4.4 gap #7: what another app shared with Outlaw becomes this brief (added after a half-typed one) and its chips;
    // nothing is sent until the person taps send.
    val incoming by com.jarves.mh.ui.share.ShareIntake.incoming.collectAsState()
    LaunchedEffect(incoming) {
        val shared = incoming ?: return@LaunchedEffect
        if (shared.text.isNotBlank()) text = if (text.isBlank()) shared.text else text.trimEnd() + "\n\n" + shared.text
        if (shared.streams.isNotEmpty()) addUris(shared.streams.map(Uri::parse))
        com.jarves.mh.ui.share.ShareIntake.take(shared)
    }
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingPhoto?.let(Uri::parse)
        pendingPhoto = null
        if (saved && uri != null) addUris(listOf(uri))
    }
    val mediaScope = rememberCoroutineScope()
    val framesLabel = androidx.compose.ui.res.pluralStringResource(
        R.plurals.obs_frames_extracted, com.jarves.mh.ui.obsidian.FrameExtractor.FRAMES, com.jarves.mh.ui.obsidian.FrameExtractor.FRAMES,
    )
    val videoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) mediaScope.launch {
            val frames = withContext(Dispatchers.IO) {
                com.jarves.mh.ui.obsidian.FrameExtractor.extract(context, uri, java.io.File(context.cacheDir, "camera/frames"))
            }
            if (frames.isNotEmpty()) {
                addUris(frames.map { Uri.fromFile(it) })
                android.widget.Toast.makeText(context, framesLabel, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val send = {
        val brief = text.trim()
        val uris = picked.map { it.first }
        // Cleared only once the brief really left (started or queued); a refused brief stays here (RV-N MUST 1).
        val left = when {
            uris.isNotEmpty() && onSendWithAttachments != null -> onSendWithAttachments(brief, uris)
            brief.isNotEmpty() -> onSend(brief)
            else -> false
        }
        if (left) {
            text = ""
            picked = emptyList()
            draftStore?.saveDraft(POSTE_DRAFT_KEY, "")
        }
    }
    // ChatGPT iOS (Guest 2026-10-24, « one identical composer on the home and the chat »): the chat's own [Composer] —
    // « + » (photo, files, screen video, @file), the field « Demande à Outlaw… », the mic and the round send disc.
    CompositionLocalProvider(
        com.jarves.mh.ui.voice.LocalStartCall provides onStartCall,
        com.jarves.mh.ui.obsidian.LocalComposerMedia provides com.jarves.mh.ui.obsidian.ComposerMediaActions(
            annotateScreenshot = null,
            screenVideo = { videoLauncher.launch("video/*") },
        ),
    ) {
        // Design loop r11 (judges r10 + r10b: the home field at 12 dp, every chat's at 16): the 16 dp gutter.
        Box(modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 10.dp).testTag(POSTE_COMPOSER_TAG)) {
            com.jarves.mh.ui.Composer(
                prompt = text,
                onPromptChange = { text = it },
                isRunning = false,
                pendingAttachments = picked.map { it.second },
                onRemoveAttachment = { id -> picked = picked.filterNot { it.second.id == id } },
                onAttach = { runCatching { fileLauncher.launch(arrayOf("*/*")) } },
                onTakePhoto = {
                    runCatching {
                        val uri = com.jarves.mh.ui.createCameraPhotoUri(context)
                        pendingPhoto = uri.toString()
                        photoLauncher.launch(uri)
                    }.onFailure {
                        pendingPhoto = null
                        android.widget.Toast.makeText(context, context.getString(R.string.chat_camera_unavailable), android.widget.Toast.LENGTH_LONG).show()
                    }
                },
                composerModel = null,
                onPick = { types -> runCatching { fileLauncher.launch(types) } },
                onOpenModelSheet = {},
                onStop = {},
                onSend = { send() },
            )
        }
    }
}

/** The home composer (tests find it by this tag). */
const val POSTE_COMPOSER_TAG = "poste-composer"
private const val POSTE_MAX_ATTACHMENTS = 5

/** A picked file's chip before it is copied into the chat: its name, type and size as the provider reports them. */
private fun describeUri(context: android.content.Context, uri: Uri): ChatAttachment {
    var name: String? = null
    var size = 0L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0)
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
    }
    if (uri.scheme == "file") uri.path?.let { java.io.File(it) }?.let { f -> name = name ?: f.name; if (size == 0L) size = f.length() }
    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension((name ?: "").substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"
    return ChatAttachment(displayName = name ?: uri.lastPathSegment ?: "fichier", relativePath = uri.toString(), mimeType = mime, sizeBytes = size)
}

/** DRFIX6 (DR-DRFIX N3): the composer's short hint — « Nouvelle mission… », or UX-B S1 « Écris ta demande… » with no project (a free chat). */
/** DR_UXB1 NIT3: one placeholder, with or without a project; since Guest 2026-10-24 the chat composer's « Demande à Outlaw… » (one composer). */
@Suppress("UNUSED_PARAMETER") // kept: the composer's call sites and tests pass the project they show
internal fun posteHintRes(projectName: String?): Int = R.string.d7_composer_hint

/** The home brief's key in the per-chat draft store (no chat id exists before the first send). */
internal const val POSTE_DRAFT_KEY = "poste:new-chat"
private const val POSTE_DRAFT_DEBOUNCE_MS = 400L

@Composable
private fun rememberPosteDraftStore(): com.jarves.mh.session.RestoreStore? {
    if (androidx.compose.ui.platform.LocalInspectionMode.current) return null
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember(context) { com.jarves.mh.session.RestoreStore(context.applicationContext) }
}
