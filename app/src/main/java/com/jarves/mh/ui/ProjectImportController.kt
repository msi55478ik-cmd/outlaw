package com.jarves.mh.ui

import android.app.Application
import android.app.ActivityManager
import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.os.SystemClock
import android.os.Build
import android.os.StatFs
import android.os.Debug
import android.system.Os
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.data.ApiKeyInfo
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProjectType
import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.model.WorkspaceEntry
import com.jarves.mh.model.projectSlug
import com.jarves.mh.model.generateQuickChatIdentity
import com.jarves.mh.model.providerProtocolForAgent
import com.jarves.mh.network.ConnectionValidation
import com.jarves.mh.network.ModelDiscoveryResult
import com.jarves.mh.network.ProviderApiClient
import com.jarves.mh.network.GitHubRepository
import com.jarves.mh.runtime.ClaudeRuntimeBridge
import com.jarves.mh.runtime.DshRuntimeBridge
import com.jarves.mh.runtime.AgentRegistry
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.runtime.AntigravityAuthController
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.runtime.AntigravityRuntimeBridge
import com.jarves.mh.runtime.NativeSpawnProcess
import com.jarves.mh.runtime.RuntimeInstallProgress
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.runtime.RuntimeSetupController
import com.jarves.mh.runtime.RuntimeSetupService
import com.jarves.mh.runtime.RuntimeSetupSnapshot
import com.jarves.mh.harness.VerifyPlanner
import com.jarves.mh.model.VerifyResult
import com.jarves.mh.runtime.RuntimeSetupStatus
import com.jarves.mh.runtime.readHeadBytes
import com.jarves.mh.runtime.readTailText
import com.jarves.mh.runtime.supportsArm64Runtime
import com.jarves.mh.runtime.AndroidAppInstaller
import com.jarves.mh.runtime.AndroidBuildPhase
import com.jarves.mh.runtime.AndroidBuildRecord
import com.jarves.mh.runtime.AndroidAction
import com.jarves.mh.runtime.AndroidApkInfo
import com.jarves.mh.runtime.AndroidBuildIssue
import com.jarves.mh.runtime.AndroidBuildStage
import com.jarves.mh.runtime.AndroidHealthCheck
import com.jarves.mh.runtime.AndroidHealthFix
import com.jarves.mh.runtime.AndroidHealthStatus
import com.jarves.mh.runtime.AndroidLogLevel
import com.jarves.mh.runtime.AndroidLogLine
import com.jarves.mh.runtime.AndroidLogcatState
import com.jarves.mh.runtime.AndroidProjectTemplateGenerator
import com.jarves.mh.runtime.RuntimeExecutionService
import com.jarves.mh.runtime.RuntimeTaskController
import com.jarves.mh.runtime.androidGradleCommand
import com.jarves.mh.runtime.diagnoseAndroidBuildFailure
import com.jarves.mh.runtime.findAndroidProjectRoot
import com.jarves.mh.runtime.findDebugApk
import com.jarves.mh.runtime.findReusableDebugApk
import com.jarves.mh.runtime.inferAndroidBuildStage
import com.jarves.mh.runtime.isDebugApkStale
import com.jarves.mh.runtime.parseAndroidBuildIssues
import com.jarves.mh.update.AppUpdateInfo
import com.jarves.mh.update.AppUpdater
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.net.UnknownHostException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.jarves.mh.ui.MainViewModel.Companion.MAX_IMPORTED_PROJECT_BYTES
import com.jarves.mh.ui.MainViewModel.Companion.MAX_IMPORTED_ZIP_ENTRIES

/**
 * Creating projects: blank, Android, quick, ZIP import, and the project export.
 *
 * A feature slice of [MainViewModel] (0.4 M14 split): the view model keeps the public entry points
 * as one-line delegates and owns the shared state; this class owns the behaviour.
 */
