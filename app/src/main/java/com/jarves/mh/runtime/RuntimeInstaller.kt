package com.jarves.mh.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.system.Os
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import com.jarves.mh.ui.localizedLabel
import com.jarves.mh.ui.localizedTitle
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext
import com.jarves.mh.model.DevStack
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.json.JSONObject

data class InstalledRuntime(
    val proot: File,
    val rootfs: File,
)

data class RuntimeInstallProgress(
    val message: String,
    val fraction: Float,
    val downloadedBytes: Long? = null,
    val totalBytes: Long? = null,
    val terminalLine: String? = null,
    val indeterminate: Boolean = false,
    val event: RuntimeInstallEvent = RuntimeInstallEvent.STAGE,
)

data class AgentUpdateInfo(
    val installedVersion: String,
    val latestVersion: String,
)

internal fun isSupportedDshVersion(version: String): Boolean =
    version == RuntimeInstaller.DSH_VERSION

enum class RuntimeInstallEvent { STAGE, COMMAND, OUTPUT, DOWNLOAD, COMMAND_COMPLETED, COMPLETED }

/** An HTTP answer that ends a download attempt; 5xx, 408 and 429 are worth another try. */
internal class DownloadHttpException(message: String, val retryable: Boolean) : java.io.IOException(message)

private data class RuntimeBundle(
    val label: String,
    val fileName: String,
    val sha256: String,
    val compressedBytes: Long,
    /** Where the bundle is downloaded from; null = the upstream runtime release. */
    val baseUrl: String? = null,
    /**
     * Bytes the unpacked tree takes (G9 storage check). FIX128 (RV-ARCHH SHOULD-2): required for every bundle, so a
     * stack overlay is checked for what it unpacks too, not only its download; measured on the pinned archives
     * (2026-10-21: tar stream size or file sizes rounded to 4 KiB blocks, the larger).
     */
    val uncompressedBytes: Long,
) {
    init {
        require(uncompressedBytes > compressedBytes) { "$fileName: uncompressedBytes must state the unpacked size" }
    }
}

/** The Linux base on disk and whether the opt-in move to [LinuxBase.CURRENT] can be offered. */
data class LinuxBaseStatus(
    val installed: LinuxBase?,
    val upgradeAvailable: Boolean,
    val downloadBytes: Long,
)

/** A finished base upgrade: the stacks installed again on the new base, and those that failed there. */
data class LinuxUpgradeOutcome(
    val from: LinuxBase,
    val to: LinuxBase,
    val reinstalledStacks: List<DevStack>,
    val failedStacks: List<DevStack>,
)

/** Not enough free storage to keep both roots during the swap; nothing was changed. */
class LinuxUpgradeNoSpace(val neededBytes: Long, val freeBytes: Long) :
    IllegalStateException("Not enough free storage for the Linux upgrade")

/** The new root failed its health check; the previous root is back in place, unchanged. */
class LinuxUpgradeRolledBack(val reason: String) : IllegalStateException("Linux upgrade rolled back: $reason")

class RuntimeInstaller(private val context: Context) {
    private val runtimeDir = File(context.filesDir, "runtime")
    private val rootfs = File(runtimeDir, "ubuntu")
    private val downloads = File(context.cacheDir, "runtime-downloads")
    private val coreReadyMarker = File(rootfs, ".pocket-runtime-ready")
    private val claudeMarker = File(rootfs, ".pocket-claude-version")
    // Read only for migration from Core bundles that embedded Claude Code.
    private val bundledClaudeMarker = File(rootfs, ".pocket-bundled-claude-version")
    private val rootfsMarker = File(rootfs, ".pocket-rootfs-version")
    private val languageToolsMarker = File(rootfs, ".pocket-language-tools-version")
    private val coreToolsMarker = File(rootfs, ".pocket-core-tools-version")
    private val systemUpgradeMarker = File(rootfs, ".pocket-system-upgrade-version")
    private val devStacksFile = File(rootfs, ".pocket-dev-stacks.json")
    private val dshMarker = File(rootfs, ".pocket-dsh-version")
    private val agyMarker = File(rootfs, ".pocket-agy-version")
    private val agyFingerprintMarker = File(rootfs, AgyPin.FINGERPRINT_MARKER)
    private val agyChoiceMarker = File(rootfs, AgyPin.CHOICE_MARKER)
    private val agyPreviousMarker = File(rootfs, AgyPin.PREVIOUS_MARKER)
    private val openCodeMarker = File(rootfs, ".pocket-opencode-version")
    private val githubCliMarker = File(rootfs, ".pocket-github-cli-version")
    private val dshAndroidCompatibilityMarker = File(rootfs, ".pocket-dsh-android-compat-version")
    private val macosMetadataRepairMarker = File(rootfs, ".pocket-macos-metadata-repair")
    private val guestLinksHealedMarker = File(rootfs, ".pocket-guest-links-healed")

    /** Resolves a user-visible installer label in the language picked inside the app. */
    private fun str(@androidx.annotation.StringRes id: Int, vararg args: Any): String =
        AppStrings.get(context, id, *args)

    /**
     * G9: throws [InstallNoSpace] (in the user's language) when the phone lacks room for a bundle of this size, before
     * a byte of it is downloaded or unpacked. A partial download already on disk counts as written.
     */
    internal fun requireSpaceForBundle(fileName: String, compressedBytes: Long, uncompressedBytes: Long) {
        val already = listOf(File(downloads, fileName), File(downloads, "$fileName.part")).sumOf { if (it.isFile) it.length() else 0L }
        val needed = DiskSpace.neededForBundle(compressedBytes, uncompressedBytes, already)
        val free = DiskSpace.freeBytes(context.filesDir)
        if (free < needed) {
            throw InstallNoSpace(needed, free, str(R.string.rt_install_no_space, DiskSpace.megabytes(needed), DiskSpace.megabytes(free)))
        }
    }

    private fun requireSpaceFor(bundle: RuntimeBundle) =
        requireSpaceForBundle(bundle.fileName, bundle.compressedBytes, bundle.uncompressedBytes)

    /** S2: bytes of interrupted downloads kept as .part files; the next attempt resumes them with a Range request. */
    fun pendingDownloadBytes(): Long =
        downloads.listFiles { file -> file.isFile && file.name.endsWith(".part") && !isNonRootfsDownload(file.name) }?.sumOf { it.length() } ?: 0L

    /**
     * PB2-13 (RV-S2 S3): « Reprendre » is about the Linux runtime itself. Leftovers of the engines' own downloads (OpenCode,
     * Claude Code, Antigravity, gh, composer) and of the optional stack bundles do not count as a runtime download to resume.
     */
    private fun isNonRootfsDownload(name: String): Boolean = NON_ROOTFS_DOWNLOAD_PREFIXES.any { name.startsWith(it) }

    fun isInstalled(): Boolean {
        val proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so")
        val rootfsLayoutReady = ensureRootfsCompatibilityLinks()
        // Devices set up before staged toolchains keep working through the legacy marker;
        // fresh installs require the new core-tools marker instead.
        val legacyLanguageTools = languageToolsMarker.readTextOrNull() == LANGUAGE_TOOLS_VERSION
        val coreToolsReady = GuestPaths.exists(rootfs, "usr/bin/git") && isSupportedCoreToolsVersion()
        val ready = rootfsLayoutReady &&
            proot.canExecute() &&
            GuestPaths.exists(rootfs, "usr/bin/bash") &&
            installedBase() != null &&
            GuestPaths.exists(rootfs, "usr/local/bin/node") &&
            (legacyLanguageTools || coreToolsReady) &&
            coreReadyMarker.exists()
        // The one-shot metadata walk visits the whole rootfs (tens of thousands of files): it
        // runs from initializeExisting() on a background thread, never from this cheap check
        // that UI code calls on the main thread (ANR on low-end phones once this turns true).
        return ready
    }

    /**
     * One-shot cleanup for devices that already extracted a tarball built on
     * macOS without the `--no-mac-metadata` flag. Such bundles contain
     * `._filename` AppleDouble metadata files that crash Python 3.8 when it
     * reads every `.pth` file in site-packages. After the first successful
     * cleanup we write a marker so we never walk the entire rootfs again.
     */
    private fun repairLegacyMacosMetadata() {
        if (macosMetadataRepairMarker.isFile) return
        if (!rootfs.isDirectory) return
        stripMacosMetadataArtifacts(rootfs)
        macosMetadataRepairMarker.parentFile?.mkdirs()
        macosMetadataRepairMarker.writeText("1")
    }

    /**
     * F4 « Réinitialiser Linux »: wipes this install's Ubuntu root. The projects (filesDir/workspaces) are outside it and
     * kept; the normal install then puts a fresh root back.
     */
    fun linuxReset(stopProcesses: () -> Int): LinuxReset =
        LinuxReset(runtimeDir, rootfs, listOf(File(context.filesDir, "workspaces")), stopProcesses)

    /** Where the Ubuntu root lives, installed or not (4.6: the one-time sweep of beta 4.5's Salons files reads it). */
    fun rootfsDir(): File = rootfs

    /** Returns the already verified runtime without performing network or update checks. */
    fun installedRuntime(): InstalledRuntime {
        check(isInstalled()) { str(R.string.rt_install_incomplete) }
        return InstalledRuntime(
            proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so"),
            rootfs = rootfs,
        )
    }

    /** Removes only scaffolding written automatically by earlier PocketDev alpha builds. */
    fun cleanupLegacyWorkspaceScaffolding() {
        val workspaces = File(context.filesDir, "workspaces")
        workspaces.listFiles { file -> file.isDirectory }.orEmpty().forEach { workspace ->
            File(workspace, "README.md").deleteIfExact(LEGACY_README)
            File(workspace, "index.html").deleteIfExact(LEGACY_INDEX)

            listOf(
                File(workspace, ".claude/settings.json"),
                File(workspace, ".claude.json"),
            ).forEach { settings ->
                if (settings.isFile && settings.readTextOrNull()?.contains("/opt/pocket/permission-hook.sh") == true) {
                    settings.delete()
                }
            }
            File(workspace, ".claude").takeIf { it.isDirectory && it.list().isNullOrEmpty() }?.delete()
        }
    }

    private fun File.deleteIfExact(expected: String) {
        if (isFile && runCatching { readText() }.getOrNull() == expected) delete()
    }

