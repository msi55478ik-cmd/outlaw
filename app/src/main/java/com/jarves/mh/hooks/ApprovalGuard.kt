package com.jarves.mh.hooks

import com.jarves.mh.tools.HookEvent
import com.jarves.mh.tools.HookRule
import java.io.File
import org.json.JSONObject

/**
 * FL4 R4-M4: the approval guard checked before every agy launch.
 *
 * The person's choice ("Demander avant les commandes") lives app-side: in the app's private files
 * ([appModeFile], 0.4.1 m12), mirrored in the Linux HOME at [MODE_DIR]/<slug>, where no git checkout,
 * pull, stash or reset of the project can touch it. The project's
 * `.agents/hooks.json` entry and `/root/.outlaw/approval-hook.sh` are only its installation: [ensure] rewrites
 * the script when it differs from this build's [ApprovalProtocol.SCRIPT] (an app update refreshes it), puts the
 * managed PreToolUse hook back when it is missing or altered, and re-reads both. A failure means the turn must
 * not start.
 */
object ApprovalGuard {
    const val MODE_DIR = ".outlaw/approval-mode"

    sealed interface Status {
        /** Approval mode is off for this project: nothing to check. */
        data object Off : Status
        data object Intact : Status
        /** Something was missing or stale and has been put back; [what] lists it for the log. */
        data class Repaired(val what: List<String>) : Status
        data class Failed(val reason: String) : Status
    }

    fun modeFile(home: File, slug: String) = File(home, "$MODE_DIR/$slug")

    fun projectFile(projectDir: File) = File(projectDir, ".agents/hooks.json")

