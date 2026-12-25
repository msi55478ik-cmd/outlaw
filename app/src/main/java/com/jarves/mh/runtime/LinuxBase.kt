package com.jarves.mh.runtime

import java.io.File

/**
 * The Linux bases Outlaw knows how to run (0.4 L6). Ubuntu 20.04 reached the end of standard support on
 * 2025-05-29, so new installs get [CURRENT]; a 20.04 install keeps working and is offered an opt-in
 * upgrade (fresh rootfs swap that keeps the Linux home, the agents and global npm tools, with rollback).
 */
enum class LinuxBase(
    /** Content of `/.pocket-rootfs-version` written by that base's core bundle. */
    val rootfsVersion: String,
    /** `/.pocket-core-tools-version` values accepted for this base. */
    val coreToolsVersions: Set<String>,
    /** `/.pocket-system-upgrade-version` meaning "apt maintenance already done" on this base. */
    val systemUpgradeVersion: String,
    /** Short name shown to the person (not translated: a product name). */
    val displayName: String,
    /** Python minor version apt/our bundle ships on this base (paths under /usr/lib/pythonX.Y). */
    val pythonVersion: String,
    /** End of standard security support, ISO date. */
    val supportEnds: String,
) {
    FOCAL(
        rootfsVersion = "ubuntu-20.04.5-arm64",
        coreToolsVersions = setOf("core-bundle-2026.09.5", "core-bundle-2026.09.4"),
        systemUpgradeVersion = "ubuntu-maintenance-v1",
        displayName = "Ubuntu 20.04",
        pythonVersion = "3.8",
        supportEnds = "2025-05-29",
    ),
    NOBLE(
        rootfsVersion = "ubuntu-24.04.5-arm64",
        coreToolsVersions = setOf("core-bundle-2026.10.1"),
        systemUpgradeVersion = "ubuntu-maintenance-v2",
        displayName = "Ubuntu 24.04 LTS",
        pythonVersion = "3.12",
        supportEnds = "2029-05-31",
    ),
    ;

    val isCurrent: Boolean get() = this == CURRENT

    companion object {
        val CURRENT: LinuxBase = NOBLE

        fun fromRootfsMarker(marker: String?): LinuxBase? = entries.firstOrNull { it.rootfsVersion == marker?.trim() }
    }
}

/** What [RuntimeInstaller.ensureInstalled] must do with the Linux root it finds. */
sealed interface RootfsPlan {
    /** A known base with an intact layout: keep it (a 20.04 install is NOT forced to move). */
    data class Keep(val base: LinuxBase) : RootfsPlan

    /** Nothing usable on disk: unpack [base] (always the current one). */
    data class FreshInstall(val base: LinuxBase) : RootfsPlan

    /** A broken or unknown root: rebuild on [base] (current), keeping the Linux home and carried tools. */
    data class Rebuild(val base: LinuxBase) : RootfsPlan
}

/** Pure decisions about the Linux base, unit-tested without Android. */
object LinuxBasePlanner {
    fun plan(
        rootfsExists: Boolean,
        layoutIntact: Boolean,
        bashPresent: Boolean,
        rootfsMarker: String?,
        freshBase: LinuxBase = LinuxBase.CURRENT,
    ): RootfsPlan {
        if (!rootfsExists) return RootfsPlan.FreshInstall(freshBase)
        val base = LinuxBase.fromRootfsMarker(rootfsMarker)
        return if (base != null && layoutIntact && bashPresent) RootfsPlan.Keep(base) else RootfsPlan.Rebuild(freshBase)
    }

    /**
     * An installed, working older base can move to [LinuxBase.CURRENT] when the person asks (never on its
     * own). The offline flavour embeds no 24.04 bundle and cannot download one, so it is never offered there.
     */
    fun upgradeAvailable(installed: Boolean, rootfsMarker: String?, canDownload: Boolean = true): Boolean {
        val base = LinuxBase.fromRootfsMarker(rootfsMarker) ?: return false
        return installed && canDownload && !base.isCurrent
    }