    suspend fun ensureInstalled(
        selectedStacks: Set<DevStack> = emptySet(),
        agent: com.jarves.mh.model.AgentKind = com.jarves.mh.model.AgentKind.CLAUDE_CODE,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ): InstalledRuntime {
        require(
            supportsArm64Runtime(
                android.os.Build.SUPPORTED_ABIS,
                System.getProperty("os.arch"),
            ),
        ) { str(R.string.rt_install_unsupported_arch) }
        val proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so")
        require(proot.canExecute()) { "The embedded PRoot launcher is unavailable" }

        val staging = File(runtimeDir, "ubuntu.installing")
        val repairBackup = File(runtimeDir, "ubuntu.repair-backup")
        val upgradePending = File(runtimeDir, UPGRADE_PENDING_MARK)
        healExistingGuestLinksOnce()
        try {
            RootfsRepair.reconcileInterruptedSwap(
                rootfs = rootfs,
                staging = staging,
                backup = repairBackup,
                validate = ::isValidCoreRootfs,
                carry = RootfsCarryOver::paths,
                // Minor 5: an upgrade cut short by a kill is health-checked like an uninterrupted one.
                healthCheck = if (upgradePending.exists()) ({ kotlinx.coroutines.runBlocking { linuxHealthProblem(proot) } }) else null,
            )
        } catch (rolledBack: RootfsRepair.HealthCheckFailed) {
            // The old Linux is back in place and keeps working; the upgrade will be offered again.
            AgentDiagnostics.log(context, "linux", "interrupted upgrade failed its health check, rolled back: ${rolledBack.message}")
        } finally {
            if (!repairBackup.exists()) upgradePending.delete()
        }
        val layoutBroken = rootfs.isDirectory && !ensureRootfsCompatibilityLinks()
        val plan = LinuxBasePlanner.plan(
            rootfsExists = rootfs.isDirectory,
            layoutIntact = !layoutBroken,
            bashPresent = GuestPaths.exists(rootfs, "usr/bin/bash"),
            rootfsMarker = rootfsMarker.readTextOrNull(),
            freshBase = freshInstallBase,
        )
        if (plan !is RootfsPlan.Keep) {
            val base = when (plan) {
                is RootfsPlan.FreshInstall -> plan.base
                is RootfsPlan.Rebuild -> plan.base
                is RootfsPlan.Keep -> plan.base
            }
            onProgress(RuntimeInstallProgress(str(R.string.rt_install_preparing_runtime), 0.03f))
            requireSpaceFor(coreBundle(base))
            val archive = obtainRuntimeBundle(
                coreBundle(base),
                preferEmbedded = BuildConfig.OFFLINE_RUNTIME_BUNDLES,
                from = 0.03f,
                to = 0.25f,
                onProgress,
            )
            onProgress(RuntimeInstallProgress(str(R.string.rt_install_unpacking_core), 0.28f))
            RootfsRepair.deleteTree(staging)
            staging.mkdirs()
            extractZstdTar(archive, staging)
            stripMacosMetadataArtifacts(staging)
            RootfsRepair.swap(
                rootfs = rootfs,
                staging = staging,
                backup = repairBackup,
                validate = ::isValidCoreRootfs,
                carry = RootfsCarryOver::paths,
                healthCheck = { null },
            )
            writeResolver()
            if (archive.parentFile == downloads) archive.delete()
        }

        check(ensureRootfsCompatibilityLinks()) { "Core runtime has an invalid Linux filesystem layout" }

        migrateLegacyClaudeMarker()
        ensureSettingsAndHooks()

        // Node.js and Git are always available in the Core runtime. Python,
        // C/C++, PHP, and Android remain opt-in stacks during onboarding.
        val coreNeeded = !GuestPaths.exists(rootfs, "usr/bin/git") || !isSupportedCoreToolsVersion()
        if (coreNeeded) {
            installNodeIfNeeded(proot, 0.58f, 0.66f, onProgress)
        }
        val base = installedBase()
        if (LinuxBasePlanner.maintenanceNeeded(base, systemUpgradeMarker.readTextOrNull())) {
            runSystemMaintenance(proot, onProgress)
            systemUpgradeMarker.writeText((base ?: freshInstallBase).systemUpgradeVersion)
        }
        if (coreNeeded) {
            aptInstall(
                proot,
                listOf("git", "ca-certificates"),
                str(R.string.rt_install_git_base_tools),
                0.70f,
                onProgress,
            )
            writeResolver()
            verifyGuest(proot, "git --version", str(R.string.rt_install_verify_failed, "Git"))
            coreToolsMarker.writeText(coreToolsVersionFor(installedBase()))
        }

        val missingStacks = selectedStacks.filterNot(::isStackInstalled)
        missingStacks.forEachIndexed { index, stack ->
            val slice = 0.26f / maxOf(1, missingStacks.size)
            val from = 0.72f + index * slice
            applyStack(proot, stack, from, from + slice, onProgress)
        }

        when (agent) {
            com.jarves.mh.model.AgentKind.CLAUDE_CODE -> ensureClaudeInstalled(proot, 0.985f, onProgress)
            com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS -> ensureDshInstalled(proot, 0.985f, onProgress)
            com.jarves.mh.model.AgentKind.ANTIGRAVITY -> ensureAgyInstalled(proot, 0.985f, onProgress)
            com.jarves.mh.model.AgentKind.CURSOR, com.jarves.mh.model.AgentKind.COPILOT, com.jarves.mh.model.AgentKind.HERMES_AGENT, com.jarves.mh.model.AgentKind.OPENCLAW, com.jarves.mh.model.AgentKind.GEMINI_CLI, com.jarves.mh.model.AgentKind.CODEX -> ensureAcpInstalled(proot, agent, 0.985f, onProgress)
            // The native engine is part of the app: the Linux core installed above is all it needs.
            com.jarves.mh.model.AgentKind.OUTLAW -> Unit
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_setup_complete), 1f))
        return InstalledRuntime(proot, rootfs)
    }

    /** What Settings/Agent show about the Linux base (0.4 L6). */
    fun linuxBaseStatus(): LinuxBaseStatus = LinuxBaseStatus(
        installed = installedBase(),
        upgradeAvailable = LinuxBasePlanner.upgradeAvailable(
            installed = isInstalled(),
            rootfsMarker = rootfsMarker.readTextOrNull(),
            canDownload = !BuildConfig.OFFLINE_RUNTIME_BUNDLES,
        ),
        downloadBytes = coreBundle(LinuxBase.CURRENT).compressedBytes,
    )

    /**
     * Opt-in move of an existing install to [LinuxBase.CURRENT]: download our core bundle (sha256, resumable),
     * unpack it next to the old root, swap it in carrying the Linux home (agy login, agy/OpenCode/gh), /opt
     * (JDK, Gradle), Claude/DSH and global npm tools, then health-check it (bash, git + node, agy --version).
     * Any failure before the health check passes puts the old root back untouched ([RootfsRepair.swap]).
     * Afterwards the apt/overlay stacks that lived in the old system tree (Python, C/C++, PHP) are installed
     * again for the new base; one that fails there is reported, not rolled back (the base itself is healthy).
     * The caller makes sure no agent turn, terminal or build is running.
     */
    suspend fun upgradeLinuxBase(onProgress: suspend (RuntimeInstallProgress) -> Unit): LinuxUpgradeOutcome {
        val target = LinuxBase.CURRENT
        val from = installedBase()
        check(isInstalled() && from != null && from != target && !BuildConfig.OFFLINE_RUNTIME_BUNDLES) {
            "No Linux upgrade is available"
        }
        val proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so")
        require(proot.canExecute()) { "The embedded PRoot launcher is unavailable" }
        val bundle = coreBundle(target)
        val alreadyDownloaded = listOf(File(downloads, bundle.fileName), File(downloads, "${bundle.fileName}.part"))
            .sumOf { if (it.isFile) it.length() else 0L }
        val needed = LinuxBasePlanner.requiredFreeBytes(bundle.compressedBytes, bundle.uncompressedBytes) - alreadyDownloaded
        val free = runCatching { android.os.StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (free < needed) throw LinuxUpgradeNoSpace(neededBytes = needed, freeBytes = free)

        val previousStacks = readDevStackState().filterValues { it }.keys
        val staging = File(runtimeDir, "ubuntu.installing")
        val backup = File(runtimeDir, "ubuntu.repair-backup")
        check(!backup.exists()) { "A previous Linux environment repair is still pending" }

        val archive = obtainRuntimeBundle(bundle, preferEmbedded = false, from = 0.02f, to = 0.45f, onProgress)
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_unpacking_core), 0.48f, indeterminate = true))
        RootfsRepair.deleteTree(staging)
        staging.mkdirs()
        try {
            extractZstdTar(archive, staging)
            stripMacosMetadataArtifacts(staging)
        } catch (error: Throwable) {
            RootfsRepair.deleteTree(staging)
            throw error
        }
        onProgress(RuntimeInstallProgress(str(R.string.l04_linux_upgrade_switching), 0.62f, indeterminate = true))
        val upgradePending = File(runtimeDir, UPGRADE_PENDING_MARK).apply { writeText(target.name) }
        try {
            RootfsRepair.swap(
                rootfs = rootfs,
                staging = staging,
                backup = backup,
                validate = ::isValidCoreRootfs,
                carry = RootfsCarryOver::paths,
                healthCheck = { kotlinx.coroutines.runBlocking { linuxHealthProblem(proot) } },
            )
        } catch (failed: RootfsRepair.HealthCheckFailed) {
            writeResolver()
            throw LinuxUpgradeRolledBack(failed.message.orEmpty())
        } finally {
            upgradePending.delete()
        }
        if (archive.parentFile == downloads) archive.delete()
        writeResolver()
        ensureSettingsAndHooks()

        // The new root ships its own stack state (WEB only); Android lives in the carried home and /opt.
        writeDevStackState(
            readDevStackState().apply {
                put(DevStack.WEB.name, true)
                if (DevStack.ANDROID.name in previousStacks) put(DevStack.ANDROID.name, true)
            },
        )
        val reapply = LinuxBasePlanner.stacksToReapply(previousStacks).mapNotNull { name ->
            DevStack.entries.firstOrNull { it.name == name }
        }
        val failedStacks = mutableListOf<DevStack>()
        reapply.forEachIndexed { index, stack ->
            val slice = 0.3f / reapply.size
            val start = 0.68f + index * slice
            runCatching { applyStack(proot, stack, start, start + slice, onProgress) }
                .onFailure { failedStacks += stack }
            if (!isStackInstalled(stack) && stack !in failedStacks) failedStacks += stack
            // Minor 6: a re-installed stack must actually run on the new base.
            stackSmokeCommand(stack)?.let { command ->
                if (stack !in failedStacks && runCatching { verifyGuest(proot, command, "bash -lc '$command' failed") }.isFailure) failedStacks += stack
            }
        }
        onProgress(RuntimeInstallProgress(str(R.string.l04_linux_upgrade_done, target.displayName), 1f))
        return LinuxUpgradeOutcome(from = from, to = target, reinstalledStacks = reapply - failedStacks.toSet(), failedStacks = failedStacks)
    }

    private fun stackSmokeCommand(stack: DevStack): String? = LinuxHealthChecks.stackSmoke(stack.name)

    /**
     * Null when the active root runs bash, git, node and, when installed, agy (with its sign-in still readable)
     * and OpenCode; else the failing check. Minor 6.
     */
    private suspend fun linuxHealthProblem(proot: File): String? {
        val checks = LinuxHealthChecks.commands(
            agyInstalled = GuestPaths.canExecute(rootfs, AGY_GUEST_PATH),
            agySignedIn = GuestPaths.exists(rootfs, AGY_TOKEN_GUEST_PATH),
            openCodeInstalled = GuestPaths.canExecute(rootfs, OPENCODE_GUEST_PATH),
        )
        checks.forEach { command ->
            val problem = runCatching { verifyGuest(proot, command, "bash -lc '$command' failed") }.exceptionOrNull()
            if (problem != null) return problem.message ?: command
        }
        return null
    }

    /**
     * Installs one coding agent on demand. Safe to call again: an already-installed
     * agent returns immediately without network access. Every coding agent is a
     * separate overlay and is fetched or loaded only when selected.
     */
    suspend fun ensureAgentInstalled(
        agent: com.jarves.mh.model.AgentKind,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        val runtime = installedRuntime()
        when (agent) {
            com.jarves.mh.model.AgentKind.CLAUDE_CODE -> ensureClaudeInstalled(runtime.proot, 0.05f, onProgress)
            com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS -> ensureDshInstalled(runtime.proot, 0.05f, onProgress)
            com.jarves.mh.model.AgentKind.ANTIGRAVITY -> ensureAgyInstalled(runtime.proot, 0.05f, onProgress)
            com.jarves.mh.model.AgentKind.CURSOR, com.jarves.mh.model.AgentKind.COPILOT, com.jarves.mh.model.AgentKind.HERMES_AGENT, com.jarves.mh.model.AgentKind.OPENCLAW, com.jarves.mh.model.AgentKind.GEMINI_CLI, com.jarves.mh.model.AgentKind.CODEX -> ensureAcpInstalled(runtime.proot, agent, 0.05f, onProgress)
            com.jarves.mh.model.AgentKind.OUTLAW -> Unit
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_ready, agent.localizedTitle(context)), 1f))
    }

    fun isAgentInstalled(agent: com.jarves.mh.model.AgentKind): Boolean {
        return when (agent) {
            com.jarves.mh.model.AgentKind.CLAUDE_CODE -> {
                migrateLegacyClaudeMarker()
                isInstalled() && GuestPaths.canExecute(rootfs, CLAUDE_GUEST_PATH) &&
                    !claudeMarker.readTextOrNull().isNullOrBlank()
            }
            com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS -> isInstalled() &&
                // /usr/local/bin/dsh is an absolute guest symlink. File.exists() follows it
                // against Android's host root and therefore reports false outside PRoot.
                GuestPaths.isFile(rootfs, "usr/local/lib/dsh/node_modules/.bin/dsh") &&
                isSupportedDshVersion(dshMarker.readTextOrNull().orEmpty())
            com.jarves.mh.model.AgentKind.ANTIGRAVITY -> isInstalled() &&
                GuestPaths.canExecute(rootfs, AGY_GUEST_PATH) &&
                !agyMarker.readTextOrNull().isNullOrBlank()
            com.jarves.mh.model.AgentKind.CURSOR, com.jarves.mh.model.AgentKind.COPILOT, com.jarves.mh.model.AgentKind.HERMES_AGENT, com.jarves.mh.model.AgentKind.OPENCLAW, com.jarves.mh.model.AgentKind.GEMINI_CLI, com.jarves.mh.model.AgentKind.CODEX -> isInstalled() &&
                com.jarves.mh.runtime.acp.AcpEngines.of(agent)?.let { GuestPaths.canExecute(rootfs, it.binaryGuestPath) } == true
            // Built into the app; ready as soon as the Linux core is (approval broker, shell, git).
            com.jarves.mh.model.AgentKind.OUTLAW -> isInstalled()
        }
    }

    val dshVersion: String get() = dshMarker.readTextOrNull().orEmpty()

    val claudeVersion: String get() {
        migrateLegacyClaudeMarker()
        return claudeMarker.readTextOrNull().orEmpty()
    }

    val agyVersion: String get() = agyMarker.readTextOrNull().orEmpty()

    val githubCliVersion: String get() = githubCliMarker.readTextOrNull().orEmpty()

    fun isGitHubCliInstalled(): Boolean = isInstalled() &&
        GuestPaths.canExecute(rootfs, GITHUB_CLI_GUEST_PATH) &&
        githubCliMarker.readTextOrNull() == GITHUB_CLI_VERSION

    /** Installs GitHub's official ARM64 CLI on demand; it is not bundled in the APK. */
    suspend fun ensureGitHubCliInstalled(onProgress: suspend (RuntimeInstallProgress) -> Unit) {
        if (isGitHubCliInstalled()) return
        check(!BuildConfig.OFFLINE_RUNTIME_BUNDLES) {
            str(R.string.rt_install_github_needs_online)
        }
        writeResolver()
        downloads.mkdirs()
        val downloaded = File(downloads, "gh-$GITHUB_CLI_VERSION-linux-arm64.tar.gz")
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_downloading_github_cli), 0.05f))
        val githubDownloadLabel = str(R.string.rt_install_downloading_version, "GitHub CLI")
        downloadVerified(GITHUB_CLI_RELEASE_URL, downloaded, GITHUB_CLI_RELEASE_SHA256, onStatus = { onProgress(RuntimeInstallProgress(it, 0.05f, indeterminate = true)) }) { bytes, total ->
            val ratio = if (total > 0L) bytes.toFloat() / total else 0f
            onProgress(
                RuntimeInstallProgress(
                    message = githubDownloadLabel,
                    fraction = 0.05f + ratio * 0.75f,
                    downloadedBytes = bytes,
                    totalBytes = total.takeIf { it > 0L },
                    event = RuntimeInstallEvent.DOWNLOAD,
                ),
            )
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_installing_version, "GitHub CLI"), 0.85f, indeterminate = true))
        val destination = File(rootfs, GITHUB_CLI_GUEST_PATH.removePrefix("/"))
        destination.parentFile?.mkdirs()
        var found = false
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(downloaded.inputStream()))).use { archive ->
            var entry = archive.nextEntry
            while (entry != null) {
                if (entry.isFile && entry.name.removePrefix("./").endsWith("/bin/gh")) {
                    val staged = File(destination.parentFile, ".gh-$GITHUB_CLI_VERSION.installing")
                    FileOutputStream(staged).use { archive.copyTo(it) }
                    Os.chmod(staged.absolutePath, 0b111101101)
                    Os.rename(staged.absolutePath, destination.absolutePath)
                    found = true
                    break
                }
                entry = archive.nextEntry
            }
        }
        check(found) { "Official GitHub CLI archive did not contain the expected binary" }
        downloaded.delete()
        verifyGuest(proot = installedRuntime().proot, command = "$GITHUB_CLI_GUEST_PATH --version", failureMessage = str(R.string.rt_install_verify_failed, "GitHub CLI"))
        githubCliMarker.writeText(GITHUB_CLI_VERSION)
        check(isGitHubCliInstalled()) { "GitHub CLI installation is incomplete" }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_ready, "GitHub CLI"), 1f))
    }

    /**
     * Versions recorded after each real agent binary has been installed and verified.
     * This intentionally reports what is present in PRoot, even when a newer app build
     * would subsequently offer an agent update.
     */
    fun installedAgentVersions(): Map<com.jarves.mh.model.AgentKind, String> = buildMap {
        migrateLegacyClaudeMarker()
        claudeMarker.readTextOrNull()
            ?.trim()
            ?.takeIf { isAgentInstalled(com.jarves.mh.model.AgentKind.CLAUDE_CODE) && it.matches(CLAUDE_VERSION_PATTERN) }
            ?.let { put(com.jarves.mh.model.AgentKind.CLAUDE_CODE, it) }

        dshMarker.readTextOrNull()
            ?.trim()
            ?.takeIf { isAgentInstalled(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS) }
            ?.let { put(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS, it) }

        agyMarker.readTextOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() && GuestPaths.canExecute(rootfs, AGY_GUEST_PATH) }
            ?.let { put(com.jarves.mh.model.AgentKind.ANTIGRAVITY, it) }

        // 0.2.1: Codex's installed version is the folder its `current` link names (engine updates switch it).
        com.jarves.mh.runtime.acp.AcpEngineCodex.linkedVersion(rootfs, com.jarves.mh.runtime.acp.AcpEngineCodex.CURRENT)
            ?.takeIf { isAgentInstalled(com.jarves.mh.model.AgentKind.CODEX) }
            ?.let { put(com.jarves.mh.model.AgentKind.CODEX, it) }

        // The native engine ships inside the app: its version is the app's, ready once the Linux core is.
        if (isAgentInstalled(com.jarves.mh.model.AgentKind.OUTLAW)) put(com.jarves.mh.model.AgentKind.OUTLAW, com.jarves.mh.BuildConfig.VERSION_NAME)
    }

    /** Checks each installed agent against its own authoritative release source. */
    suspend fun checkAgentUpdates(): Map<com.jarves.mh.model.AgentKind, AgentUpdateInfo> {
        val installed = installedAgentVersions()
        return buildMap {
            installed[com.jarves.mh.model.AgentKind.CLAUDE_CODE]?.let { current ->
                runCatching {
                    JSONObject(fetchText("https://registry.npmjs.org/@anthropic-ai/claude-code/latest")).getString("version")
                }.getOrNull()?.takeIf { isVersionNewer(it, current) }?.let { latest ->
                    put(com.jarves.mh.model.AgentKind.CLAUDE_CODE, AgentUpdateInfo(current, latest))
                }
            }
            installed[com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS]?.let { current ->
                // DSH needs Android-specific filesystem patches. Only advertise the
                // release validated and bundled with this PocketDev build; npm's
                // latest tag may point at a source layout we cannot safely patch.
                DSH_VERSION.takeIf { isVersionNewer(it, current) }?.let { compatible ->
                    put(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS, AgentUpdateInfo(current, compatible))
                }
            }
            // AGY-FIX: agy is pinned (AgyPin); « Vérifier les mises à jour » offers only a known newer build (0.2.1: after a
            // « Revenir à la version précédente »), never Google's newest.
            installed[com.jarves.mh.model.AgentKind.ANTIGRAVITY]?.let { current ->
                // 0.2.1: Google's newest build when it is newer (read here only: the person's check), else the current pin
                // after a « Revenir ».
                val newest = runCatching { EngineUpdateSources.parseAgyManifest(fetchText(EngineUpdateSources.AGY_MANIFEST_URL)) }.getOrNull()
                val offer = newest?.version?.takeIf { EngineUpdateSources.newer(it, current) } ?: AgyPin.updateOffered(current)
                offer?.let { put(com.jarves.mh.model.AgentKind.ANTIGRAVITY, AgentUpdateInfo(current, it)) }
            }
            // 0.2.1: Codex — npm's newest codex-acp (it carries its matching Codex).
            installed[com.jarves.mh.model.AgentKind.CODEX]?.let { current ->
                runCatching { EngineUpdateSources.parseNpmLatest(fetchText(EngineUpdateSources.CODEX_NPM_LATEST_URL)) }.getOrNull()
                    ?.takeIf { EngineUpdateSources.newer(it, current) }
                    ?.let { put(com.jarves.mh.model.AgentKind.CODEX, AgentUpdateInfo(current, it)) }
            }
        }
    }

    suspend fun updateAgent(
        agent: com.jarves.mh.model.AgentKind,
        expectedVersion: String,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        val runtime = installedRuntime()
        when (agent) {
            com.jarves.mh.model.AgentKind.CLAUDE_CODE -> updateClaude(runtime, expectedVersion, onProgress)
            com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS -> updateDsh(runtime, expectedVersion, onProgress)
            com.jarves.mh.model.AgentKind.ANTIGRAVITY -> updateAgy(runtime, expectedVersion, onProgress)
            // Pinned versions (AcpEngines): an update reinstalls the pinned, checksum-verified release.
            com.jarves.mh.model.AgentKind.CURSOR, com.jarves.mh.model.AgentKind.COPILOT, com.jarves.mh.model.AgentKind.HERMES_AGENT, com.jarves.mh.model.AgentKind.OPENCLAW, com.jarves.mh.model.AgentKind.GEMINI_CLI -> installAcp(runtime.proot, agent, 0.05f, onProgress)
            // 0.2.1: Codex updates to the version the person was shown (npm), in its own folder; the old one stays « previous ».
            com.jarves.mh.model.AgentKind.CODEX -> installAcp(runtime.proot, agent, 0.05f, onProgress, com.jarves.mh.runtime.acp.AcpEngineCodex.installScript(expectedVersion))
            // Updated with the app itself.
            com.jarves.mh.model.AgentKind.OUTLAW -> Unit
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_version_ready, agent.localizedTitle(context)), 1f, event = RuntimeInstallEvent.COMPLETED))
    }

    private suspend fun updateClaude(
        runtime: InstalledRuntime,
        expectedVersion: String,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        val latest = JSONObject(fetchText("https://registry.npmjs.org/@anthropic-ai/claude-code/latest")).getString("version")
        check(latest == expectedVersion) { str(R.string.rt_install_newer_release, "Claude Code") }
        val base = "https://downloads.claude.ai/claude-code-releases/$latest"
        val manifest = JSONObject(fetchText("$base/manifest.json"))
        val checksum = manifest.getJSONObject("platforms").getJSONObject("linux-arm64").getString("checksum")
        val downloaded = File(downloads, "claude-$latest")
        val claudeDownloadLabel = str(R.string.rt_install_downloading_version, "Claude Code")
        downloadVerified("$base/linux-arm64/claude", downloaded, checksum, onStatus = { onProgress(RuntimeInstallProgress(it, 0f, indeterminate = true)) }) { bytes, total ->
            val ratio = if (total > 0L) bytes.toFloat() / total else 0f
            onProgress(RuntimeInstallProgress(claudeDownloadLabel, ratio * 0.9f, bytes, total.takeIf { it > 0L }, event = RuntimeInstallEvent.DOWNLOAD))
        }
        val claude = File(rootfs, CLAUDE_GUEST_PATH.removePrefix("/"))
        claude.parentFile?.mkdirs()
        val staged = File(claude.parentFile, ".claude-$latest.installing")
        downloaded.copyTo(staged, overwrite = true)
        Os.chmod(staged.absolutePath, 0b111101101)
        Os.rename(staged.absolutePath, claude.absolutePath)
        downloaded.delete()
        verifyGuest(runtime.proot, "$CLAUDE_GUEST_PATH --version", str(R.string.rt_install_update_verify_failed, "Claude Code"))
        claudeMarker.writeText(latest)
    }

    private suspend fun updateAgy(
        runtime: InstalledRuntime,
        expectedVersion: String,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        // AGY-FIX: only a known build (AgyPin.BUILDS) or — 0.2.1, on the person's « Mettre à jour » tap — the build Google's
        // manifest offers right now with exactly the version they were shown (its sha512 checked on the download).
        val known = AgyPin.build(expectedVersion)
        val offered = if (known == null) runCatching { EngineUpdateSources.parseAgyManifest(fetchText(EngineUpdateSources.AGY_MANIFEST_URL)) }.getOrNull() else null
        check(AgyPin.updateAllowed(expectedVersion, offered)) { str(R.string.rt_install_newer_release, "Antigravity") }
        val build = known ?: checkNotNull(offered)
        switchAgyBuild(runtime, build, onProgress)
    }

    /** 0.2.1: installs [build], records it as the person's choice and remembers the build it replaced for « Revenir ». */
    private suspend fun switchAgyBuild(runtime: InstalledRuntime, build: AgyPin.Build, onProgress: suspend (RuntimeInstallProgress) -> Unit) {
        val leaving = AgyPin.target(agyChoiceMarker.readTextOrNull()).takeIf { agyMarker.readTextOrNull()?.trim() == it.version }
            ?: AgyPin.build(agyMarker.readTextOrNull())
        installAgyRelease(runtime.proot, AgyRelease.of(build), 0f, 1f, onProgress, updating = true)
        recordAgyChoice(build)
        if (leaving != null && leaving.version != build.version) agyPreviousMarker.writeText(AgyPin.choiceOf(leaving))
    }

    /**
     * 0.2.1 « Revenir à la version précédente »: puts back the build the last update replaced (downloaded again from
     * Google's bucket, sha512 checked) — or, with no record, the proven [AgyPin.PREVIOUS] while the phone runs [AgyPin.CURRENT].
     */
    suspend fun rollbackAgy(onProgress: suspend (RuntimeInstallProgress) -> Unit) {
        val installed = agyMarker.readTextOrNull()?.trim()
        val back = agyPreviousMarker.readTextOrNull()?.let { AgyPin.build(it) ?: AgyPin.fromChoice(it) }
            ?: AgyPin.rollbackOffered(installed)?.let(AgyPin::build)
        checkNotNull(back) { str(R.string.rt_install_newer_release, "Antigravity") }
        switchAgyBuild(installedRuntime(), back, onProgress)
    }

    /** 0.2.1: whether « Revenir à la version précédente » can run for [kind] right now. */
    fun rollbackAvailable(kind: com.jarves.mh.model.AgentKind): Boolean = when (kind) {
        com.jarves.mh.model.AgentKind.ANTIGRAVITY -> {
            val installed = agyMarker.readTextOrNull()?.trim()
            val back = agyPreviousMarker.readTextOrNull()?.let { AgyPin.build(it) ?: AgyPin.fromChoice(it) }
            (back != null && back.version != installed) || AgyPin.rollbackOffered(installed) != null
        }
        com.jarves.mh.model.AgentKind.CODEX ->
            com.jarves.mh.runtime.acp.AcpEngineCodex.linkedVersion(rootfs, com.jarves.mh.runtime.acp.AcpEngineCodex.PREVIOUS) != null
        else -> false
    }

    /** 0.2.1: « Revenir à la version précédente » for Antigravity or Codex. */
    suspend fun rollbackAgent(kind: com.jarves.mh.model.AgentKind, onProgress: suspend (RuntimeInstallProgress) -> Unit) {
        when (kind) {
            com.jarves.mh.model.AgentKind.ANTIGRAVITY -> rollbackAgy(onProgress)
            com.jarves.mh.model.AgentKind.CODEX -> {
                val proot = installedRuntime().proot
                val failure = str(R.string.rt_install_verify_failed, "Codex")
                runGuestCommand(proot = proot, command = com.jarves.mh.runtime.acp.AcpEngineCodex.ROLLBACK, displayCommand = "Codex: previous version",
                    fraction = 0.1f, timeoutMs = ACP_INSTALL_TIMEOUT_MS, onProgress = onProgress, failureMessage = failure)
                verifyGuest(proot, com.jarves.mh.runtime.acp.AcpEngineCodex.CODEX.versionCommand, failure)
            }
            else -> error("no previous version for $kind")
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_version_ready, if (kind == com.jarves.mh.model.AgentKind.CODEX) "Codex" else "Antigravity"), 1f, event = RuntimeInstallEvent.COMPLETED))
    }

    /** 0.2.1: the build the person picked; [AgyPin.CURRENT] clears the record (the default). */
    private fun recordAgyChoice(build: AgyPin.Build) {
        if (build == AgyPin.CURRENT) agyChoiceMarker.delete() else agyChoiceMarker.writeText(AgyPin.choiceOf(build))
    }

    /** 0.2.1: the installed agy version and the two one-gesture offers (update to the current pin, or go back). */
    fun agyVersionOffers(): Triple<String?, String?, String?> {
        val installed = agyMarker.readTextOrNull()?.trim()?.takeIf(String::isNotEmpty)
        return Triple(installed, AgyPin.updateOffered(installed), AgyPin.rollbackOffered(installed))
    }

    /**
     * AGY-FIX: at app start, put agy back on the pinned build when it is another version or its binary
     * changed behind our marker; record the fingerprint of an older install of the pinned version.
     */
    suspend fun enforceAgyPin(onProgress: suspend (RuntimeInstallProgress) -> Unit = {}): AgyPin.Action {
        val binary = File(rootfs, AGY_GUEST_PATH.removePrefix("/"))
        val action = AgyPin.check(
            markerVersion = agyMarker.readTextOrNull(),
            binarySize = binary.takeIf(File::isFile)?.length(),
            binaryModified = binary.takeIf(File::isFile)?.lastModified(),
            recorded = agyFingerprintMarker.readTextOrNull(),
            chosen = agyChoiceMarker.readTextOrNull(),
        )
        when (action) {
            AgyPin.Action.ADOPT -> writeAgyFingerprint()
            AgyPin.Action.REINSTALL -> installAgyRelease(
                installedRuntime().proot,
                AgyRelease.of(AgyPin.target(agyChoiceMarker.readTextOrNull())),
                0f, 1f, onProgress, updating = true,
            )
            AgyPin.Action.OK, AgyPin.Action.NOT_INSTALLED -> Unit
        }
        return action
    }

    private fun writeAgyFingerprint() {
        val binary = File(rootfs, AGY_GUEST_PATH.removePrefix("/"))
        val version = agyMarker.readTextOrNull()?.trim()?.takeIf(String::isNotEmpty) ?: AgyPin.VERSION
        if (binary.isFile) agyFingerprintMarker.writeText(AgyPin.fingerprint(binary.length(), binary.lastModified(), version))
    }

    /** One official Antigravity CLI linux-arm64 release (AGY-FIX: only [PINNED] or another known [AgyPin.BUILDS] entry). */
    private data class AgyRelease(val version: String, val url: String, val sha512: String) {
        companion object {
            val PINNED = AgyRelease(AgyPin.VERSION, AgyPin.URL, AgyPin.SHA512)
            fun of(build: AgyPin.Build) = AgyRelease(build.version, build.url, build.sha512)
        }
    }

    private suspend fun installAgyRelease(
        proot: File,
        release: AgyRelease,
        from: Float,
        to: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
        updating: Boolean,
    ) {
        downloads.mkdirs()
        val latest = release.version
        val downloaded = File(downloads, "antigravity-$latest-linux-arm64.tar.gz")
        val agyDownloadLabel = str(R.string.rt_install_downloading_version, "Antigravity CLI")
        val span = to - from
        downloadVerified(release.url, downloaded, release.sha512, algorithm = "SHA-512", onStatus = { onProgress(RuntimeInstallProgress(it, from, indeterminate = true)) }) { bytes, total ->
            val ratio = if (total > 0L) bytes.toFloat() / total else 0f
            onProgress(RuntimeInstallProgress(agyDownloadLabel, from + ratio * span * 0.9f, bytes, total.takeIf { it > 0L }, event = RuntimeInstallEvent.DOWNLOAD))
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_installing_version, "Antigravity CLI"), from + span * 0.92f, indeterminate = true))
        val destination = File(rootfs, AGY_GUEST_PATH.removePrefix("/"))
        destination.parentFile?.mkdirs()
        var found = false
        val staged = File(destination.parentFile, ".agy-$latest.installing")
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(downloaded.inputStream()))).use { archive ->
            var entry = archive.nextEntry
            while (entry != null) {
                if (entry.isFile && entry.name.removePrefix("./") == "antigravity") {
                    FileOutputStream(staged).use { archive.copyTo(it) }
                    Os.chmod(staged.absolutePath, 0b111101101)
                    found = true
                    break
                }
                entry = archive.nextEntry
            }
        }
        downloaded.delete()
        check(found) { "Antigravity archive is incomplete" }
        // 0.2.1 engine updates: the NEW binary answers `--version` before it replaces anything, so a build that does not
        // start on this phone never takes the place of the one that works.
        try {
            verifyGuest(
                proot,
                "${AGY_GUEST_PATH.substringBeforeLast('/')}/${staged.name} --version",
                str(if (updating) R.string.rt_install_update_verify_failed else R.string.rt_install_verify_failed, "Antigravity CLI"),
            )
        } catch (e: Throwable) {
            staged.delete()
            throw e
        }
        Os.rename(staged.absolutePath, destination.absolutePath)
        agyMarker.writeText(latest)
        writeAgyFingerprint()
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_ready, "Antigravity CLI"), to))
    }


    // ---------------------------------------------------------------------------------------
    // OpenCode (fork): the official linux-arm64 build, served as `opencode web` and shown
    // in the OpenCode workspace tab. Downloaded from GitHub releases, verified with the sha256
    // GitHub publishes for the asset (pinned release as the offline fallback).
    // ---------------------------------------------------------------------------------------

    data class OpenCodeRelease(val version: String, val url: String, val sha256: String)

    fun isOpenCodeInstalled(): Boolean =
        GuestPaths.canExecute(rootfs, OPENCODE_GUEST_PATH) &&
            !openCodeMarker.readTextOrNull().isNullOrBlank()

    val openCodeVersion: String get() = openCodeMarker.readTextOrNull().orEmpty()

    /** Latest official OpenCode release for linux-arm64, or null when GitHub can't be reached. */
    fun latestOpenCodeReleaseOrNull(): OpenCodeRelease? = runCatching {
        val root = JSONObject(fetchText("https://api.github.com/repos/$OPENCODE_REPO/releases/latest"))
        val version = root.getString("tag_name").removePrefix("v").trim()
        require(version.matches(Regex("[0-9]+(\\.[0-9]+){1,3}"))) { "Invalid OpenCode version" }
        val assets = root.getJSONArray("assets")
        var release: OpenCodeRelease? = null
        for (index in 0 until assets.length()) {
            val asset = assets.getJSONObject(index)
            if (asset.optString("name") != OPENCODE_ASSET) continue
            val url = asset.getString("browser_download_url")
            val sha256 = asset.optString("digest").removePrefix("sha256:").lowercase()
            require(url.startsWith("https://github.com/")) { "Unexpected OpenCode download host" }
            require(sha256.matches(Regex("[0-9a-f]{64}"))) { "OpenCode release has no checksum" }
            release = OpenCodeRelease(version, url, sha256)
        }
        checkNotNull(release) { "OpenCode release has no linux-arm64 build" }
    }.getOrNull()

    /** Newer OpenCode version than the installed one, if any. */
    fun openCodeUpdateOrNull(): OpenCodeRelease? {
        if (!isOpenCodeInstalled()) return null
        val latest = latestOpenCodeReleaseOrNull() ?: return null
        return latest.takeIf { isVersionNewer(it.version, openCodeVersion) }
    }

    suspend fun installOpenCode(
        release: OpenCodeRelease? = null,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        val runtime = installedRuntime()
        val target = release
            ?: latestOpenCodeReleaseOrNull()
            ?: OpenCodeRelease(OPENCODE_VERSION, OPENCODE_RELEASE_URL, OPENCODE_RELEASE_SHA256)
        downloads.mkdirs()
        val downloaded = File(downloads, "opencode-${target.version}-linux-arm64.tar.gz")
        val label = str(R.string.rt_install_downloading_version, "OpenCode")
        downloadVerified(target.url, downloaded, target.sha256, onStatus = { onProgress(RuntimeInstallProgress(it, 0f, indeterminate = true)) }) { bytes, total ->
            val ratio = if (total > 0L) bytes.toFloat() / total else 0f
            onProgress(RuntimeInstallProgress(label, ratio * 0.85f, bytes, total.takeIf { it > 0L }, event = RuntimeInstallEvent.DOWNLOAD))
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_installing_version, "OpenCode"), 0.88f, indeterminate = true))
        val destination = File(rootfs, OPENCODE_GUEST_PATH.removePrefix("/"))
        destination.parentFile?.mkdirs()
        var found = false
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(downloaded.inputStream()))).use { archive ->
            var entry = archive.nextEntry
            while (entry != null) {
                if (entry.isFile && entry.name.removePrefix("./") == "opencode") {
                    val staged = File(destination.parentFile, ".opencode-${target.version}.installing")
                    FileOutputStream(staged).use { archive.copyTo(it) }
                    Os.chmod(staged.absolutePath, 0b111101101)
                    Os.rename(staged.absolutePath, destination.absolutePath)
                    found = true
                    break
                }
                entry = archive.nextEntry
            }
        }
        downloaded.delete()
        check(found) { "OpenCode archive is incomplete" }
        verifyGuest(runtime.proot, "$OPENCODE_GUEST_PATH --version", str(R.string.rt_install_verify_failed, "OpenCode"))
        openCodeMarker.writeText(target.version)
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_ready, "OpenCode"), 1f))
    }

    fun uninstallOpenCode() {
        File(rootfs, OPENCODE_GUEST_PATH.removePrefix("/")).delete()
        openCodeMarker.delete()
    }

    private suspend fun updateDsh(
        runtime: InstalledRuntime,
        expectedVersion: String,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        check(isSupportedDshVersion(expectedVersion)) {
            str(R.string.rt_dsh_incompatible)
        }
        val quotedVersion = expectedVersion.replace(Regex("[^0-9A-Za-z.+-]"), "")
        check(quotedVersion == expectedVersion) { str(R.string.rt_dsh_invalid_version) }
        runGuestCommand(
            proot = runtime.proot,
            command = "set -e; next=/usr/local/lib/dsh.updating; " +
                "rm -rf \"${'$'}next\"; mkdir -p \"${'$'}next\"; " +
                "cd \"${'$'}next\"; npm init -y >/dev/null; " +
                "npm install --omit=dev --no-audit --no-fund @deepseek-ai/dsh@$quotedVersion",
            displayCommand = "npm install @deepseek-ai/dsh@$quotedVersion",
            fraction = 0.55f,
            timeoutMs = 20 * 60 * 1_000L,
            onProgress = onProgress,
            failureMessage = str(R.string.rt_install_dsh_update_failed),
        )
        val staged = File(rootfs, "usr/local/lib/dsh.updating")
        applyDshAndroidCompatibility(staged, expectedVersion)
        runGuestCommand(
            proot = runtime.proot,
            command = "set -e; old=/usr/local/lib/dsh.previous; rm -rf \"${'$'}old\"; " +
                "mv /usr/local/lib/dsh \"${'$'}old\"; " +
                "if mv /usr/local/lib/dsh.updating /usr/local/lib/dsh; then :; " +
                "else mv \"${'$'}old\" /usr/local/lib/dsh; exit 1; fi",
            displayCommand = str(R.string.rt_dsh_activate),
            fraction = 0.9f,
            timeoutMs = 60_000L,
            onProgress = onProgress,
            failureMessage = str(R.string.rt_install_dsh_update_failed),
        )
        val verified = runCatching {
            verifyGuest(runtime.proot, "/usr/local/bin/dsh --profile headless --help", str(R.string.rt_install_update_verify_failed, "DeepSeek Harness"))
        }
        if (verified.isFailure) {
            runCatching {
                runGuestCommand(
                    proot = runtime.proot,
                    command = "set -e; rm -rf /usr/local/lib/dsh; mv /usr/local/lib/dsh.previous /usr/local/lib/dsh",
                    displayCommand = str(R.string.rt_dsh_restore_previous),
                    fraction = 0.95f,
                    timeoutMs = 60_000L,
                    onProgress = onProgress,
                    failureMessage = str(R.string.rt_install_dsh_update_failed),
                )
            }
            verified.getOrThrow()
        }
        File(rootfs, "usr/local/lib/dsh.previous").deleteRecursively()
        dshMarker.writeText(expectedVersion)
        dshAndroidCompatibilityMarker.writeText(DSH_ANDROID_COMPATIBILITY_VERSION)
    }

    private fun isVersionNewer(candidate: String, current: String): Boolean {
        fun parts(value: String) = Regex("\\d+").findAll(value).map { it.value.toIntOrNull() ?: 0 }.toList()
        val left = parts(candidate)
        val right = parts(current)
        repeat(maxOf(left.size, right.size)) { index ->
            val comparison = (left.getOrElse(index) { 0 }).compareTo(right.getOrElse(index) { 0 })
            if (comparison != 0) return comparison > 0
        }
        return candidate != current && !candidate.contains("alpha", true) && !candidate.contains("rc", true)
    }

    /**
     * Older Core bundles stored Claude Code and its version in Core-owned markers.
     * Preserve that verified installation when upgrading the app, while all fresh
     * installs use the independent Claude overlay and marker.
     */
    private fun migrateLegacyClaudeMarker() {
        if (claudeMarker.isFile) return
        val claude = GuestPaths.file(rootfs, CLAUDE_GUEST_PATH)
        if (!claude.isFile) return
        val legacyVersion = sequenceOf(
            coreReadyMarker.readTextOrNull(),
            bundledClaudeMarker.readTextOrNull(),
        ).mapNotNull { it?.trim() }.firstOrNull { it.matches(CLAUDE_VERSION_PATTERN) } ?: return
        claudeMarker.writeText(legacyVersion)
    }

    private fun isSupportedCoreToolsVersion(): Boolean =
        LinuxBasePlanner.coreToolsSupported(installedBase(), coreToolsMarker.readTextOrNull())

    /** The Linux base on disk, read from the rootfs marker; null when none or unknown. */
    fun installedBase(): LinuxBase? = LinuxBase.fromRootfsMarker(rootfsMarker.readTextOrNull())

    /** The offline flavour only embeds the upstream 20.04 core bundle; online installs get the current base. */
    private val freshInstallBase: LinuxBase
        get() = if (BuildConfig.OFFLINE_RUNTIME_BUNDLES) LinuxBase.FOCAL else LinuxBase.CURRENT

    private fun coreToolsVersionFor(base: LinuxBase?): String =
        (base ?: freshInstallBase).coreToolsVersions.first()

    private fun coreBundle(base: LinuxBase): RuntimeBundle = when (base) {
        LinuxBase.FOCAL -> CORE_BUNDLE_FOCAL
        LinuxBase.NOBLE -> CORE_BUNDLE_NOBLE
    }

    private suspend fun ensureClaudeInstalled(
        proot: File,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        migrateLegacyClaudeMarker()
        if (isAgentInstalled(com.jarves.mh.model.AgentKind.CLAUDE_CODE)) return
        installRuntimeOverlay(
            bundle = CLAUDE_BUNDLE,
            message = str(R.string.rt_install_installing_version, "Claude Code"),
            from = fraction,
            to = 0.995f,
            onProgress = onProgress,
        )
        verifyGuest(proot, "$CLAUDE_GUEST_PATH --version", str(R.string.rt_install_verify_failed, "Claude Code"))
        require(claudeMarker.readTextOrNull() == CLAUDE_BUNDLED_VERSION) {
            "The Claude Code runtime bundle is incomplete"
        }
    }

    private suspend fun ensureAgyInstalled(
        proot: File,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        if (isAgentInstalled(com.jarves.mh.model.AgentKind.ANTIGRAVITY)) return
        // Fork: the Antigravity CLI is not embedded in the APK. AGY-FIX: install the pinned official
        // linux-arm64 build (sha512 verified), never Google's "newest" manifest.
        installAgyRelease(proot, AgyRelease.PINNED, fraction, 0.995f, onProgress, updating = false)
        require(isAgentInstalled(com.jarves.mh.model.AgentKind.ANTIGRAVITY)) {
            "Antigravity CLI installation is incomplete"
        }
    }

    /** 0.6: Cursor / Copilot, installed in the guest at a pinned, sha256-checked version (AcpEngines, ACP_NOTES.md of lane L6). */
    private suspend fun ensureAcpInstalled(
        proot: File,
        agent: com.jarves.mh.model.AgentKind,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        if (isAgentInstalled(agent)) return
        installAcp(proot, agent, fraction, onProgress)
    }

    private suspend fun installAcp(
        proot: File,
        agent: com.jarves.mh.model.AgentKind,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
        script: String? = null,
    ) {
        val profile = requireNotNull(com.jarves.mh.runtime.acp.AcpEngines.of(agent)) { "Not an ACP engine: $agent" }
        val failure = str(R.string.rt_install_verify_failed, profile.displayName)
        runGuestCommand(
            proot = proot,
            command = script ?: profile.installCommand,
            displayCommand = profile.installDisplay,
            fraction = fraction,
            timeoutMs = ACP_INSTALL_TIMEOUT_MS,
            onProgress = onProgress,
            failureMessage = failure,
        )
        verifyGuest(proot, profile.versionCommand, failure)
        require(isAgentInstalled(agent)) { "${profile.displayName} installation is incomplete" }
    }

    private suspend fun ensureDshInstalled(
        proot: File,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        if (isAgentInstalled(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS)) {
            ensureDshAndroidCompatibility()
            return
        }
        // Remove partial or unsupported npm updates before restoring the bundled,
        // Android-validated release. The user can recover simply by launching DSH
        // again; project files and conversations live outside this overlay.
        File(rootfs, "usr/local/lib/dsh").deleteRecursively()
        File(rootfs, "usr/local/lib/dsh.updating").deleteRecursively()
        File(rootfs, "usr/local/lib/dsh.previous").deleteRecursively()
        dshMarker.delete()
        dshAndroidCompatibilityMarker.delete()
        installRuntimeOverlay(
            bundle = DSH_BUNDLE,
            message = str(R.string.rt_install_installing_version, "DeepSeek Harness"),
            from = fraction,
            to = 0.995f,
            onProgress = onProgress,
        )
        ensureDshAndroidCompatibility()
        verifyGuest(proot, "/usr/local/bin/dsh --profile headless --help", str(R.string.rt_install_verify_failed, "DeepSeek Harness"))
        require(isAgentInstalled(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS)) {
            "The DeepSeek Harness runtime bundle is incomplete"
        }
    }

    /**
     * DSH uses POSIX hard links for no-clobber publication of new session and
     * workspace files. Android blocks that syscall inside PRoot. PRoot's
     * `--link2symlink` workaround is unsuitable here because DSH immediately
     * deletes its staging file, leaving the published symlink dangling.
     *
     * The bundled, pinned DSH build can use COPYFILE_EXCL for the same
     * no-clobber guarantee. Existing-file edits continue to use atomic rename.
     */
    fun ensureDshAndroidCompatibility() {
        if (!isAgentInstalled(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS)) return
        applyDshAndroidCompatibility(File(rootfs, "usr/local/lib/dsh"), dshMarker.readTextOrNull().orEmpty())
        dshAndroidCompatibilityMarker.writeText(DSH_ANDROID_COMPATIBILITY_VERSION)
    }

    private fun applyDshAndroidCompatibility(dshRoot: File, version: String) {
        check(isSupportedDshVersion(version)) {
            str(R.string.rt_dsh_incompatible)
        }
        val persistence = File(
            dshRoot,
            "node_modules/@deepseek-ai/dsh-session-persistence-jsonl/lib/index.js",
        )
        val localFs = File(
            dshRoot,
            "node_modules/@deepseek-ai/dsh-fs-local/lib/index.js",
        )
        patchDshHardLinkPublication(
            file = persistence,
            importBefore = "import { link, mkdir, mkdtemp, open, readFile, readdir, realpath, rm, stat, truncate } from \"node:fs/promises\";",
            importAfter = "import { copyFile, link, mkdir, mkdtemp, open, readFile, readdir, realpath, rm, stat, truncate } from \"node:fs/promises\";",
            callBefore = "await link(tmp, finalPath);",
            callAfter = "await copyFile(tmp, finalPath, 1);",
        )
        patchDshHardLinkPublication(
            file = localFs,
            importBefore = "import { chmod, link, lstat, mkdir, open, readFile, readdir, realpath, rename, rm, stat } from \"node:fs/promises\";",
            importAfter = "import { chmod, copyFile, link, lstat, mkdir, open, readFile, readdir, realpath, rename, rm, stat } from \"node:fs/promises\";",
            callBefore = "await linkFile(tempPath, absolutePath);",
            callAfter = "await copyFile(tempPath, absolutePath, 1);",
        )
    }

    private fun patchDshHardLinkPublication(
        file: File,
        importBefore: String,
        importAfter: String,
        callBefore: String,
        callAfter: String,
    ) {
        check(file.isFile) { "DeepSeek Harness compatibility file is missing: ${file.name}" }
        var source = file.readText()
        if (callAfter in source && importAfter in source) return
        check(callBefore in source && importBefore in source) {
            "Installed DeepSeek source is not compatible with this Outlaw build"
        }
        source = source.replace(importBefore, importAfter).replace(callBefore, callAfter)
        file.writeText(source)
    }

    /**
     * Installs one optional development stack inside Ubuntu. Safe to call again:
     * already-installed stacks return immediately without network access.
     */
    suspend fun ensureStackInstalled(
        stack: DevStack,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        val runtime = installedRuntime()
        // Android's installer also repairs executable bits, Gradle configuration,
        // and compatibility links. Let it run when the bundle is already present;
        // installAndroidToolchain avoids downloading complete artifacts again.
        if (isStackInstalled(stack) && stack != DevStack.ANDROID) return
        applyStack(runtime.proot, stack, 0.05f, 0.95f, onProgress)
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_stack_ready, stack.localizedLabel(context)), 1f))
    }

    /**
     * Removes an optional development stack without touching projects or the core
     * Node.js/Git runtime. Package-backed stacks are purged through dpkg; bundled
     * stacks remove only their dedicated SDK/language directories.
     */
    suspend fun removeStack(
        stack: DevStack,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        require(stack != DevStack.WEB) { str(R.string.rt_install_web_not_removable) }
        val runtime = installedRuntime()
        if (!isStackInstalled(stack)) return

        onProgress(RuntimeInstallProgress(str(R.string.rt_install_removing_stack, stack.localizedLabel(context)), 0.1f, indeterminate = true))
        when (stack) {
            DevStack.WEB -> Unit
            DevStack.PYTHON -> if (installedBase() == LinuxBase.FOCAL) {
                removePythonStack()
            } else {
                aptRemove(runtime.proot, NOBLE_PYTHON_PACKAGES, 0.45f, onProgress)
                removePath(File(rootfs, "root/.cache/pip"))
            }
            DevStack.ANDROID -> removeAndroidStack()
            DevStack.CPP -> aptRemove(
                runtime.proot,
                listOf("build-essential", "gcc", "g++", "make", "cmake", "gdb"),
                0.45f,
                onProgress,
            )
            DevStack.PHP -> {
                aptRemove(
                    runtime.proot,
                    listOf("php-cli", "php-mbstring", "php-xml", "php-curl", "php-zip"),
                    0.45f,
                    onProgress,
                )
                removePath(File(rootfs, "usr/local/bin/composer"))
                removePath(File(rootfs, "root/.cache/composer"))
                removePath(File(rootfs, "root/.composer"))
            }
        }

        writeDevStackState(readDevStackState().apply { put(stack.name, false) })
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_stack_removed, stack.localizedLabel(context)), 1f))
    }

    /**
     * PEP 668 on 24.04: let pip install into the system Python like it did on 20.04 (agents and people
     * run `pip install` without a venv). The guest environment also sets PIP_BREAK_SYSTEM_PACKAGES=1;
     * this file covers shells started outside the app's process environment.
     */
    private fun allowPipSystemInstalls() {
        val config = File(rootfs, "etc/pip.conf")
        val existing = config.readTextOrNull().orEmpty()
        if ("break-system-packages" in existing) return
        config.parentFile?.mkdirs()
        config.writeText(
            if (existing.contains("[global]")) {
                existing.replace("[global]", "[global]\nbreak-system-packages = true")
            } else {
                "[global]\nbreak-system-packages = true\n" + existing
            },
        )
    }

    private fun removePythonStack() {
        listOf(
            ".pocket-python-tools-version",
            "usr/bin/python3",
            "usr/bin/python3.8",
            "usr/bin/pip",
            "usr/bin/pip3",
            "usr/lib/aarch64-linux-gnu/libpython3.8.so.1",
            "usr/lib/aarch64-linux-gnu/libpython3.8.so.1.0",
            "usr/lib/python3",
            "usr/lib/python3.8",
            "usr/local/lib/python3.8",
            "usr/share/python3",
            "usr/share/python-wheels",
            "root/.cache/pip",
        ).forEach { removePath(File(rootfs, it)) }
    }

    private fun removeAndroidStack() {
        listOf(
            "root/android-sdk",
            "root/maven",
            "root/.pocket-android-tools-version",
            "root/.gradle/caches",
            "root/.gradle/daemon",
            "root/.gradle/native",
            "root/.gradle/notifications",
            "root/.gradle/wrapper/dists",
            "root/.gradle/init.d/pocketdev-android.gradle",
            "root/.gradle/init.d/$ANDROID_INIT_SCRIPT_NAME",
            "opt/gradle",
            "opt/jdk-17.0.20.1+1",
            "usr/local/bin/jar",
            "usr/local/bin/jarsigner",
            "usr/local/bin/java",
            "usr/local/bin/javac",
            "usr/local/bin/javadoc",
            "usr/local/bin/keytool",
        ).forEach { removePath(File(rootfs, it)) }
        removeAndroidGradleProperty()
    }

    private fun removeAndroidGradleProperty() {
        val properties = File(rootfs, "root/.gradle/gradle.properties")
        if (!properties.isFile) return
        val remaining = properties.readLines().filterNot(::isManagedAndroidGradleProperty)
        if (remaining.isEmpty()) {
            properties.delete()
        } else {
            properties.writeText(remaining.joinToString("\n").trimEnd() + "\n")
        }
    }

    private fun removePath(file: File) {
        if (file.isDirectory && !java.nio.file.Files.isSymbolicLink(file.toPath())) {
            check(file.deleteRecursively()) { "Could not remove ${file.name}" }
        } else if (file.exists() || java.nio.file.Files.isSymbolicLink(file.toPath())) {
            check(file.delete()) { "Could not remove ${file.name}" }
        }
    }

    private suspend fun applyStack(
        proot: File,
        stack: DevStack,
        from: Float,
        to: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        var verified = true
        when (stack) {
            DevStack.WEB -> {
                onProgress(RuntimeInstallProgress(str(R.string.rt_install_checking_node), from))
                verifyGuest(proot, "node --version && npm --version", str(R.string.rt_install_verify_failed, "Node.js"))
            }
            DevStack.PYTHON -> {
                if (installedBase() == LinuxBase.FOCAL) {
                    installRuntimeOverlay(PYTHON_BUNDLE, str(R.string.rt_install_python), from, to, onProgress)
                } else {
                    // The upstream Python overlay is built for 20.04 (python3.8); 24.04 takes Ubuntu's own.
                    aptInstall(proot, NOBLE_PYTHON_PACKAGES, str(R.string.rt_install_python), from, onProgress)
                    allowPipSystemInstalls()
                }
                runCatching {
                    verifyGuest(proot, "python3 --version && pip3 --version", str(R.string.rt_install_verify_failed, "Python"))
                }.onFailure { error ->
                    verified = false
                    onProgress(
                        RuntimeInstallProgress(
                            str(R.string.rt_install_python_verify_failed, error.message?.take(120).orEmpty()),
                            to,
                        ),
                    )
                }
            }
            DevStack.ANDROID -> {
                installAndroidToolchain(proot, from, to, onProgress)
            }
            DevStack.CPP -> {
                aptInstall(
                    proot,
                    listOf("build-essential", "cmake", "gdb"),
                    str(R.string.rt_install_cpp),
                    from,
                    onProgress,
                )
                verifyGuest(
                    proot,
                    "gcc --version && g++ --version && make --version && cmake --version",
                    str(R.string.rt_install_verify_failed, "C/C++"),
                )
            }
            DevStack.PHP -> {
                aptInstall(
                    proot,
                    listOf("php-cli", "php-mbstring", "php-xml", "php-curl", "php-zip", "unzip"),
                    str(R.string.rt_install_php),
                    from,
                    onProgress,
                )
                installComposer(proot, from, onProgress)
                verifyGuest(proot, "php --version && composer --version", str(R.string.rt_install_verify_failed, "PHP"))
            }
        }
        if (!verified) return
        writeDevStackState(readDevStackState().apply { put(stack.name, true) })
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_stack_installed, stack.localizedLabel(context)), to))
    }

    /**
     * Installs Composer into Ubuntu from the official latest-stable release,
     * verified against getcomposer.org's published SHA-256 checksum.
     */
    private suspend fun installComposer(
        proot: File,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        val composer = File(rootfs, "usr/local/bin/composer")
        if (composer.isFile) return
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_downloading_named, "Composer"), fraction))
        downloads.mkdirs()
        val staged = File(downloads, "composer.phar")
        val checksum = fetchText("https://getcomposer.org/download/latest-stable/composer.phar.sha256sum")
            .lineSequence()
            .firstOrNull()
            ?.trim()
            ?.substringBefore(' ')
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
            ?: error("Composer checksum was not found")
        downloadVerified(
            "https://getcomposer.org/download/latest-stable/composer.phar",
            staged,
            checksum,
        ) { _, _ -> }
        composer.parentFile?.mkdirs()
        if (composer.exists()) composer.delete()
        // cacheDir and filesDir can live on different mounts: copy instead of rename.
        staged.inputStream().use { input -> FileOutputStream(composer).use { input.copyTo(it) } }
        staged.delete()
        Os.chmod(composer.absolutePath, 0b111101101)
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_installing_named, "Composer"), fraction))
    }

    private suspend fun installAndroidToolchain(
        proot: File,
        from: Float,
        to: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        val marker = File(rootfs, "root/.pocket-android-tools-version")
        val androidHome = File(rootfs, "root/android-sdk")
        val gradleHome = File(rootfs, "opt/gradle")
        val localMaven = File(rootfs, "root/maven/localMvnRepository")
        if (marker.readTextOrNull() != ANDROID_TOOLS_VERSION ||
            !File(androidHome, "platforms/android-36/android.jar").isFile ||
            !File(androidHome, "build-tools/35.0.0/aapt2").isFile ||
            !File(gradleHome, "gradle-8.14.3/bin/gradle").isFile ||
            !localMaven.isDirectory) {
            installRuntimeOverlay(
                ANDROID_BUNDLE,
                str(R.string.rt_install_android_tools),
                from,
                to,
                onProgress,
            )
            makeAndroidToolsExecutable(androidHome, gradleHome)
            marker.parentFile?.mkdirs()
            marker.writeText(ANDROID_TOOLS_VERSION)
        }
        // Keep this outside the download/install branch so app updates repair
        // existing Android toolchains without downloading the bundles again.
        writeAndroidGradleConfiguration(rootfs)

        verifyGuest(
            proot,
            "java -version 2>&1 | grep -E '\"17\\.|version 17' && " +
                "gradle --version && aapt2 version && test -f \"${'$'}ANDROID_HOME/platforms/android-36/android.jar\"",
            str(R.string.rt_install_verify_failed, "Android SDK, Gradle, Java"),
        )
    }

    private suspend fun installRuntimeOverlay(
        bundle: RuntimeBundle,
        message: String,
        from: Float,
        to: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
        forceEmbedded: Boolean = false,
    ) {
        // Stack overlays honor the same offline/online flavor as the Core bundle:
        // the offline APK ships every stack bundle inside its assets, while the
        // online APK fetches each one from the release URL on demand.
        requireSpaceFor(bundle)
        val archive = obtainRuntimeBundle(bundle, preferEmbedded = forceEmbedded || BuildConfig.OFFLINE_RUNTIME_BUNDLES, from, to * 0.8f + from * 0.2f, onProgress)
        onProgress(RuntimeInstallProgress(message, to * 0.8f + from * 0.2f, indeterminate = true))
        extractZstdTar(archive, rootfs)
        stripMacosMetadataArtifacts(rootfs)
        if (archive.parentFile == downloads) archive.delete()
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_bundle_tools_installed, bundle.label), to))
    }

    /**
     * Removes AppleDouble-style metadata files (`._*`) that some on-device
     * tar builders and macOS tarballs embed alongside the real files. They
     * are harmless to most tools, but Python's site module reads every
     * `.pth` file in site-packages and crashes when one of them is a
     * binary metadata blob.
     */
    private fun stripMacosMetadataArtifacts(root: File) {
        if (!root.isDirectory) return
        val queue = ArrayDeque<File>()
        queue.add(root)
        var removed = 0
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.name.startsWith("._")) {
                    if (child.isDirectory) child.deleteRecursively() else child.delete()
                    removed++
                } else if (child.isDirectory && !java.nio.file.Files.isSymbolicLink(child.toPath())) {
                    queue.add(child)
                }
            }
        }
        if (removed > 0) {
            android.util.Log.i("RuntimeInstaller", "Stripped $removed macOS metadata artifacts")
        }
    }

    private suspend fun obtainRuntimeBundle(
        bundle: RuntimeBundle,
        preferEmbedded: Boolean,
        from: Float,
        to: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ): File {
        downloads.mkdirs()
        val destination = File(downloads, bundle.fileName)
        val useEmbedded = preferEmbedded || BuildConfig.OFFLINE_RUNTIME_BUNDLES
        if (useEmbedded) {
            val loadingLabel = str(R.string.rt_install_loading_bundle, bundle.label)
            onProgress(RuntimeInstallProgress(loadingLabel, from, 0, bundle.compressedBytes))
            val temporary = File(downloads, "${bundle.fileName}.part")
            context.assets.open("runtime/${bundle.fileName}").use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var copied = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        val ratio = (copied.toFloat() / bundle.compressedBytes).coerceIn(0f, 1f)
                        onProgress(RuntimeInstallProgress(loadingLabel, from + ratio * (to - from), copied, bundle.compressedBytes))
                    }
                }
            }
            require(digest(temporary, "SHA-256").equals(bundle.sha256, ignoreCase = true)) {
                str(R.string.rt_bundle_checksum_mismatch, bundle.label)
            }
            if (destination.exists()) destination.delete()
            check(temporary.renameTo(destination)) { str(R.string.rt_bundle_stage_failed, bundle.label) }
            return destination
        }

        // Lane B: Outlaw's own mirror first (same sha256 pins), the upstream MIT release assets as the fallback.
        val url = bundle.baseUrl?.let { "$it/${bundle.fileName}" }
            ?: RuntimeBundleUrls.runtimeBundleUrl(bundle.fileName, serves = { mirrorServes(it) })
        val downloadingLabel = str(R.string.rt_install_downloading_bundle, bundle.label)
        // PB2-12 (RV-B S1): bytes from the mirror that fail the sha256 pin are fetched once more from upstream.
        val upstream = if (bundle.baseUrl == null) RuntimeBundleUrls.runtimeBundleUrl(bundle.fileName, serves = { false }) else null
        downloadVerified(url, destination, bundle.sha256, onStatus = { onProgress(RuntimeInstallProgress(it, from, indeterminate = true)) }, fallbackUrl = upstream) { downloaded, total ->
            val ratio = if (total > 0) downloaded.toFloat() / total else 0f
            onProgress(RuntimeInstallProgress(downloadingLabel, from + ratio * (to - from), downloaded, total.takeIf { it > 0 }))
        }
        return destination
    }

    private suspend fun installZipAsset(
        url: String,
        checksum: String,
        archiveName: String,
        destination: File,
        message: String,
        from: Float,
        to: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        downloads.mkdirs()
        val archive = File(downloads, archiveName)
        downloadVerified(url, archive, checksum, onStatus = { onProgress(RuntimeInstallProgress(it, from, indeterminate = true)) }) { downloaded, total ->
            val ratio = if (total > 0) downloaded.toFloat() / total else 0f
            onProgress(RuntimeInstallProgress(message, from + ratio * (to - from), downloaded, total.takeIf { it > 0 }))
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_installing_named, archiveName.removeSuffix(".zip")), to, indeterminate = true))
        val staging = File(destination.parentFile, "${destination.name}.installing")
        staging.deleteRecursively()
        staging.mkdirs()
        extractZipArchive(archive, staging)
        destination.deleteRecursively()
        check(staging.renameTo(destination)) { str(R.string.rt_activate_failed, destination.name) }
        archive.delete()
    }

    private fun extractZipArchive(archive: File, destination: File) {
        ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.removePrefix("./").trimStart('/')
                if (name.isNotBlank()) {
                    val target = safeChild(destination, name)
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { output -> zip.copyTo(output) }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun makeAndroidToolsExecutable(androidHome: File, gradleHome: File) {
        val buildTools = File(androidHome, "build-tools/35.0.0")
        listOf("aapt", "aapt2", "aidl", "apksigner", "d8", "dexdump", "split-select", "zipalign")
            .map { File(buildTools, it) }
            .plus(File(gradleHome, "gradle-8.14.3/bin/gradle"))
            .filter(File::isFile)
            .forEach { Os.chmod(it.absolutePath, 0b111101101) }
    }

    private fun writeAndroidGradleInitScript(runtimeRootfs: File) {
        val script = File(runtimeRootfs, "root/.gradle/init.d/$ANDROID_INIT_SCRIPT_NAME")
        script.parentFile?.mkdirs()
        // PB2-4: the script had the upstream app's name; the old copy goes so only Outlaw's is applied.
        File(runtimeRootfs, "root/.gradle/init.d/$LEGACY_ANDROID_INIT_SCRIPT_NAME").delete()
        script.writeText(
            """
            def pocketMaven = uri('/root/maven/localMvnRepository')
            beforeSettings { settings ->
                settings.pluginManagement.repositories {
                    maven { url = pocketMaven }
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            settingsEvaluated { settings ->
                settings.dependencyResolutionManagement.repositories {
                    maven { url = pocketMaven }
                }
            }
            gradle.beforeProject { project ->
                project.extensions.extraProperties.set(
                    'android.aapt2FromMavenOverride',
                    '/root/android-sdk/build-tools/35.0.0/aapt2'
                )
                project.buildscript.repositories {
                    maven { url = pocketMaven }
                }
            }
            """.trimIndent() + "\n",
        )
    }

    @Synchronized
    private fun writeAndroidGradleConfiguration(runtimeRootfs: File) {
        val aapt2 = File(runtimeRootfs, ANDROID_AAPT2_HOST_PATH)
        if (!aapt2.isFile) return

        writeAndroidGradleInitScript(runtimeRootfs)
        // AGYCUT2 (zero-config Gradle): one command for the debug APK, kept current before every guest process.
        OutlawBuildScript.ensure(runtimeRootfs)
        val gradleDir = File(runtimeRootfs, "root/.gradle").apply { mkdirs() }
        val properties = File(gradleDir, "gradle.properties")
        val existingLines = properties.readTextOrNull()?.lineSequence()?.toList().orEmpty()
        val managedLines = listOf(
            "$ANDROID_AAPT2_PROPERTY=$ANDROID_AAPT2_GUEST_PATH",
            "$GRADLE_JVMARGS_PROPERTY=-Xmx512m -XX:MaxMetaspaceSize=256m -Dfile.encoding=UTF-8",
            "$GRADLE_WORKERS_PROPERTY=2",
            "$GRADLE_PARALLEL_PROPERTY=false",
            "$GRADLE_DAEMON_PROPERTY=false",
            "$KOTLIN_EXECUTION_PROPERTY=in-process",
        )
        val updatedLines = existingLines.filterNot(::isManagedAndroidGradleProperty) + managedLines
        if (existingLines == updatedLines) return

        val temporary = File(gradleDir, "gradle.properties.pocketdev.tmp")
        temporary.writeText(updatedLines.joinToString("\n").trimEnd() + "\n")
        Os.rename(temporary.absolutePath, properties.absolutePath)
    }

    private fun isManagedAndroidGradleProperty(line: String): Boolean =
        MANAGED_ANDROID_GRADLE_PROPERTIES.any { key ->
            Regex("^\\s*${Regex.escape(key)}\\s*[:=].*$").matches(line)
        }

    /**
     * One-time upgrade path from the old single-bundle layout: devices that already
     * installed every tool keep all stacks without re-downloading anything.
     */
    fun migrateLegacyToolMarkers() {
        if (!GuestPaths.isFile(rootfs, "usr/bin/bash")) return
        if (languageToolsMarker.readTextOrNull() != LANGUAGE_TOOLS_VERSION) return
        val tools = coreToolsVersionFor(installedBase())
        if (coreToolsMarker.readTextOrNull() != tools) coreToolsMarker.writeText(tools)
        val state = readDevStackState()
        DevStack.entries.forEach { stack -> if (!state.containsKey(stack.name)) state[stack.name] = true }
        writeDevStackState(state)
    }

    fun installedStacks(): Set<DevStack> = readDevStackState()
        .filterValues { it }
        .keys
        .mapNotNull { name -> runCatching { DevStack.valueOf(name) }.getOrNull() }
        .filter(::isStackInstalled)
        .toSet()

    fun isStackInstalled(stack: DevStack): Boolean {
        if (readDevStackState()[stack.name] != true) return false
        if (stack != DevStack.ANDROID) return true
        return File(rootfs, "root/.pocket-android-tools-version").readTextOrNull() == ANDROID_TOOLS_VERSION &&
            GuestPaths.isFile(rootfs, "root/android-sdk/platforms/android-36/android.jar") &&
            GuestPaths.isFile(rootfs, "root/android-sdk/build-tools/35.0.0/aapt2") &&
            GuestPaths.isFile(rootfs, "opt/gradle/gradle-8.14.3/bin/gradle") &&
            File(rootfs, "root/maven/localMvnRepository").let { it.isDirectory && !it.list().isNullOrEmpty() } &&
            hasAndroidInitScript(rootfs)
    }

    /** PB2-4: an install made before the rename keeps working: its init script is renamed once (a cheap file move). */
    private fun hasAndroidInitScript(rootfs: File): Boolean {
        val current = File(rootfs, "root/.gradle/init.d/$ANDROID_INIT_SCRIPT_NAME")
        val legacy = File(rootfs, "root/.gradle/init.d/$LEGACY_ANDROID_INIT_SCRIPT_NAME")
        if (!GuestPaths.isFile(rootfs, "root/.gradle/init.d/$ANDROID_INIT_SCRIPT_NAME") && legacy.isFile) runCatching { legacy.renameTo(current) }
        return GuestPaths.isFile(rootfs, "root/.gradle/init.d/$ANDROID_INIT_SCRIPT_NAME")
    }

    private fun readDevStackState(): MutableMap<String, Boolean> {
        if (!devStacksFile.isFile) return mutableMapOf()
        return runCatching {
            val obj = JSONObject(devStacksFile.readText())
            mutableMapOf<String, Boolean>().apply {
                DevStack.entries.forEach { stack ->
                    if (obj.has(stack.name)) put(stack.name, obj.optBoolean(stack.name))
                }
            }
        }.getOrDefault(mutableMapOf())
    }

    private fun writeDevStackState(state: Map<String, Boolean>) {
        devStacksFile.parentFile?.mkdirs()
        val obj = JSONObject()
        state.forEach { (name, value) -> obj.put(name, value) }
        devStacksFile.writeText(obj.toString())
    }

    private suspend fun installNodeIfNeeded(
        proot: File,
        from: Float,
        to: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        if (GuestPaths.exists(rootfs, "usr/local/bin/node")) return
        val nodeDownloadLabel = str(R.string.rt_install_downloading_node)
        onProgress(RuntimeInstallProgress(nodeDownloadLabel, from))
        downloads.mkdirs()
        val nodeFileName = "node-$NODE_VERSION-linux-arm64.tar.gz"
        val nodeBaseUrl = "https://nodejs.org/dist/$NODE_VERSION"
        val checksum = fetchText("$nodeBaseUrl/SHASUMS256.txt")
            .lineSequence()
            .map(String::trim)
            .firstOrNull { it.endsWith("  $nodeFileName") }
            ?.substringBefore(' ')
            ?: error("Node.js checksum was not found")
        val nodeArchive = File(downloads, nodeFileName)
        downloadVerified("$nodeBaseUrl/$nodeFileName", nodeArchive, checksum, onStatus = { onProgress(RuntimeInstallProgress(it, from, indeterminate = true)) }) { downloaded, total ->
            val ratio = if (total > 0) downloaded.toFloat() / total else 0f
            onProgress(
                RuntimeInstallProgress(
                    nodeDownloadLabel,
                    from + ratio * (to - from),
                    downloaded,
                    total.takeIf { it > 0 },
                ),
            )
        }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_node), to))
        val nodeStaging = File(runtimeDir, "node.installing")
        nodeStaging.deleteRecursively()
        nodeStaging.mkdirs()
        extractNodeArchive(nodeArchive, nodeStaging)
        val nodeHome = File(rootfs, "usr/local/lib/nodejs")
        nodeHome.deleteRecursively()
        nodeHome.parentFile?.mkdirs()
        check(nodeStaging.renameTo(nodeHome)) { "Could not activate Node.js" }
        val localBin = File(rootfs, "usr/local/bin").apply { mkdirs() }
        listOf("node", "npm", "npx", "corepack").forEach { command ->
            val link = File(localBin, command)
            if (link.exists() || java.nio.file.Files.isSymbolicLink(link.toPath())) link.delete()
            Os.symlink("../lib/nodejs/bin/$command", link.absolutePath)
        }
        nodeArchive.delete()
    }

    private suspend fun aptInstall(
        proot: File,
        packages: List<String>,
        message: String,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        onProgress(RuntimeInstallProgress(message, fraction))
        aptInstallInternal(proot, packages, fraction, onProgress)
    }

    private suspend fun runSystemMaintenance(
        proot: File,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        onProgress(
            RuntimeInstallProgress(
                message = str(R.string.rt_install_updating_ubuntu),
                fraction = 0.69f,
                indeterminate = true,
            ),
        )
        writeResolver()
        val command = "export DEBIAN_FRONTEND=noninteractive; " +
            "dpkg --configure -a && " +
            "apt-get -o DPkg::Lock::Timeout=120 -f install -y && " +
            "apt-get -o DPkg::Lock::Timeout=120 update && " +
            "apt-get -o DPkg::Lock::Timeout=120 upgrade -y"
        runGuestCommand(
            proot = proot,
            command = command,
            displayCommand = "dpkg --configure -a && apt-get -f install -y && apt-get update && apt-get upgrade -y",
            fraction = 0.69f,
            timeoutMs = 35 * 60 * 1_000L,
            onProgress = onProgress,
            failureMessage = str(R.string.rt_install_ubuntu_maintenance_failed),
        )
    }

    private suspend fun aptInstallInternal(
        proot: File,
        packages: List<String>,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        require(packages.isNotEmpty()) { "No packages selected" }
        writeResolver()
        val packageNames = packages.joinToString(" ")
        val command = "export DEBIAN_FRONTEND=noninteractive; " +
            "dpkg --configure -a && " +
            "apt-get -o DPkg::Lock::Timeout=120 -f install -y && " +
            "apt-get -o DPkg::Lock::Timeout=120 update && " +
            "apt-get -o DPkg::Lock::Timeout=120 install -y --no-install-recommends $packageNames && " +
            "apt-get clean && rm -rf /var/lib/apt/lists/*"
        runGuestCommand(
            proot = proot,
            command = command,
            displayCommand = "dpkg --configure -a && apt-get -f install -y && apt-get install -y $packageNames",
            fraction = fraction,
            timeoutMs = 30 * 60 * 1_000L,
            onProgress = onProgress,
            failureMessage = str(R.string.rt_install_could_not_install, packageNames),
        )
    }

    private suspend fun aptRemove(
        proot: File,
        packages: List<String>,
        fraction: Float,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
    ) {
        require(packages.isNotEmpty()) { "No packages selected" }
        val packageNames = packages.joinToString(" ")
        val command = "export DEBIAN_FRONTEND=noninteractive; " +
            "apt-get -o DPkg::Lock::Timeout=120 purge -y $packageNames && " +
            "apt-get clean && rm -rf /var/lib/apt/lists/*"
        runGuestCommand(
            proot = proot,
            command = command,
            displayCommand = "apt-get purge -y $packageNames",
            fraction = fraction,
            timeoutMs = 20 * 60 * 1_000L,
            onProgress = onProgress,
            failureMessage = str(R.string.rt_install_could_not_remove, packageNames),
        )
    }

    private suspend fun runGuestCommand(
        proot: File,
        command: String,
        displayCommand: String,
        fraction: Float,
        timeoutMs: Long,
        onProgress: suspend (RuntimeInstallProgress) -> Unit,
        failureMessage: String,
    ) {
        onProgress(
            RuntimeInstallProgress(
                message = displayCommand,
                fraction = fraction,
                terminalLine = "root@pocket:~# $displayCommand",
                indeterminate = true,
                event = RuntimeInstallEvent.COMMAND,
            ),
        )
        val running = process(
            proot = proot,
            rootfs = rootfs,
            workspace = File(rootfs, "root"),
            environment = emptyMap(),
            guestCommand = listOf("/usr/bin/env", "bash", "-lc", command),
        )
        val native = running as? NativeSpawnProcess
        val collected = StringBuilder()
        try {
            withTimeout(timeoutMs) {
                var offset = 0L
                var pending = ""
                while (running.isAlive || (native?.outputFile?.length() ?: 0L) > offset) {
                    coroutineContext.ensureActive()
                    val file = native?.outputFile
                    if (file != null && file.length() > offset) {
                        RandomAccessFile(file, "r").use { input ->
                            input.seek(offset)
                            val available = (input.length() - offset).coerceAtMost(256 * 1024).toInt()
                            val bytes = ByteArray(available)
                            input.readFully(bytes)
                            offset += available
                            pending += bytes.toString(Charsets.UTF_8).replace('\r', '\n')
                        }
                        val parts = pending.split('\n')
                        pending = parts.last()
                        for (raw in parts.dropLast(1)) {
                            val line = sanitizeTerminalLine(raw)
                            if (line.isNotBlank()) {
                                collected.appendLine(line)
                                if (collected.length > MAX_COLLECTED_OUTPUT) collected.delete(0, collected.length - MAX_COLLECTED_OUTPUT)
                                onProgress(
                                    RuntimeInstallProgress(
                                        message = line,
                                        fraction = fraction,
                                        terminalLine = line,
                                        indeterminate = true,
                                        event = RuntimeInstallEvent.OUTPUT,
                                    ),
                                )
                            }
                        }
                    } else {
                        delay(80)
                    }
                }
                sanitizeTerminalLine(pending).takeIf(String::isNotBlank)?.let { line ->
                    collected.appendLine(line)
                    onProgress(RuntimeInstallProgress(line, fraction, terminalLine = line, indeterminate = true, event = RuntimeInstallEvent.OUTPUT))
                }
            }
        } finally {
            if (running.isAlive) running.destroy()
        }
        val exit = running.waitFor()
        onProgress(
            RuntimeInstallProgress(
                message = if (exit == 0) str(R.string.rt_install_command_completed) else str(R.string.rt_install_command_failed, exit),
                fraction = fraction,
                terminalLine = "[exit $exit] $displayCommand",
                event = RuntimeInstallEvent.COMMAND_COMPLETED,
            ),
        )
        check(exit == 0) { actionableProcessError(collected.toString(), failureMessage) }
    }

    private fun sanitizeTerminalLine(raw: String): String = raw
        .replace(ANSI_ESCAPE, "")
        .filter { it == '\t' || it.code >= 32 }
        .take(MAX_TERMINAL_LINE)

    private suspend fun verifyGuest(proot: File, command: String, failureMessage: String) {
        val verify = process(
            proot = proot,
            rootfs = rootfs,
            workspace = File(rootfs, "root"),
            environment = emptyMap(),
            guestCommand = listOf("/usr/bin/env", "bash", "-lc", command),
        )
        try {
            // A cold first exec of a large binary under PRoot on a slow eMMC phone can take
            // well over a minute; on timeout the process must not be left running.
            withTimeout(VERIFY_TIMEOUT_MS) {
                while (verify.isAlive) delay(50)
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            runCatching { verify.destroy() }
            error("$failureMessage (timeout)")
        }
        val exit = verify.waitFor()
        val output = (verify as? NativeSpawnProcess)?.outputFile
            ?.let(::readProcessOutputSafely)
            .orEmpty()
            .trim()
        check(exit == 0) { actionableProcessError(output, failureMessage) }
    }

    /**
     * Ubuntu (20.04 and 24.04) uses a merged-/usr layout. A partially extracted or upgraded
     * runtime can lose these top-level links while all readiness markers remain,
     * making every ELF executable misleadingly fail with ENOENT. Restore only
     * the known Ubuntu compatibility links and never replace real directories.
     */
    private fun ensureRootfsCompatibilityLinks(targetRootfs: File = rootfs): Boolean {
        if (!targetRootfs.isDirectory) return false
        val links = mapOf(
            "bin" to "usr/bin",
            "lib" to "usr/lib",
            "sbin" to "usr/sbin",
        )
        return runCatching {
            links.forEach { (name, destination) ->
                val link = File(targetRootfs, name)
                val path = link.toPath()
                if (java.nio.file.Files.isSymbolicLink(path)) {
                    if (java.nio.file.Files.readSymbolicLink(path).toString() != destination) {
                        java.nio.file.Files.delete(path)
                        Os.symlink(destination, link.absolutePath)
                    }
                } else if (link.exists()) {
                    check(link.isDirectory) { "Linux /$name is not a directory or symbolic link" }
                } else {
                    Os.symlink(destination, link.absolutePath)
                }
            }
            GuestPaths.canExecute(targetRootfs, "usr/bin/env") &&
                GuestPaths.canExecute(targetRootfs, "usr/bin/bash") &&
                GuestPaths.exists(targetRootfs, "lib/ld-linux-aarch64.so.1")
        }.onFailure {
            android.util.Log.e("RuntimeInstaller", "Could not repair Linux compatibility links", it)
        }.getOrDefault(false)
    }

    private fun isValidCoreRootfs(targetRootfs: File): Boolean =
        ensureRootfsCompatibilityLinks(targetRootfs) &&
            GuestPaths.isFile(targetRootfs, "usr/bin/bash") &&
            LinuxBase.fromRootfsMarker(File(targetRootfs, ".pocket-rootfs-version").readTextOrNull()) != null

    private fun actionableProcessError(output: String, fallback: String): String {
        val lines = output.lineSequence().map(String::trim).filter(String::isNotBlank).toList()
        val primaryProotError = lines.firstOrNull {
            it.startsWith("proot error:") && !it.contains("can't chmod")
        } ?: lines.firstOrNull { it.startsWith("proot error:") }
        return primaryProotError ?: output.trim().takeLast(1_000).ifBlank { fallback }
    }

    /**
     * Reads a captured PRoot process output file as UTF-8 with replacement,
     * so a stray non-UTF-8 byte in the bundled runtime (for example a binary
     * .pth file from a tarball built on a non-UTF-8 filesystem) does not
     * abort setup.
     */
    private fun readProcessOutputSafely(file: File): String = runCatching {
        file.readTailText(MAX_PROCESS_OUTPUT_BYTES)
    }.getOrElse { error ->
        android.util.Log.w("RuntimeInstaller", "Could not decode process output as UTF-8: ${error.message}")
        ""
    }

    suspend fun initializeExisting(onProgress: suspend (RuntimeInstallProgress) -> Unit): InstalledRuntime {
        val installed = installedRuntime()
        repairLegacyMacosMetadata()
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_checking_files), 0.15f))
        healExistingGuestLinksOnce()
        writeResolver()
        ensureSettingsAndHooks()
        File(context.filesDir, "runtime-bridge").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_preparing_bridge), 0.42f))
        check(GuestPaths.canExecute(rootfs, "usr/local/bin/node")) { "Core runtime is missing Node.js" }
        check(GuestPaths.canExecute(rootfs, "usr/bin/git")) { "Core runtime is missing Git" }
        onProgress(RuntimeInstallProgress(str(R.string.rt_install_runtime_ready), 1f))
        return installed
    }

    fun process(
        proot: File,
        rootfs: File,
        workspace: File,
        environment: Map<String, String>,
        guestCommand: List<String>,
        guestWorkspacePath: String = "/workspace",
        emulateHardLinks: Boolean = true,
        outputFile: File = File(context.cacheDir, "runtime-output-${System.nanoTime()}.log"),
        pseudoTerminal: Boolean = false,
        ptyRows: Int = 40,
        ptyColumns: Int = 120,
    ): Process {
        check(ensureRootfsCompatibilityLinks()) { "Core runtime has an invalid Linux filesystem layout" }
        // An empty resolv.conf makes some runtimes (OpenCode 1.19 under PRoot) deadlock at startup.
        if (File(rootfs, "etc/resolv.conf").readTextOrNull().isNullOrBlank()) runCatching { writeResolver() }
        // AGY2: the Noble core ships an empty /etc/hosts; without a local "localhost" agy 1.3.4 asks DNS for it
        // and exits code 1 before its sign-in URL. Repaired before every guest process (existing installs too).
        runCatching { GuestHosts.ensure(rootfs) }
        require(GuestWorkspacePath.isValid(guestWorkspacePath)) { "Invalid project workspace path" }
        workspace.mkdirs()
        File(rootfs, guestWorkspacePath.removePrefix("/")).mkdirs()
        // Self-heal devices whose Android tools were installed by an older app
        // version before the global AAPT2 override was persisted.
        writeAndroidGradleConfiguration(rootfs)
        ensureWorkspaceTrust(guestWorkspacePath)
        val bridge = File(context.filesDir, "runtime-bridge").apply { mkdirs() }
        val args = buildList {
            add(proot.absolutePath)
            if (emulateHardLinks) add("--link2symlink")
            add("-0")
            add("-r")
            add(rootfs.absolutePath)
            add("-b")
            add("/dev")
            add("-b")
            add("/proc")
            add("-b")
            add("/sys")
            // ARM64 Android build tools (notably aapt2) use Bionic's
            // /system/bin/linker64 and, on newer releases, APEX libraries.
            listOf("/system", "/apex", "/vendor", "/product").forEach { hostPath ->
                if (File(hostPath).exists()) {
                    File(rootfs, hostPath.removePrefix("/")).mkdirs()
                    add("-b")
                    add(hostPath)
                }
            }
            add("-b")
            add("${workspace.absolutePath}:$guestWorkspacePath")
            add("-b")
            add("${bridge.absolutePath}:/pocket-bridge")
            add("-w")
            add(guestWorkspacePath)
            addAll(guestCommand)
        }
        val prootTemp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        return NativeSpawnProcess.start(
            argv = args,
            environment = buildMap {
                put("HOME", "/root")
                val androidReady = File(rootfs, "root/.pocket-android-tools-version").readTextOrNull() == ANDROID_TOOLS_VERSION
                val basePath = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
                if (androidReady) {
                    put("ANDROID_HOME", "/root/android-sdk")
                    put("ANDROID_SDK_ROOT", "/root/android-sdk")
                    put("GRADLE_HOME", "/opt/gradle/gradle-8.14.3")
                    put("GRADLE_USER_HOME", "/root/.gradle")
                    put("ORG_GRADLE_PROJECT_android.aapt2FromMavenOverride", "/root/android-sdk/build-tools/35.0.0/aapt2")
                    put("PATH", AgentPath.compose("/opt/gradle/gradle-8.14.3/bin:/root/android-sdk/build-tools/35.0.0:/root/android-sdk/cmdline-tools/latest/bin:$basePath", guestWorkspacePath))
                } else {
                    put("PATH", AgentPath.compose(basePath, guestWorkspacePath))
                }
                put("LANG", "C.UTF-8")
                put("TERM", "xterm-256color")
                put("LD_LIBRARY_PATH", context.applicationInfo.nativeLibraryDir)
                put("PROOT_NO_SECCOMP", "1")
                put("PROOT_TMP_DIR", prootTemp.absolutePath)
                put("PROOT_LOADER", File(context.applicationInfo.nativeLibraryDir, "libprootloader.so").absolutePath)
                // Also protects any glibc helper Claude starts later.
                put("GLIBC_TUNABLES", "glibc.pthread.rseq=0")
                // Ubuntu 24.04's Python is "externally managed" (PEP 668): without this an agent's
                // `pip install` fails. Harmless on 20.04's pip.
                put("PIP_BREAK_SYSTEM_PACKAGES", "1")
                putAll(environment)
                // AGY-FIX: agy is pinned (AgyPin). agy's own background updater would swap /root/.local/bin/agy
                // behind our marker; only "true" turns it off. Set after the caller's environment so nothing
                // can override it.
                put("AGY_CLI_DISABLE_AUTO_UPDATE", "true")
                // v2j: every guest process started for agy (turns, status, model list, pin check, sign-in) carries this
                // marker, inherited by anything agy forks (its background daemon too), so a restart for a fresh
                // connection finds them all ([AgyProcessReaper]); « processes=0 » then really means none is left.
                // A caller's own value (the sign-in run's AUTH_MARKER_VALUE) is kept.
                if (AgyProcessReaper.launchesAgy(guestCommand) && AgyProcessReaper.MARKER_KEY !in environment) {
                    put(AgyProcessReaper.MARKER_KEY, AgyProcessReaper.MARKER_VALUE)
                }
            },
            cwd = context.filesDir.absolutePath,
            outputFile = outputFile,
            pseudoTerminal = pseudoTerminal,
            ptyRows = ptyRows,
            ptyColumns = ptyColumns,
        )
    }

    /**
     * 0.4.3 (REL-043) + 0.5 lane A: Claude Code's hook and settings follow the project mode
     * ([com.jarves.mh.hooks.ClaudePermissionSettings]). 0.4.2 wrote a hook that allowed every Bash/Edit/Write;
     * [com.jarves.mh.hooks.ClaudeApprovalHook] replaces it in place (same path) with 0.4.3's broker hook in
     * « Demander » and Plan, and rewrites all 4 settings files (managed one included); the blanket allow is written
     * only for a project the person set to Auto. The no-argument form (runtime start) writes the safe default mode;
     * ClaudeRuntimeBridge calls it again with the running project's mode before each launch. Idempotent.
     */
    fun ensureSettingsAndHooks(
        mode: com.jarves.mh.hooks.ProjectApprovalMode = com.jarves.mh.hooks.ApprovalDefaults.NEW_PROJECT_MODE,
    ) {
        val replaced = com.jarves.mh.hooks.ClaudeApprovalHook.install(rootfs, mode)
        if (replaced.isNotEmpty()) runCatching { AgentDiagnostics.log(context, "setup", "claude approval hook written ($mode): ${replaced.joinToString()}") }
        ensureWorkspaceTrust("/workspace")
    }

    private fun ensureWorkspaceTrust(workspacePath: String) {
        val stateFile = File(rootfs, "root/.claude.json")
        val state = runCatching { JSONObject(stateFile.readText()) }.getOrElse { JSONObject() }
        // Older alpha builds incorrectly wrote settings into Claude's state file.
        // Keep Claude's generated state, but remove only those stale settings keys.
        listOf("disableAllHooks", "permissions", "hooks", "allowedTools", "autoApprove")
            .forEach(state::remove)
        val projects = state.optJSONObject("projects") ?: JSONObject()
        val workspace = projects.optJSONObject(workspacePath) ?: JSONObject()
        workspace.put("hasTrustDialogAccepted", true)
        projects.put(workspacePath, workspace)
        state.put("projects", projects)
        stateFile.writeText(state.toString())
    }

    /**
     * v2j: the guest's /etc/resolv.conf holds the DNS servers of the network that was active when it was written. After
     * Wi-Fi ↔ 4G or a data-SIM switch those servers may be unreachable (a carrier's internal resolver), so it is rewritten
     * on every network path change ([com.jarves.mh.ui.MainViewModel], [AntigravityRuntimeBridge.restartForFreshConnection]).
     * Go re-reads resolv.conf when it changes, so even a running engine resolves through the new network's servers.
     */
    fun refreshResolver(): Boolean {
        if (!File(rootfs, "etc").isDirectory) return false
        return runCatching { writeResolver() }.isSuccess
    }

    private fun writeResolver() {
        synchronized(RESOLVER_LOCK) { writeResolverLocked() }
    }

    private fun writeResolverLocked() {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val dns = manager.getLinkProperties(manager.activeNetwork)?.dnsServers.orEmpty()
        val target = File(rootfs, "etc/resolv.conf")
        val current = runCatching { target.readText() }.getOrNull()
        // b4h1: null while Android reports no server and the file already holds real ones (kept, see resolverUpdate).
        val text = resolverUpdate(current, dns.mapNotNull { it.hostAddress })
        // v2j: rewritten on every path change while engines may be reading it: unchanged = untouched, else an atomic
        // rename (a reader never sees a half-written file).
        if (text != null && current != text) {
            val tmp = File(target.parentFile, "resolv.conf.outlaw-tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) { target.writeText(text); tmp.delete() }
        }
        runCatching { GuestHosts.ensure(rootfs) }
    }

    private fun extractRootfs(archive: File, destination: File) {
        val deferredLinks = mutableListOf<Pair<File, File>>()
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(archive.inputStream()))).use { tar ->
            var entry: TarArchiveEntry? = tar.nextEntry
            while (entry != null) {
                val cleanName = entry.name.removePrefix("./")
                val target = safeChild(destination, cleanName)
                when {
                    entry.isDirectory -> target.mkdirs()
                    entry.isSymbolicLink -> {
                        target.parentFile?.mkdirs()
                        if (target.exists() || java.nio.file.Files.isSymbolicLink(target.toPath())) target.delete()
                        Os.symlink(entry.linkName, target.absolutePath)
                    }
                    entry.isLink -> {
                        target.parentFile?.mkdirs()
                        val linkTarget = safeChild(destination, entry.linkName.removePrefix("./"))
                        if (linkTarget.exists()) {
                            linkTarget.inputStream().use { input -> FileOutputStream(target).use { input.copyTo(it) } }
                        } else {
                            deferredLinks += target to linkTarget
                        }
                    }
                    entry.isFile -> {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { output -> tar.copyTo(output) }
                        runCatching { Os.chmod(target.absolutePath, entry.mode and 0b111111111) }
                    }
                }
                entry = tar.nextEntry
            }
        }
        deferredLinks.forEach { (target, linkTarget) ->
            require(linkTarget.isFile) { "Archive hard-link target is missing" }
            target.parentFile?.mkdirs()
            linkTarget.inputStream().use { input -> FileOutputStream(target).use { input.copyTo(it) } }
            runCatching { Os.chmod(target.absolutePath, android.system.Os.stat(linkTarget.absolutePath).st_mode) }
        }
    }

    private fun extractZstdTar(archive: File, destination: File) {
        val deferredLinks = mutableListOf<Pair<File, File>>()
        TarArchiveInputStream(
            ZstdCompressorInputStream(BufferedInputStream(archive.inputStream())),
        ).use { tar ->
            var entry: TarArchiveEntry? = tar.nextEntry
            while (entry != null) {
                val cleanName = entry.name.removePrefix("./")
                if (cleanName.isNotBlank()) {
                    val target = safeChild(destination, cleanName)
                    when {
                        entry.isDirectory -> target.mkdirs()
                        entry.isSymbolicLink -> {
                            target.parentFile?.mkdirs()
                            if (target.exists() || java.nio.file.Files.isSymbolicLink(target.toPath())) target.delete()
                            Os.symlink(entry.linkName, target.absolutePath)
                        }
                        entry.isLink -> {
                            target.parentFile?.mkdirs()
                            val linkTarget = safeChild(destination, entry.linkName.removePrefix("./"))
                            if (linkTarget.exists()) {
                                linkTarget.inputStream().use { input -> FileOutputStream(target).use { input.copyTo(it) } }
                            } else {
                                deferredLinks += target to linkTarget
                            }
                        }
                        entry.isFile -> {
                            target.parentFile?.mkdirs()
                            // Overlays unpack into the live rootfs, where a path may already be an
                            // absolute guest symlink: writing "through" it resolves against Android's
                            // root (EACCES/ENOENT). Replace the link with the file, as tar does.
                            if (java.nio.file.Files.isSymbolicLink(target.toPath())) target.delete()
                            FileOutputStream(target).use { output -> tar.copyTo(output) }
                            runCatching { Os.chmod(target.absolutePath, entry.mode and 0b111111111) }
                        }
                    }
                }
                entry = tar.nextEntry
            }
        }
        deferredLinks.forEach { (target, linkTarget) ->
            require(linkTarget.isFile) { "Archive hard-link target is missing" }
            target.parentFile?.mkdirs()
            linkTarget.inputStream().use { input -> FileOutputStream(target).use { input.copyTo(it) } }
            runCatching { Os.chmod(target.absolutePath, android.system.Os.stat(linkTarget.absolutePath).st_mode) }
        }
        healAbsoluteGuestLinks(destination)
    }

    /**
     * Absolute guest symlinks (`/usr/local/bin/node -> /usr/local/lib/nodejs/...` in the
     * 24.04 core bundle) point at Android's own root when read from the host. Rewrite
     * them as the equivalent relative links; the bundle file and its checksum are untouched.
     */
    private fun healAbsoluteGuestLinks(targetRootfs: File) {
        HEALED_GUEST_LINK_DIRS.forEach { dir ->
            runCatching { GuestPaths.relativizeAbsoluteLinks(targetRootfs, dir) }
                .onSuccess { if (it > 0) android.util.Log.i("RuntimeInstaller", "Rewrote $it absolute links under /$dir") }
                .onFailure { android.util.Log.w("RuntimeInstaller", "Could not rewrite absolute links under /$dir", it) }
        }
    }

    /** Heals a rootfs extracted by 0.4.0 once, without downloading anything again. */
    private fun healExistingGuestLinksOnce() {
        if (!rootfs.isDirectory || guestLinksHealedMarker.readTextOrNull() == GUEST_LINKS_HEAL_VERSION) return
        healAbsoluteGuestLinks(rootfs)
        runCatching { guestLinksHealedMarker.writeText(GUEST_LINKS_HEAL_VERSION) }
    }

    private fun extractNodeArchive(archive: File, destination: File) {
        val deferredLinks = mutableListOf<Pair<File, File>>()
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(archive.inputStream()))).use { tar ->
            var entry: TarArchiveEntry? = tar.nextEntry
            while (entry != null) {
                val relative = entry.name.removePrefix("./").substringAfter('/', "")
                if (relative.isNotBlank()) {
                    val target = safeChild(destination, relative)
                    when {
                        entry.isDirectory -> target.mkdirs()
                        entry.isSymbolicLink -> {
                            target.parentFile?.mkdirs()
                            if (target.exists() || java.nio.file.Files.isSymbolicLink(target.toPath())) target.delete()
                            Os.symlink(entry.linkName, target.absolutePath)
                        }
                        entry.isLink -> {
                            val relativeLink = entry.linkName.removePrefix("./").substringAfter('/', "")
                            val linkTarget = safeChild(destination, relativeLink)
                            target.parentFile?.mkdirs()
                            if (linkTarget.exists()) {
                                linkTarget.inputStream().use { input -> FileOutputStream(target).use { input.copyTo(it) } }
                            } else {
                                deferredLinks += target to linkTarget
                            }
                        }
                        entry.isFile -> {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { output -> tar.copyTo(output) }
                            runCatching { Os.chmod(target.absolutePath, entry.mode and 0b111111111) }
                        }
                    }
                }
                entry = tar.nextEntry
            }
        }
        deferredLinks.forEach { (target, linkTarget) ->
            require(linkTarget.isFile) { "Node.js archive hard-link target is missing" }
            target.parentFile?.mkdirs()
            linkTarget.inputStream().use { input -> FileOutputStream(target).use { input.copyTo(it) } }
            runCatching { Os.chmod(target.absolutePath, android.system.Os.stat(linkTarget.absolutePath).st_mode) }
        }
    }

    private fun safeChild(root: File, relative: String): File {
        require(relative.isNotBlank() && !relative.startsWith('/')) { "Unsafe archive path" }
        val file = File(root, relative)
        val rootPath = root.canonicalFile.toPath()
        val parentPath = (file.parentFile ?: root).canonicalFile.toPath()
        require(parentPath.startsWith(rootPath)) { "Archive path escapes runtime" }
        return file
    }

    /** Seconds of [downloadBackoffSeconds] are scaled by this; tests shrink it. */
    @androidx.annotation.VisibleForTesting
    internal var retryDelayUnitMs: Long = 1_000L

    /** True when Outlaw's mirror answers 200 for [url] (a HEAD, 10 s): a missing mirror never costs the retry loop. */
    private suspend fun mirrorServes(url: String): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "HEAD"
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.instanceFollowRedirects = true
                connection.responseCode == 200
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
    }


    internal suspend fun downloadVerified(
        url: String,
        destination: File,
        expectedChecksum: String,
        algorithm: String = "SHA-256",
        onStatus: suspend (String) -> Unit = {},
        /** PB2-12: where to fetch again, once, when [url]'s bytes fail [expectedChecksum] (the mirror's upstream). */
        fallbackUrl: String? = null,
        onBytes: suspend (downloaded: Long, total: Long) -> Unit,
    ) {
        destination.parentFile?.mkdirs()
        var current = url
        if (destination.isFile && digest(destination, algorithm).equals(expectedChecksum, ignoreCase = true)) {
            onBytes(destination.length(), destination.length())
            return
        }
        val temporary = File(destination.parentFile, "${destination.name}.part")
        // Slow 4G drops or stalls connections: retry with backoff, resuming the .part with a
        // Range request each time, instead of failing the whole setup step on the first stall.
        var attempt = 1
        while (true) {
            coroutineContext.ensureActive()
            val failure: Throwable = try {
                downloadOnce(current, temporary, onBytes)
                val actual = digest(temporary, algorithm)
                if (actual.equals(expectedChecksum, ignoreCase = true)) {
                    destination.delete()
                    check(temporary.renameTo(destination)) { "Could not finish download" }
                    return
                }
                // A corrupt resumed .part never heals by resuming it: start over from zero.
                temporary.delete()
                if (fallbackUrl != null && current != fallbackUrl) {
                    android.util.Log.w("RuntimeInstaller", "Checksum mismatch from the mirror; fetching from upstream")
                    current = fallbackUrl
                    continue
                }
                IllegalStateException("Downloaded file checksum did not match")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (permanent: DownloadHttpException) {
                if (!permanent.retryable) throw permanent
                permanent
            } catch (io: java.io.IOException) {
                io
            }
            if (attempt >= DOWNLOAD_ATTEMPTS) throw failure
            val waitSeconds = downloadBackoffSeconds(attempt)
            val done = temporary.takeIf(File::isFile)?.length() ?: 0L
            android.util.Log.w("RuntimeInstaller", "Download attempt $attempt/$DOWNLOAD_ATTEMPTS failed at $done bytes: $failure")
            onStatus(str(R.string.rt_install_download_retry, attempt + 1, DOWNLOAD_ATTEMPTS, waitSeconds))
            delay(waitSeconds * retryDelayUnitMs)
            if (done > 0L) onStatus(str(R.string.rt_install_download_resuming, done / 1_048_576.0))
            attempt++
        }
    }

    /** One HTTP transfer into [temporary], resuming from its current length when possible. */
    private suspend fun downloadOnce(
        url: String,
        temporary: File,
        onBytes: suspend (downloaded: Long, total: Long) -> Unit,
    ) {
        var existing = temporary.takeIf(File::isFile)?.length() ?: 0L
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = DOWNLOAD_READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            if (existing > 0L) connection.setRequestProperty("Range", "bytes=$existing-")
            val code = connection.responseCode
            if (code == 416 && existing > 0L) {
                // The .part already holds every byte (killed between the last byte and the
                // rename); the checksum decides, and a bad .part is deleted and refetched.
                return
            }
            if (code !in 200..299) {
                throw DownloadHttpException(
                    str(R.string.rt_install_download_failed_http, code),
                    retryable = code == 408 || code == 429 || code >= 500,
                )
            }
            val resumed = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            if (!resumed) {
                temporary.delete()
                existing = 0L
            }
            val total = connection.contentLengthLong.takeIf { it >= 0L }?.plus(existing) ?: -1L
            connection.inputStream.use { input ->
                FileOutputStream(temporary, resumed).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var downloaded = existing
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        onBytes(downloaded, total)
                    }
                    if (total > 0L && downloaded < total) {
                        throw java.io.EOFException("Connection closed at $downloaded of $total bytes")
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/json")
        check(connection.responseCode in 200..299) { "Request failed with HTTP ${connection.responseCode}" }
        return connection.inputStream.bufferedReader().use { it.readText() }.also { connection.disconnect() }
    }

    private fun digest(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun File.readTextOrNull(): String? = runCatching { readText().trim() }.getOrNull()

    companion object {
        const val AGY_GUEST_PATH = "/root/.local/bin/agy"
        /** v2j: one writer of the shared rootfs's resolv.conf at a time, across every RuntimeInstaller instance. */
        private val RESOLVER_LOCK = Any()
        const val GITHUB_CLI_GUEST_PATH = "/root/.local/bin/gh"
        const val OPENCODE_GUEST_PATH = "/root/.local/bin/opencode"
        const val AGY_TOKEN_GUEST_PATH = "/root/.gemini/antigravity-cli/antigravity-oauth-token"
        /** Present while a base upgrade is between its swap and its commit (minor 5). */
        const val UPGRADE_PENDING_MARK = "ubuntu.upgrade-pending"
        private const val OPENCODE_REPO = "anomalyco/opencode"
        private const val OPENCODE_ASSET = "opencode-linux-arm64.tar.gz"
        const val OPENCODE_VERSION = "1.19.0"
        private const val OPENCODE_RELEASE_URL = "https://github.com/anomalyco/opencode/releases/download/v1.19.0/opencode-linux-arm64.tar.gz"
        private const val OPENCODE_RELEASE_SHA256 = "e9841d43d3e1a8f36ed2691592d3b8b4fb097e606c8b559a277a1b845840e26b"
        private val HEALED_GUEST_LINK_DIRS = listOf("usr/local", "root/.local/bin")
        private const val GUEST_LINKS_HEAL_VERSION = "1"
        internal const val DOWNLOAD_ATTEMPTS = 6
        private const val VERIFY_TIMEOUT_MS = 180_000L
        /** Cursor's arm64 package is about 180 MB (read 2026-10-15); a slow phone link needs time. */
        private const val ACP_INSTALL_TIMEOUT_MS = 30 * 60_000L
        private const val DOWNLOAD_READ_TIMEOUT_MS = 60_000

        /** Seconds to wait before attempt [failedAttempt] + 1: 3, 6, 12, 24, 30, 30… */
        internal fun downloadBackoffSeconds(failedAttempt: Int): Int =
            (3 shl (failedAttempt - 1).coerceIn(0, 4)).coerceAtMost(30)
        private const val GITHUB_CLI_VERSION = "2.100.0"
        private const val GITHUB_CLI_RELEASE_URL = "https://github.com/cli/cli/releases/download/v2.100.0/gh_2.100.0_linux_arm64.tar.gz"
        private const val GITHUB_CLI_RELEASE_SHA256 = "ea4e7a581a32ccad6cc7923cb1576ac5859ba4b9a16ab22eb8f8a96e78e2e961"
        private const val LEGACY_README = "# Pocket Dev project\n\nThis project is managed locally on Android.\n"
        private const val LEGACY_INDEX = "<!doctype html><title>Pocket Dev</title><h1>Hello from Android</h1>\n"
        private const val NODE_VERSION = "v24.19.0"
        private const val LANGUAGE_TOOLS_VERSION = "node-v24.19.0-python3-v1"
        private const val ANDROID_TOOLS_VERSION = "sdk36-build-tools35-gradle8.14.3-maven-2026.09"
        private const val ANDROID_ASSET_BASE = "https://appdevforall.org/dev-assets/debug"
        private const val ANDROID_SDK_URL = "$ANDROID_ASSET_BASE/android-sdk-arm64-v8a.zip"
        private const val ANDROID_SDK_SHA256 = "bfe5bc940a7ede14735817a40962256666ce4152b9f3135f34a4ab9bccb87c3f"
        private const val ANDROID_GRADLE_URL = "$ANDROID_ASSET_BASE/gradle-8.14.3-bin.zip"
        private const val ANDROID_GRADLE_SHA256 = "8e228b640319a7c739c0a93d002facdeb08e8f3ba394d57d74ee355a5e93072c"
        private const val ANDROID_MAVEN_URL = "$ANDROID_ASSET_BASE/localMvnRepository.zip"
        private const val ANDROID_MAVEN_SHA256 = "3ba89892b43377d60743568d1b9004f172c2eab75dac059064f82dec497819f9"
        private const val ANDROID_AAPT2_PROPERTY = "android.aapt2FromMavenOverride"
        private const val GRADLE_JVMARGS_PROPERTY = "org.gradle.jvmargs"
        private const val GRADLE_WORKERS_PROPERTY = "org.gradle.workers.max"
        private const val GRADLE_DAEMON_PROPERTY = "org.gradle.daemon"
        private const val GRADLE_PARALLEL_PROPERTY = "org.gradle.parallel"
        private const val KOTLIN_EXECUTION_PROPERTY = "kotlin.compiler.execution.strategy"
        private val MANAGED_ANDROID_GRADLE_PROPERTIES = setOf(
            ANDROID_AAPT2_PROPERTY,
            GRADLE_JVMARGS_PROPERTY,
            GRADLE_WORKERS_PROPERTY,
            GRADLE_PARALLEL_PROPERTY,
            GRADLE_DAEMON_PROPERTY,
            KOTLIN_EXECUTION_PROPERTY,
        )
        private const val ANDROID_AAPT2_GUEST_PATH = "/root/android-sdk/build-tools/35.0.0/aapt2"
        private const val ANDROID_AAPT2_HOST_PATH = "root/android-sdk/build-tools/35.0.0/aapt2"
        private val CLAUDE_VERSION_PATTERN = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        /** Pinned DeepSeek Harness release installed via npm inside the guest (verified 2026-09-06). */
        const val DSH_VERSION = "0.1.2-rc.1"
        /** PB2-4: the Gradle init script for Android builds (was the upstream `pocketdev-android.gradle`). */
        const val ANDROID_INIT_SCRIPT_NAME = "outlaw-android.gradle"
        const val LEGACY_ANDROID_INIT_SCRIPT_NAME = "pocketdev-android.gradle"
        /** PB2-13: downloads kept in runtime-downloads that are not the Linux runtime (rootfs). */
        private val NON_ROOTFS_DOWNLOAD_PREFIXES = listOf(
            "opencode-", "claude-", "antigravity-", "gh-", "composer",
            "pocketdev-claude-", "pocketdev-python-", "pocketdev-android-", "pocketdev-dsh-",
        )
        private const val DSH_ANDROID_COMPATIBILITY_VERSION = "copyfile-excl-v1"
        /** Upstream Ubuntu 20.04.5 core (EOL): still unpacked by the offline flavour; existing installs keep it. */
        private val CORE_BUNDLE_FOCAL = RuntimeBundle(
            label = "Core",
            fileName = "pocketdev-core-arm64-2026.09.5.tar.zst",
            sha256 = "df0cf7251c74f82d424231e3804114a4ca66b16130eea9abab11e220dc7ac012",
            compressedBytes = 72_185_773L,
            uncompressedBytes = 369_172_480L,
        )

        /**
         * Our own Ubuntu 24.04.5 LTS core (scripts/runtime-bundles/build-core-qemu.sh): Git 2.43, curl,
         * Node.js 24.19.0, apt without translations, no docs; hosted next to the APK.
         */
        private val CORE_BUNDLE_NOBLE = RuntimeBundle(
            label = "Core",
            fileName = "outlaw-core-arm64-2026.10.1.tar.zst",
            sha256 = "3703e2ea428e634974a121123efbc40e98f9322e756ba2a35bfeb85dff6facb6",
            compressedBytes = 73_519_889L,
            baseUrl = BuildConfig.CORE_RELEASE_BASE_URL,
            uncompressedBytes = 397_639_680L,
        )
        const val CLAUDE_BUNDLED_VERSION = "2.1.263"
        private const val CLAUDE_GUEST_PATH = "/usr/local/bin/claude"
        private val CLAUDE_BUNDLE = RuntimeBundle(
            label = "Claude Code",
            fileName = "pocketdev-claude-arm64-2026.09.1.tar.zst",
            sha256 = "0f68e15630e8c0fc941afe3f61ab5a3eb4407b334018de6dbdabfa5eca627724",
            compressedBytes = 75_289_800L,
            uncompressedBytes = 215_224_320L,
        )
        private val PYTHON_BUNDLE = RuntimeBundle(
            label = "Python",
            fileName = "pocketdev-python-arm64-2026.09.2.tar.zst",
            sha256 = "6b3f56f7743fec142bc045db3ea561ee83fe89af87c2799165ef60351164ef85",
            compressedBytes = 55_419_626L,
            uncompressedBytes = 248_463_360L,
        )
        private val ANDROID_BUNDLE = RuntimeBundle(
            label = "Android",
            fileName = "pocketdev-android-arm64-2026.09.1.tar.zst",
            sha256 = "01bea058ebcb17416d1eb08c0211b3782da3228eb3c8348eb3719f2d61dd3ec6",
            compressedBytes = 569_652_007L,
            uncompressedBytes = 890_036_224L,
        )
        private val DSH_BUNDLE = RuntimeBundle(
            label = "DeepSeek Harness",
            fileName = "pocketdev-dsh-arm64-2026.09.1.tar.zst",
            sha256 = "88e6a23ba74e1cd74a2c923b7e0d6bd78ba4b7e5f8a9b649f12bf4ffe158cce5",
            compressedBytes = 27_752_194L,
            uncompressedBytes = 293_228_544L,
        )
        private val NOBLE_PYTHON_PACKAGES = listOf("python3", "python3-pip", "python3-venv")
        private const val MAX_TERMINAL_LINE = 500
        private const val MAX_COLLECTED_OUTPUT = 24_000
        private const val MAX_PROCESS_OUTPUT_BYTES = 256 * 1024
        private val ANSI_ESCAPE = Regex("\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007]*(?:\\u0007|\\u001B\\\\))")
    }
}

internal object RuntimeBundleUrls {
    /**
     * Lane B: picks Outlaw's mirror ([BuildConfig.RUNTIME_MIRROR_BASE_URL]) when it serves [fileName], else the
     * upstream release ([BuildConfig.RUNTIME_RELEASE_BASE_URL]). Both carry the same sha256-pinned bytes.
     */
    suspend fun runtimeBundleUrl(
        fileName: String,
        serves: suspend (String) -> Boolean,
        mirrorBase: String = BuildConfig.RUNTIME_MIRROR_BASE_URL,
        upstreamBase: String = BuildConfig.RUNTIME_RELEASE_BASE_URL,
    ): String {
        val mirror = "$mirrorBase/$fileName"
        return if (mirrorBase.startsWith("https://") && serves(mirror)) mirror else "$upstreamBase/$fileName"
    }
}
