package com.jarves.mh.outlaw.engine

import kotlinx.coroutines.flow.StateFlow

/**
 * 2.2 « connecté à tout » (Guest 11:55Z): a creative engine Outlaw runs itself inside its Linux (PRoot), headless, on
 * demand — Blender today ([com.jarves.mh.outlaw.tool.builtin.BlenderEngine]), Godot next (lane 21fcff92 can implement
 * the same contract). The engine is installed by a tap (download, never in the APK), started when an agent first needs
 * it, kept warm while a mission runs and stopped when idle. Files an engine makes for another engine go through the
 * project's [HANDOFF_DIR].
 */
interface LocalEngine {
    /** Stable id (« blender », « godot »). */
    val id: String

    /** Install state for the Réglages card: size, free space, progress, error. */
    val install: StateFlow<LocalEngineInstall>

    /** Re-reads whether the engine is installed (and its version). */
    suspend fun refresh(): LocalEngineInstall

    /** Starts the download and install (no-op while one runs). */
    fun startInstall()

    /** Stops a running install (the next attempt repairs a half-done one first). */
    fun cancelInstall()

    /** Stops the engine's process now (it starts again on the next use). */
    suspend fun stop()

    companion object {
        /** Project folder where one engine leaves assets for another (Blender → .glb → Godot), and the 3D view reads. */
        const val HANDOFF_DIR = "asset_handoff"
    }
}

/** What the install card shows. Sizes in MB (10^6 bytes). */
sealed interface LocalEngineInstall {
    /** Outlaw's Linux environment is not installed: nothing to install into yet. */
    data object NoLinux : LocalEngineInstall
    data object Checking : LocalEngineInstall
    data class NotInstalled(val downloadMb: Long, val installedMb: Long, val freeMb: Long) : LocalEngineInstall
    data class NoSpace(val needMb: Long, val freeMb: Long) : LocalEngineInstall
    /** [progress] 0..1 (download is the first half, unpacking/configuring the second); null while it is unknown. */
    data class Installing(val progress: Float?, val step: Step) : LocalEngineInstall {
        enum class Step { PREPARE, DOWNLOAD, INSTALL }
    }
    data class Installed(val version: String) : LocalEngineInstall
    data class Failed(val detail: String) : LocalEngineInstall
}