internal class ProjectImportController(vm: MainViewModel) : VmPart(vm) {
    /**
     * Code critics r7 S1 / r9 S1: a just-built project is saved whole or not at all — its chat index, then the projects
     * list. On a full disk either can fail (the few-byte index may fit where the list does not, and the list's usual
     * save would fail in silence: the project gone at the next start). Then the project leaves the state again, the
     * in-memory list is the old one, and [workspace] and `chats/<id>` go: made a moment ago for a fresh UUID, they hold
     * nothing else. False: the caller says why. Logs the exception class only, never a name or a path. Also the git
     * clone's save (critic R10 S1-r10b, [GitController.saveClonedProject]).
     */
    internal fun saveNewProject(project: Project, chats: List<ProjectChat>, workspace: File): Boolean {
        try {
            vm.preferences.saveProjectChats(project.id, chats)
            _state.update { it.copy(projects = listOf(project) + it.projects) }
            if (vm.persistProjectsNow()) return true
            android.util.Log.w("Outlaw", "project not created: projects list not saved")
        } catch (e: java.io.IOException) {
            android.util.Log.w("Outlaw", "project not created: ${e.javaClass.simpleName}")
        }
        if (_state.value.projects.any { it.id == project.id }) {
            _state.update { s -> s.copy(projects = s.projects.filter { it.id != project.id }) }
            vm.persistProjects() // the in-memory list back to the old one (the disk still holds it)
        }
        workspace.deleteRecursively()
        File(getApplication<Application>().filesDir, "chats/${project.id}").deleteRecursively()
        return false
    }

