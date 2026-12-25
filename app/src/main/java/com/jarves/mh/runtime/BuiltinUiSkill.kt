package com.jarves.mh.runtime

import java.io.File
import java.io.InputStream

/**
 * 0.2.6 item 4: flawless-ui-ux (github.com/smokeeaasd/flawless-ui-ux 1.0.0, commit 82d9355, MIT — see
 * THIRD_PARTY_NOTICES) ships inside Outlaw as a built-in UI/UX skill. The APK carries an unmodified offline copy
 * (assets `outlaw/skills/builtin/flawless-ui-ux/`); before an engine starts, it is copied into that engine's own skill
 * folder in Outlaw's Linux — the user-level folders flawless-ui-ux's own installer names (src/install.js), and for
 * Antigravity the folder Outlaw already uses ([AgyBundledSkills.GLOBAL_DIR]). Nothing is downloaded at run time.
 *
 * Ours carries a [MARKER] file with the app version: a folder without it is the person's own copy and is never
 * touched; a link anywhere on the way is never followed. NOT verified on a phone: each CLI picking it up.
 */
object BuiltinUiSkill {
    const val NAME = "flawless-ui-ux"
    const val ASSET = "outlaw/skills/builtin/$NAME"
    const val MARKER = ".outlaw-builtin"

    /** Engine id → its skill folder under the Linux home (/root), in the order they are written. */
    val TARGETS: Map<String, String> = linkedMapOf(
        "claude-code" to ".claude/skills",
        "codex" to ".codex/skills",
        "gemini" to ".gemini/skills",
        "antigravity" to AgyBundledSkills.GLOBAL_DIR,
        "opencode" to ".config/opencode/skills",
        "cursor" to ".cursor/skills",
        "copilot" to ".copilot/skills",
        "deepseek-harness" to ".dsh/skills",
        "hermes" to ".hermes/skills",
        "openclaw" to ".openclaw/skills",
    )

    /**
     * Puts the skill into [only]'s folders under [home] when ours is missing or from another [version]; returns the
     * engines written. [list] lists an asset folder (empty = a file), [open] opens an asset file.
     */
    @Synchronized
    fun ensure(home: File, version: String, list: (String) -> List<String>, open: (String) -> InputStream?, only: Collection<String> = TARGETS.keys): List<String> {
        val written = ArrayList<String>()
        for ((engine, folder) in TARGETS) {
            if (engine !in only) continue
            val ok = runCatching {
                val dest = File(home, "$folder/$NAME")
                if (linkOnTheWay(home, dest)) return@runCatching false
                val marker = File(dest, MARKER)
                if (dest.exists() && !marker.isFile) return@runCatching false
                if (marker.isFile && marker.readText() == version) return@runCatching false
                val tmp = File(dest.parentFile, ".$NAME.tmp")
                com.jarves.mh.outlaw.ux.SystemSkills.removeTree(tmp)
                if (!copy(ASSET, tmp, list, open) || !File(tmp, "SKILL.md").isFile) { com.jarves.mh.outlaw.ux.SystemSkills.removeTree(tmp); return@runCatching false }
                File(tmp, MARKER).writeText(version)
                com.jarves.mh.outlaw.ux.SystemSkills.removeTree(dest)
                tmp.renameTo(dest)
            }.getOrDefault(false)
            if (ok) written += engine
        }
        return written
    }

    /** For a running app: the Linux home of [rootfs], the APK's assets, this app version. */
    fun forGuest(context: android.content.Context, rootfs: File, only: Collection<String>): List<String> = runCatching {
        val assets = context.assets
        ensure(
            File(rootfs, "root"), com.jarves.mh.BuildConfig.VERSION_CODE.toString(),
            { a -> runCatching { assets.list(a)?.toList() }.getOrNull().orEmpty() },
            { a -> runCatching { assets.open(a) }.getOrNull() },
            only,
        )
    }.getOrDefault(emptyList())

    private fun copy(asset: String, dest: File, list: (String) -> List<String>, open: (String) -> InputStream?): Boolean {
        val children = list(asset)
        if (children.isEmpty()) {
            val input = open(asset) ?: return false
            dest.parentFile?.mkdirs()
            input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
            return true
        }
        dest.mkdirs()
        return children.all { copy("$asset/$it", File(dest, it), list, open) }
    }

    /** True when [home] itself or any level from it down to [target] is a symbolic link. */
    private fun linkOnTheWay(home: File, target: File): Boolean {
        var f: File? = target
        while (f != null) {
            if (java.nio.file.Files.isSymbolicLink(f.toPath())) return true
            if (f.absolutePath == home.absolutePath) return false
            f = f.parentFile
        }
        return false
    }
}