    fun coreToolsSupported(base: LinuxBase?, coreToolsMarker: String?): Boolean =
        base != null && coreToolsMarker?.trim() in base.coreToolsVersions

    /** apt maintenance is needed only when this base's own marker is missing. */
    fun maintenanceNeeded(base: LinuxBase?, systemUpgradeMarker: String?): Boolean =
        base == null || systemUpgradeMarker?.trim() != base.systemUpgradeVersion

    /**
     * Bytes that must be free before an upgrade starts: the download, the unpacked new root next to the old
     * one while both exist, and a margin for apt re-installing stacks.
     */
    fun requiredFreeBytes(compressedBytes: Long, uncompressedBytes: Long): Long =
        compressedBytes + uncompressedBytes + uncompressedBytes / 5 + 150L * 1024 * 1024

    /**
     * Dev stacks to re-apply after a base swap: dpkg/our-overlay stacks live in the replaced system tree,
     * so they must be installed again for the new base. WEB comes with the core bundle; ANDROID lives in
     * the carried Linux home (/root/android-sdk, /opt) and keeps working.
     */
    fun stacksToReapply(previouslyInstalled: Set<String>): List<String> =
        listOf("PYTHON", "CPP", "PHP").filter { it in previouslyInstalled }
}

/**
 * Paths carried from the old Linux root into a freshly unpacked one (relative to the root). The Linux home
 * holds the agy/OpenCode/gh binaries and the agy login (~/.gemini, ~/.local), the Android SDK and the
 * person's own dotfiles; projects live outside the root entirely (bound at /workspace from app storage).
 */
object RootfsCarryOver {
    /** Always carried when present in the old root. */
    val STATIC_PATHS: List<String> = listOf(
        "root",
        "opt",
        "usr/local/lib/dsh",
        "usr/local/bin/dsh",
        "usr/local/bin/claude",
        "usr/local/lib/claude",
        ".pocket-agy-version",
        ".pocket-opencode-version",
        ".pocket-github-cli-version",
        ".pocket-claude-version",
        ".pocket-dsh-version",
        ".pocket-dsh-android-compat-version",
    )

    /** npm's own modules come with the new core bundle and must not be replaced by the old copies. */
    private val NODE_OWN_MODULES = setOf("npm", "corepack")

    /**
     * Full carry list for one swap: [STATIC_PATHS] plus the person's global npm packages and their
     * `/usr/local/bin` launchers, but only when both roots run the same Node.js build (native addons).
     */
    fun paths(oldRoot: File, newRoot: File): List<String> = buildList {
        addAll(STATIC_PATHS.filter { exists(File(oldRoot, it)) })
        val oldNode = nodeDirName(oldRoot)
        val newNode = nodeDirName(newRoot)
        if (oldNode != null && oldNode == newNode) {
            val modules = "usr/local/lib/nodejs/$oldNode/lib/node_modules"
            File(oldRoot, modules).listFiles().orEmpty()
                .map { it.name }
                .filter { it !in NODE_OWN_MODULES && !it.startsWith(".") }
                .filterNot { exists(File(newRoot, "$modules/$it")) }
                .sorted()
                .forEach { add("$modules/$it") }
            File(oldRoot, "usr/local/bin").listFiles().orEmpty()
                .filter { isSymlink(it) && !exists(File(newRoot, "usr/local/bin/${it.name}")) }
                .filter { "usr/local/bin/${it.name}" !in STATIC_PATHS }
                .map { "usr/local/bin/${it.name}" }
                .sorted()
                .forEach { add(it) }
        }
    }

    /** `node-v24.19.0-linux-arm64` behind `/usr/local/lib/nodejs/current`, or null. */
    fun nodeDirName(root: File): String? {
        val current = File(root, "usr/local/lib/nodejs/current")
        return runCatching { java.nio.file.Files.readSymbolicLink(current.toPath()).toString() }
            .getOrNull()
            ?.trimEnd('/')
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
    }

    internal fun exists(file: File): Boolean = file.exists() || isSymlink(file)

    internal fun isSymlink(file: File): Boolean = java.nio.file.Files.isSymbolicLink(file.toPath())
}