    /** hooks.json, or null when it exists but is not JSON (a merge conflict): never overwrite that. */
    private fun strictRead(file: File): JSONObject? {
        val text = file.takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() } ?: return JSONObject()
        return runCatching { JSONObject(text) }.getOrNull()
    }

    /**
     * Critic 5 m12: the app-private record of the person's choice ("on" / "off"), in the app's own
     * files, outside Linux: an approved `rm -rf ~/.outlaw` or a rootfs repair cannot turn approvals off.
     * The Linux flag ([modeFile]) is only a mirror, put back by [ensure].
     */
    fun appModeFile(appDir: File, slug: String) = File(appDir, slug)

    /** Records the person's choice: app-side in [appDir] when given (the source of truth), and the Linux mirror. */
    fun setWanted(home: File?, slug: String, wanted: Boolean, appDir: File? = null) {
        if (appDir != null) {
            val f = appModeFile(appDir, slug)
            f.parentFile?.mkdirs()
            f.writeText(if (wanted) "on\n" else "off\n")
            if (home != null) runCatching { mirror(home, slug, wanted) }
        } else if (home != null) {
            mirror(home, slug, wanted)
        }
    }

    private fun mirror(home: File, slug: String, wanted: Boolean) {
        val f = modeFile(home, slug)
        if (wanted) { f.parentFile?.mkdirs(); f.writeText("on\n") } else f.delete()
    }

    /**
     * Whether the person wants approvals here. With [appDir] the app-side record decides; a record that
     * exists but cannot be read counts as on (fail closed). Without a record yet (0.4.0 kept the choice in
     * Linux), the Linux flag or a 0.4.0-rc1 managed hook in hooks.json is migrated once.
     */
    fun isWanted(home: File?, projectDir: File, slug: String, appDir: File? = null): Boolean {
        if (appDir != null) {
            val record = appModeFile(appDir, slug)
            if (record.exists()) return runCatching { record.readText().trim() }.getOrNull() != "off"
            // A2: no record yet is the 0.5 default (« Demander » asks), never "off". 0.4 wrote "off" here for every new
            // project, which silently turned approvals off; the record is only a mirror of the project's 0.5 mode now.
            val was = ApprovalDefaults.NEW_PROJECT_MODE.approvalHook || (home != null && linuxWanted(home, projectDir, slug, migrate = false))
            runCatching { setWanted(home, slug, was, appDir) }
            return was
        }
        return home != null && linuxWanted(home, projectDir, slug, migrate = true)
    }

    private fun linuxWanted(home: File, projectDir: File, slug: String, migrate: Boolean): Boolean {
        if (modeFile(home, slug).isFile) return true
        val legacy = runCatching { HooksJson.read(projectFile(projectDir).takeIf { it.isFile }?.readText()).has(ApprovalProtocol.HOOK_NAME) }
            .getOrDefault(false)
        if (legacy && migrate) runCatching { mirror(home, slug, true) }
        return legacy
    }

    fun expectedRule(slug: String) = HookRule(
        id = "",
        event = HookEvent.PRE_TOOL_USE,
        matcher = "*",
        command = ApprovalProtocol.hookCommand(slug),
        timeoutSeconds = ApprovalProtocol.HANDLER_TIMEOUT_SECONDS,
    )

    /** What is wrong with the installation, empty when intact. */
    fun problems(home: File, projectDir: File, slug: String): List<String> = buildList {
        val script = File(home, ApprovalProtocol.HOME_SCRIPT)
        if (!script.isFile) add("script missing")
        else if (runCatching { script.readText() }.getOrNull() != ApprovalProtocol.SCRIPT) add("script outdated or altered")
        if (!File(home, ApprovalProtocol.HOME_DIR).isDirectory) add("approvals folder missing")
        val root = runCatching { strictRead(projectFile(projectDir)) }.getOrNull()
        if (root == null) { add("hooks.json is not valid JSON"); return@buildList }
        val managed = HooksJson.rules(root, "p").filter { it.managed }
        val want = expectedRule(slug)
        val ok = managed.size == 1 && managed[0].let {
            it.enabled && it.event == want.event && it.matcher == want.matcher && it.command == want.command &&
                it.timeoutSeconds >= want.timeoutSeconds
        }
        if (!ok) add(if (managed.isEmpty()) "hook missing from hooks.json" else "hook altered in hooks.json")
    }

    /** Writes the script, the folder and the managed hook. [save] writes hooks.json (and keeps it out of git). */
    fun install(home: File, projectDir: File, slug: String, save: (File, JSONObject) -> Unit) {
        val script = File(home, ApprovalProtocol.HOME_SCRIPT)
        if (!script.isFile || script.readText() != ApprovalProtocol.SCRIPT) {
            script.parentFile?.mkdirs()
            val tmp = File(script.parentFile, ".approval-hook.sh.tmp")
            tmp.writeText(ApprovalProtocol.SCRIPT)
            if (!tmp.renameTo(script)) { script.writeText(ApprovalProtocol.SCRIPT); tmp.delete() }
        }
        script.setExecutable(true, false)
        File(home, ApprovalProtocol.HOME_DIR).mkdirs()
        val file = projectFile(projectDir)
        val root = strictRead(file) ?: error("hooks.json is not valid JSON; not overwritten")
        if (problems(home, projectDir, slug).any { "hooks.json" in it }) {
            root.remove(ApprovalProtocol.HOOK_NAME)
            HooksJson.addAsHook(root, "p", ApprovalProtocol.HOOK_NAME, expectedRule(slug))
            save(file, root)
        }
    }

    /**
     * A2: the project's 0.5 mode ([ProjectApprovalMode], from ProjectSettingsRepository — the ONLY source) written to
     * the app-side record and the Linux flag, which are only its mirror for the hook script.
     */
    fun mirrorMode(home: File?, slug: String, mode: ProjectApprovalMode, appDir: File?) = setWanted(home, slug, mode.approvalHook, appDir)

    /**
     * A2: the check before an agy launch, driven by the project's 0.5 [mode]. The mirror is rewritten first; a mode
     * that asks always checks the installation, even when the mirror cannot be written (fail closed). Never throws.
     */
    fun ensure(home: File?, projectDir: File, slug: String, mode: ProjectApprovalMode, appDir: File?, save: (File, JSONObject) -> Unit): Status {
        if (home == null) return Status.Off
        runCatching { mirrorMode(home, slug, mode, appDir) }
        if (!mode.approvalHook) return Status.Off
        return ensureWanted(home, projectDir, slug, appDir, save)
    }

    /** The check before an agy launch. Never throws. */
    fun ensure(home: File?, projectDir: File, slug: String, appDir: File? = null, save: (File, JSONObject) -> Unit): Status {
        if (home == null) return Status.Off
        // m12: with the app-side record, an unreadable state is "on" (fail closed), never "off".
        if (!runCatching { isWanted(home, projectDir, slug, appDir) }.getOrDefault(appDir != null)) return Status.Off
        return ensureWanted(home, projectDir, slug, appDir, save)
    }

    private fun ensureWanted(home: File, projectDir: File, slug: String, appDir: File?, save: (File, JSONObject) -> Unit): Status {
        // m12: the Linux mirror deleted from inside Linux is put back, and logged as a repair.
        val mirrorLost = appDir != null && !modeFile(home, slug).isFile
        if (mirrorLost) runCatching { mirror(home, slug, true) }
        val before = runCatching { problems(home, projectDir, slug) }.getOrElse { listOf(it.message.orEmpty()) } +
            listOfNotNull("approval flag missing in Linux".takeIf { mirrorLost })
        if (before.isEmpty()) return Status.Intact
        val err = runCatching { install(home, projectDir, slug, save) }.exceptionOrNull()
        val after = runCatching { problems(home, projectDir, slug) }.getOrElse { listOf(it.message.orEmpty()) }
        return when {
            after.isEmpty() -> Status.Repaired(before)
            else -> Status.Failed((after + listOfNotNull(err?.message)).joinToString("; "))
        }
    }
}