    /** [prepare] (S2b) runs on the exact project this call creates, before it is saved or shown (sheet: name, approval mode). */
    fun createProject(name: String, prepare: ((Project) -> Project)? = null) {
        vm.activeSession?.flush()
        if (name.isBlank()) return
        if (_state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_before_new_project)) }
            return
        }
        val baseSlug = projectSlug(name)
        val usedSlugs = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
        val slug = generateSequence(1) { it + 1 }
            .map { number -> if (number == 1) baseSlug else "$baseSlug-$number" }
            .first { it !in usedSlugs }
        val built = Project(
            name = name.trim(),
            description = str(R.string.vm_starter_web_project),
            language = "TypeScript",
            slug = slug,
        )
        val project = prepare?.invoke(built) ?: built
        val workspace = File(getApplication<Application>().filesDir, "workspaces/${project.id}").also { it.mkdirs() }
        val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
        if (!saveNewProject(project, listOf(firstChat), workspace)) {
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_project)) }
            return
        }
        vm.configureBridgeRoots(project.id, project.rootPath)
        val guestRoot = vm.projectGuestRoot(project)
        _state.update {
            it.copy(
                activeProject = project,
                workspaceVisible = true,
                workspaceFiles = emptyList(),
                androidProjectDetected = false,
                filesLoading = true,
                projectTerminalLines = emptyList(),
                projectTerminalLiveOutput = "",
                projectTerminalRunning = false,
                projectTerminalCwd = guestRoot,
                projectTerminalCommand = null,
                projectTerminalDraft = null,
                pendingTerminalCommand = null,
                suggestedProjectRoot = null,
                previewReady = false,
                previewUrl = null,
            )
        }
        _state.update { it.copy(projectChats = listOf(firstChat)) }
        vm.sessions.closeAll()
        vm.showChat(project, firstChat.id, listOf(welcomeChatMessage()))
        vm.files.refreshProjectFiles()
    }

    fun createAndroidProject(name: String, template: AndroidTemplate, prepare: ((Project) -> Project)? = null) {
        if (name.isBlank()) return
        if (_state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.an_stop_before_new_project)) }
            return
        }
        val cleanName = name.replace(Regex("\\s+"), " ").trim().take(60)
        val baseSlug = projectSlug(cleanName)
        val usedSlugs = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
        val slug = generateSequence(1) { it + 1 }
            .map { number -> if (number == 1) baseSlug else "$baseSlug-$number" }
            .first { it !in usedSlugs }
        val built = Project(
            name = cleanName,
            description = if (template == AndroidTemplate.COMPOSE) "Android · Jetpack Compose" else "Android · Kotlin + XML",
            language = "Kotlin",
            slug = slug,
            type = ProjectType.ANDROID,
            androidTemplate = template,
        )
        val workspace = File(getApplication<Application>().filesDir, "workspaces/${built.id}")
        runCatching { AndroidProjectTemplateGenerator.generate(workspace, cleanName, template) }
            .onFailure { error ->
                _state.update { it.copy(toastMessage = str(R.string.an_could_not_create_android_project)) }
                return
            }
        val project = prepare?.invoke(built) ?: built
        val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
        if (!saveNewProject(project, listOf(firstChat), workspace)) {
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_project)) }
            return
        }
        vm.openProject(project)
        if (!vm.installer.isStackInstalled(DevStack.ANDROID)) {
            _state.update { it.copy(toastMessage = str(R.string.an_android_project_created_install_tools)) }
        }
    }

    /**
     * A quick project (the free-chat container). UX-B S1: with [title] (the first message), it is named after the
     * conversation, not « Bright Turing ». RV_UXB1 M3: the message is only its display name; the folder slug stays the
     * generated one, so no message text reaches /workspace/<slug> or the guest’s argv.
     * Returns the created project, or null when refused (a toast says why).
     */
    fun createQuickProject(title: String? = null): Project? {
        if (_state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_before_new_project)) }
            return null
        }
        val project = newQuickContainer(title, withFirstChat = true) ?: run {
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_chat)) }
            return null
        }
        vm.openProject(project)
        return project
    }

    /** Outlaw 0.2 item 3: a quick project named after [title], holding the offline web starter, opened. */
    fun createWebApp(title: String): Project? {
        if (_state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_before_new_project)) }
            return null
        }
        val project = newQuickContainer(title, withFirstChat = true) ?: run {
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_chat)) }
            return null
        }
        val workspace = File(getApplication<Application>().filesDir, "workspaces/${project.id}")
        if (runCatching { com.jarves.mh.runtime.WebStarterTemplate.generate(workspace, project.name) }.isFailure) {
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_chat)) }
        }
        vm.openProject(project)
        return project
    }

    /**
     * UX-B S4: a free chat’s hidden container, saved but not opened. [withFirstChat] false when a moved conversation is
     * about to land in it (no extra empty chat). Null when its chat index cannot be written (code critic r8 M1: full
     * disk): nothing is created and nothing half-made is left; the caller says why.
     */
    internal fun newQuickContainer(title: String?, withFirstChat: Boolean): Project? {
        val usedSlugs = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
        val identity = generateQuickChatIdentity(usedSlugs)
        val named = title?.let { quickProjectName(it) }?.takeIf { it.isNotBlank() }
        val slug = identity.slug // RV_UXB1 M3: never derived from the message
        val project = Project(
            name = named ?: identity.displayName,
            description = "Quick project workspace",
            language = str(R.string.vm_language_general),
            slug = slug,
            kind = ProjectKind.QUICK_PROJECT,
        )
        val filesDir = getApplication<Application>().filesDir
        val workspace = File(filesDir, "workspaces/${project.id}").also { it.mkdirs() }
        val chats = if (withFirstChat) listOf(ProjectChat(title = str(R.string.vm_new_chat))) else emptyList()
        return project.takeIf { saveNewProject(it, chats, workspace) }
    }

    /** S2: « Dossier » in the project sheet — copies the picked folder into a private workspace, then opens it. */
    fun importFolderProject(treeUri: Uri, requestedName: String, prepare: ((Project) -> Project)? = null) {
        if (_state.value.projectImporting || _state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update { it.copy(projectImporting = true, projectImportMessage = str(R.string.projsheet_copying)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val root = com.jarves.mh.ui.projects.DocumentTreeNode.root(app.contentResolver, treeUri)
                    val projectId = java.util.UUID.randomUUID().toString()
                    val destination = File(app.filesDir, "workspaces/$projectId")
                    try {
                        com.jarves.mh.ui.projects.FolderImport.copyTree(root, destination)
                        val displayName = requestedName.trim().ifBlank { root.name }.ifBlank { str(R.string.projsheet_source_folder) }
                        val baseSlug = projectSlug(displayName)
                        val usedSlugs = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
                        val slug = generateSequence(1) { it + 1 }.map { n -> if (n == 1) baseSlug else "$baseSlug-$n" }.first { it !in usedSlugs }
                        val preliminary = Project(id = projectId, name = displayName, description = "Imported project workspace", language = str(R.string.vm_language_general), slug = slug)
                        val nestedRoot = vm.detectNestedProjectRoot(preliminary)
                        val metadata = detectImportedProjectMetadata(nestedRoot?.let { File(destination, it) } ?: destination)
                        preliminary.copy(description = metadata.first, language = metadata.second, rootPath = nestedRoot.orEmpty())
                    } catch (error: Throwable) {
                        destination.deleteRecursively()
                        throw error
                    }
                }
            }
            result.onSuccess { copied ->
                val project = prepare?.invoke(copied) ?: copied
                val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
                // r7 S1: refused out loud on a full disk; the copy (a fresh folder) goes with it.
                val saved = saveNewProject(project, listOf(firstChat), File(getApplication<Application>().filesDir, "workspaces/${copied.id}"))
                _state.update { current ->
                    current.copy(
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = if (saved) str(R.string.projsheet_folder_imported, project.name) else str(R.string.rob_storage_full_new_project),
                    )
                }
                if (saved) vm.openProject(project)
            }.onFailure { error ->
                val reason = (error as? com.jarves.mh.ui.projects.FolderImportException)?.reason
                val text = when (reason) {
                    com.jarves.mh.ui.projects.FolderImportException.Reason.EMPTY -> str(R.string.projsheet_folder_empty)
                    com.jarves.mh.ui.projects.FolderImportException.Reason.TOO_DEEP ->
                        str(R.string.projsheet_folder_too_deep, com.jarves.mh.ui.projects.FolderImport.MAX_DEPTH)
                    com.jarves.mh.ui.projects.FolderImportException.Reason.TOO_LARGE ->
                        str(R.string.projsheet_folder_too_large, formatFileSize(com.jarves.mh.ui.projects.FolderImport.MAX_BYTES))
                    else -> str(R.string.projsheet_folder_failed, error.message?.take(180).orEmpty())
                }
                _state.update { it.copy(projectImporting = false, projectImportMessage = null, toastMessage = text) }
            }
        }
    }

    fun importZipProject(uri: Uri, prepare: ((Project) -> Project)? = null) {
        if (_state.value.projectImporting || _state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update { it.copy(projectImporting = true, projectImportMessage = str(R.string.vm_reading_archive)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { extractImportedProject(uri) } }
            result.onSuccess { imported ->
                val project = prepare?.invoke(imported.project) ?: imported.project
                val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
                // r7 S1: refused out loud on a full disk; the extracted folder (fresh) goes with it.
                val saved = saveNewProject(project, listOf(firstChat), File(getApplication<Application>().filesDir, "workspaces/${imported.project.id}"))
                _state.update { current ->
                    current.copy(
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = if (saved) str(R.string.vm_project_imported, project.name) else str(R.string.rob_storage_full_new_project),
                    )
                }
                if (!saved) return@onSuccess
                vm.openProject(project)
                vm.activeSession?.update { it.copy(pendingAttachments = listOf(imported.sourceAttachment)) }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = str(R.string.vm_import_failed, error.message?.take(180) ?: str(R.string.vm_invalid_zip)),
                    )
                }
            }
        }
    }

    private fun extractImportedProject(uri: Uri): ImportedZipProject {
        val app = getApplication<Application>()
        val resolver = app.contentResolver
        var archiveName = "Imported project.zip"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { index ->
                    archiveName = cursor.getString(index) ?: archiveName
                }
            }
        }
        val identity = generateQuickChatIdentity(_state.value.projects.mapTo(mutableSetOf()) { it.slug })
        val projectId = UUID.randomUUID().toString()
        val destination = File(app.filesDir, "workspaces/$projectId")
        destination.mkdirs()
        val destinationPath = destination.canonicalFile.toPath()
        val availableLimit = (destination.usableSpace * 8L / 10L).coerceAtMost(MAX_IMPORTED_PROJECT_BYTES)
        var extractedBytes = 0L
        var entries = 0
        try {
            val source = resolver.openInputStream(uri) ?: error(str(R.string.vm_zip_open_failed))
            source.buffered().use { input ->
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        entries++
                        require(entries <= MAX_IMPORTED_ZIP_ENTRIES) { str(R.string.vm_zip_too_many_files) }
                        val entryName = entry.name.replace('\\', '/').trimStart('/')
                        require(entryName.isNotBlank() && '\u0000' !in entryName) { str(R.string.vm_zip_invalid_path) }
                        if (entryName.startsWith("__MACOSX/") || entryName.endsWith("/.DS_Store") || entryName == ".DS_Store") {
                            zip.closeEntry()
                            continue
                        }
                        val target = File(destination, entryName).canonicalFile
                        require(target.toPath().startsWith(destinationPath)) { str(R.string.vm_zip_unsafe_path) }
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            target.outputStream().buffered().use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    extractedBytes += count
                                    require(extractedBytes <= availableLimit) { str(R.string.vm_zip_too_large) }
                                    output.write(buffer, 0, count)
                                }
                            }
                            if (entry.time > 0) target.setLastModified(entry.time)
                        }
                        zip.closeEntry()
                    }
                }
            }
            require(entries > 0 && destination.walkTopDown().any { it.isFile }) { str(R.string.vm_zip_no_files) }
            val preliminary = Project(
                id = projectId,
                name = identity.displayName,
                description = "Imported project workspace",
                language = str(R.string.vm_language_general),
                slug = identity.slug,
                kind = ProjectKind.QUICK_PROJECT,
            )
            val nestedRoot = vm.detectNestedProjectRoot(preliminary)
            val projectRoot = nestedRoot?.let { File(destination, it) } ?: destination
            val metadata = detectImportedProjectMetadata(projectRoot)
            val safeArchiveName = vm.sanitizeAttachmentName(archiveName).let { name ->
                if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip"
            }
            val archiveFolder = File(projectRoot, ".pocketdev/imports").apply { mkdirs() }
            val archivedSource = File(archiveFolder, safeArchiveName)
            var sourceBytes = 0L
            resolver.openInputStream(uri)?.buffered()?.use { input ->
                archivedSource.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        sourceBytes += count
                        require(extractedBytes + sourceBytes <= availableLimit) { str(R.string.vm_import_too_large) }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error(str(R.string.vm_zip_preserve_failed))
            val project = preliminary.copy(
                description = metadata.first,
                language = metadata.second,
                rootPath = nestedRoot.orEmpty(),
            )
            return ImportedZipProject(
                project = project,
                sourceAttachment = ChatAttachment(
                    displayName = archiveName.take(120),
                    relativePath = archivedSource.relativeTo(projectRoot).invariantSeparatorsPath,
                    mimeType = "application/zip",
                    sizeBytes = sourceBytes,
                ),
            )
        } catch (error: Throwable) {
            destination.deleteRecursively()
            throw error
        }
    }

    internal fun detectImportedProjectMetadata(root: File): Pair<String, String> {
        val names = root.walkTopDown().maxDepth(3).filter(File::isFile).map { it.name.lowercase() }.toSet()
        return when {
            names.any { it == "settings.gradle.kts" || it == "build.gradle.kts" } -> "Imported Gradle project" to "Kotlin"
            names.any { it == "settings.gradle" || it == "build.gradle" } -> "Imported Gradle project" to "Java"
            "package.json" in names && names.any { it == "tsconfig.json" || it.endsWith(".ts") || it.endsWith(".tsx") } -> "Imported web project" to "TypeScript"
            "package.json" in names -> "Imported web project" to "JavaScript"
            names.any { it == "pyproject.toml" || it == "requirements.txt" || it.endsWith(".py") } -> "Imported Python project" to "Python"
            names.any { it == "cargo.toml" || it.endsWith(".rs") } -> "Imported Rust project" to "Rust"
            names.any { it == "go.mod" || it.endsWith(".go") } -> "Imported Go project" to "Go"
            else -> "Imported ZIP project" to str(R.string.vm_language_general)
        }
    }

    fun exportActiveProject(uri: Uri, selection: ExportSelection) {
        val current = _state.value
        val project = current.activeProject ?: return
        if (current.agentBusy || current.projectTerminalRunning || current.androidBuildRunning ||
            current.projectExportRunning || current.openedFile?.saving == true
        ) {
            _state.update { it.copy(toastMessage = str(R.string.export_busy)) }
            return
        }
        _state.update { it.copy(projectExportRunning = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val root = vm.projectWorkspaceRoot(project)
                    val rootPath = root.canonicalFile.toPath()
                    val output = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: error(str(R.string.vm_export_location_failed))
                    output.buffered().use { stream ->
                        ZipOutputStream(stream).use { zip ->
                            zip.putNextEntry(ZipEntry("${project.slug}/"))
                            zip.closeEntry()
                            root.walkTopDown()
                                .onEnter { directory ->
                                    if (directory == root) {
                                        true
                                    } else {
                                        val relative = directory.relativeTo(root).invariantSeparatorsPath
                                        selection.canContainIncluded(relative) &&
                                            !vm.files.isClaudeRuntimeMetadata(relative) &&
                                            !Files.isSymbolicLink(directory.toPath()) &&
                                            runCatching { directory.canonicalFile.toPath().startsWith(rootPath) }.getOrDefault(false)
                                    }
                                }
                                .drop(1)
                                .filter { file ->
                                    !Files.isSymbolicLink(file.toPath()) &&
                                        runCatching { file.canonicalFile.toPath().startsWith(rootPath) }.getOrDefault(false) &&
                                        !vm.files.isClaudeRuntimeMetadata(file.relativeTo(root).invariantSeparatorsPath) &&
                                        if (file.isDirectory) {
                                            selection.canContainIncluded(file.relativeTo(root).invariantSeparatorsPath)
                                        } else {
                                            selection.includes(file.relativeTo(root).invariantSeparatorsPath)
                                        }
                                }
                                .forEach { file ->
                                    val relative = file.relativeTo(root).invariantSeparatorsPath
                                    val entryName = "${project.slug}/$relative" + if (file.isDirectory) "/" else ""
                                    zip.putNextEntry(ZipEntry(entryName).apply { time = file.lastModified() })
                                    if (file.isFile) file.inputStream().buffered().use { it.copyTo(zip) }
                                    zip.closeEntry()
                                }
                        }
                    }
                }
            }
            _state.update {
                it.copy(
                    projectExportRunning = false,
                    projectExportSucceededAtMillis = result.getOrNull()?.let { System.currentTimeMillis() },
                    toastMessage = result.fold(
                        onSuccess = { str(R.string.export_success, "${project.slug}.zip") },
                        onFailure = { error -> str(R.string.export_failed, error.message ?: str(R.string.unknown_error)) },
                    ),
                )
            }
        }
    }
}

/**
 * UX-B S1: a free chat's container is named after its first message — first line, spaces collapsed, at most 40
 * characters cut at a word, with « … » when cut. RV_UXB1 SHOULD: 40 user-perceived characters (grapheme clusters), so an
 * emoji or an accent is never split.
 */
internal fun quickProjectName(brief: String): String {
    val line = brief.trim().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().replace(Regex("\\s+"), " ").trim()
    val graphemes = java.text.BreakIterator.getCharacterInstance().apply { setText(line) }
    var end = 0
    repeat(40) {
        val next = graphemes.next()
        if (next == java.text.BreakIterator.DONE) return line
        end = next
    }
    if (graphemes.next() == java.text.BreakIterator.DONE) return line
    val cut = line.substring(0, end)
    val atWord = cut.substringBeforeLast(' ', cut).trimEnd(' ', ',', ';', ':', '.', '-')
    return (atWord.ifBlank { cut }) + "…"
}
