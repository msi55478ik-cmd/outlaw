package com.jarves.mh.runtime.acp

import com.jarves.mh.model.AgentKind
import java.io.File
import org.json.JSONObject

/**
 * Lane v22-gem (Guest, 2026-10-26 11:04: « Pourquoi on ne mettrai pas aussi gemini cli dans la liste des moteurs »):
 * Google's Gemini CLI as an ACP engine, on the same path as Cursor, Copilot, Hermes Agent and OpenClaw
 * (AcpRuntimeBridge, AcpPermissionGate, AcpUnaskedToolGuard).
 *
 * Why ACP and not its headless mode: `gemini -p … --output-format stream-json` streams no thinking, cannot ask for an
 * approval (only --approval-mode yolo/auto_edit/plan) and reports tokens summed over every model call of the turn, which
 * is not the context size. `gemini --acp` streams thinking, text and tool calls, asks before each write or command with
 * the diff, takes MCP servers in session/new, lists its models, and sends `usage_update {used, size}`: the context of its
 * last model call over the model's window, both from the CLI itself (the pill's real numbers).
 *
 * Everything below was checked on Gemini CLI 0.65.0 (npm latest on 2026-10-26) run on the build box against a scripted
 * stand-in for the Gemini API (the box's key had no quota left): captures in the lane's MY/captures, fixtures in
 * app/src/test/resources/gemini/. Not run on a phone (arm64 PRoot) yet.
 *
 * Install: the npm tarball has no dependencies (everything is in its bundle/; the optional native modules, keytar and
 * node-pty, are skipped), so it is downloaded once, checked against the sha256 below and installed offline with the
 * guest's shared Node (v24.19.0; the package needs >= 20) into an Outlaw-owned versioned folder.
 */
object AcpEngineGemini {
    const val VERSION = "0.65.0"
    /** sha256 of registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.65.0.tgz (20,872,982 B), computed 2026-10-26. */
    const val TARBALL_SHA256 = "97f1f7f1e7e189054d27edfb9c62c6a45cec15b678840dfdde3c0ccd87fab376"
    const val TARBALL_URL = "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-$VERSION.tgz"
    private const val DIR = "/opt/outlaw/gemini-cli/$VERSION"
    const val BIN = "$DIR/bin/gemini"

    /**
     * The CLI's own home (GEMINI_CLI_HOME): its settings, sessions and policy live here, away from /root/.gemini, which
     * Antigravity (agy) uses for its own config (mcp_config.json).
     */
    const val HOME = "/root/.outlaw/gemini-cli"
    const val KEY_ENV = "GEMINI_API_KEY"
    const val POLICY_FILE = "$HOME/outlaw-policy.toml"

    /**
     * Critic R1 M1: the CLI's system settings and system defaults normally come from /etc/gemini-cli, which an agent
     * running as root in the guest could write (system settings win over Outlaw's user settings). Both paths are moved
     * to Outlaw's own files, rewritten before every launch.
     */
    const val SYSTEM_SETTINGS_FILE = "$HOME/system-settings.json"
    const val SYSTEM_DEFAULTS_FILE = "$HOME/system-defaults.json"

    /** Critic N4: user-tier folders the CLI would load (extensions, policies), emptied before every launch. */
    val CLEARED_DIRS: List<String> = listOf("${HOME.removePrefix("/root/")}/.gemini/extensions", "${HOME.removePrefix("/root/")}/.gemini/policies")

    /** The CLI's trusted-folder list (under GEMINI_CLI_HOME): emptied before every launch, so no folder is ever trusted. */
    const val TRUSTED_FOLDERS_FILE = "$HOME/.gemini/trustedFolders.json"

    /** Critic R1 S1: the CLI ignores --admin-policy when this guest folder holds any .toml (not movable by env). */
    const val SYSTEM_POLICIES_DIR = "/etc/gemini-cli/policies"

    /** The CLI's « auto » entry: no -m flag, the CLI routes between its models itself. */
    const val AUTO_MODEL = "auto"

    /**
     * The model ids `session/new` listed (models.availableModels, Gemini CLI 0.65.0, captured 2026-10-26), in its order.
     * The picker shows these ids as they are; the chosen one goes on the launch line as `-m <id>`.
     */
    val MODELS: List<String> = listOf(
        AUTO_MODEL,
        "gemini-3.1-pro-preview-customtools",
        "gemini-3-flash-preview",
        "gemini-2.5-pro",
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
    )

    /**
     * B4.4 gap #6: Outlaw's Plan is read-only, so the CLI's plan file and exit_plan_mode are refused; the plan is the
     * answer itself (the person runs it with « Exécuter ce plan »).
     */
    const val PLAN_TURN_NOTE: String = "[Outlaw plan mode] Read only: do not write any file (no plan file) and do not call " +
        "exit_plan_mode. Read what you need, then answer with the full plan itself as numbered steps in this reply."

    /** The tools Gemini CLI reports as ACP kind `search` that only read inside the workspace (captured 0.65.0). */
    val READ_ONLY_TOOLS: Set<String> = setOf("list_directory", "glob", "grep_search", "read_many_files")

    /**
     * Admin-tier policy (`--admin-policy`, the CLI's highest tier): every tool asks, so its request reaches Outlaw's gate
     * (which answers by the project's level), except the workspace read tools. UI-only tools are refused: update_topic
     * would otherwise run unasked, and plan mode is Outlaw's to set (session/set_mode), not the model's.
     */
    val POLICY: String = """
        # Outlaw (generated): every Gemini CLI tool asks through Outlaw's approval gate, except workspace reads.
        [[rule]]
        toolName = "*"
        decision = "ask_user"
        priority = 900

        [[rule]]
        toolName = "run_shell_command"
        decision = "ask_user"
        priority = 980

        [[rule]]
        toolName = ["read_file", "read_many_files", "list_directory", "glob", "grep_search"]
        decision = "allow"
        priority = 950

        [[rule]]
        toolName = ["update_topic", "enter_plan_mode", "exit_plan_mode"]
        decision = "deny"
        priority = 990

        # Plan stays read-only: in plan mode nothing that writes or runs is even offered to the person.
        [[rule]]
        toolName = ["write_file", "replace", "run_shell_command", "web_fetch", "save_memory"]
        modes = ["plan"]
        decision = "deny"
        priority = 995
    """.trimIndent() + "\n"

    /**
     * The CLI's settings.json: key sign-in, no self-update, no usage statistics, no telemetry.
     *
     * Critic R1 M1/S2 (checked on 0.65.0 with a hostile project, lane MY/captures): Outlaw launches the CLI WITHOUT
     * --skip-trust, so the project folder stays untrusted and the CLI ignores the project's .gemini/settings.json (its
     * hooks, mcpServers, includeDirectories) and every project .env variable but four auth names. On top of that:
     * folder trust stays on, hooks are off, local .env files are ignored, and environment-variable redaction is on, so
     * GEMINI_API_KEY never reaches a shell command or an MCP server the agent starts.
     *
     * MCP: the person's servers go in each ACP session/new from the same resolver as the other ACP engines
     * (McpEngineServers.acpServers); these settings carry no mcpServers block (B4.4 gap #1: the never-set bridge hook
     * of lane v22-mcp is gone).
     */
    fun settingsJson(): String = JSONObject()
        .put(
            "security",
            JSONObject()
                .put("auth", JSONObject().put("selectedType", "gemini-api-key"))
                .put("folderTrust", JSONObject().put("enabled", true))
                .put("environmentVariableRedaction", JSONObject().put("enabled", true)),
        )
        .put("hooksConfig", JSONObject().put("enabled", false))
        .put("advanced", JSONObject().put("ignoreLocalEnv", true))
        .put("general", JSONObject().put("enableAutoUpdate", false).put("enableAutoUpdateNotification", false).put("maxAttempts", MAX_ATTEMPTS))
        .put("privacy", JSONObject().put("usageStatisticsEnabled", false))
        .put("telemetry", JSONObject().put("enabled", false))
        .toString(2) + "\n"

    /**
     * beta-4 F3: the CLI's chat attempts per request (its default is 10, with backoff). Gemini CLI 0.65.0 in ACP mode
     * writes nothing to stderr until it exits, so a retry cannot be shown while it waits; a spent quota must instead end
     * the turn fast as QUOTA. Measured under PRoot with every request answered 429: 7.5 s on a picked model (before:
     * about 5.5 min). On « auto » the CLI's router and helper calls keep their own 5 attempts (131 s); no setting reaches them.
     */
    const val MAX_ATTEMPTS = 2

    /** The files written under the guest's /root before each launch. */
    fun homeFiles(): Map<String, String> = mapOf(
        "${HOME.removePrefix("/root/")}/.gemini/settings.json" to settingsJson(),
        TRUSTED_FOLDERS_FILE.removePrefix("/root/") to "{}\n",
        SYSTEM_SETTINGS_FILE.removePrefix("/root/") to settingsJson(),
        SYSTEM_DEFAULTS_FILE.removePrefix("/root/") to "{}\n",
        POLICY_FILE.removePrefix("/root/") to POLICY,
    )

    /**
     * Critic R1 S1: the policy files in the guest's /etc/gemini-cli/policies, which would make the CLI drop Outlaw's
     * --admin-policy, or null when there are none. A symlinked folder counts as foreign too. [rootfs] is the host path.
     */
    fun foreignSystemPolicies(rootfs: File): String? {
        val dir = File(rootfs, SYSTEM_POLICIES_DIR.removePrefix("/"))
        if (java.nio.file.Files.isSymbolicLink(dir.toPath())) return SYSTEM_POLICIES_DIR
        val tomls = dir.listFiles()?.filter { it.name.endsWith(".toml") }.orEmpty()
        return tomls.takeIf { it.isNotEmpty() }?.joinToString(", ") { "$SYSTEM_POLICIES_DIR/${it.name}" }
    }

    private val INSTALL = """
        set -e
        command -v sha256sum >/dev/null || { echo "Gemini CLI: sha256sum is missing, refusing to install unverified" >&2; exit 1; }
        command -v curl >/dev/null || { echo "Gemini CLI: curl is missing" >&2; exit 1; }
        command -v npm >/dev/null || { echo "Gemini CLI: Node.js is missing" >&2; exit 1; }
        R=/opt/outlaw/gemini-cli; mkdir -p "${'$'}R"
        T="${'$'}(mktemp -d "${'$'}R/.tmp-XXXXXX")"
        trap 'rm -rf "${'$'}T"' EXIT
        mkdir -p "${'$'}T/pkg"
        curl -fSL --retry 3 -o "${'$'}T/gemini-cli.tgz" "$TARBALL_URL"
        echo "$TARBALL_SHA256  ${'$'}T/gemini-cli.tgz" | sha256sum -c -
        npm install -g --offline --omit=optional --ignore-scripts --no-audit --no-fund --prefix "${'$'}T/pkg" "${'$'}T/gemini-cli.tgz"
        V="${'$'}(GEMINI_CLI_NO_RELAUNCH=true "${'$'}T/pkg/bin/gemini" --version 2>&1 | tail -n 1)"; echo "${'$'}V"
        [ "${'$'}V" = "$VERSION" ] || { echo "Gemini CLI: expected $VERSION" >&2; exit 1; }
        mv "${'$'}T/pkg" "${'$'}T/ready"
        if [ -e "$DIR" ]; then mv "$DIR" "${'$'}T/old"; fi
        mv "${'$'}T/ready" "$DIR" || { [ -e "${'$'}T/old" ] && mv "${'$'}T/old" "$DIR"; exit 1; }
        mkdir -p $HOME
    """.trimIndent()

    val GEMINI = AcpEngineProfile(
        kind = AgentKind.GEMINI_CLI,
        engineId = "gemini",
        displayName = "Gemini CLI",
        binaryGuestPath = BIN.removePrefix("/"),
        // Never --yolo / --approval-mode yolo|auto_edit: the CLI asks for everything and Outlaw's gate answers by the
        // project's level (Auto included). Never --skip-trust (critic R1 M1): the project folder stays untrusted.
        launch = listOf(BIN, "--acp", "--admin-policy", POLICY_FILE),
        installCommand = INSTALL,
        installDisplay = "install Gemini CLI $VERSION (sha256 + version checked)",
        environment = mapOf(
            "GEMINI_CLI_HOME" to HOME,
            // Critic R1 M1: no folder is trusted, and system settings come only from Outlaw's own files.
            "GEMINI_CLI_TRUST_WORKSPACE" to "false",
            "GEMINI_CLI_SYSTEM_SETTINGS_PATH" to SYSTEM_SETTINGS_FILE,
            "GEMINI_CLI_SYSTEM_DEFAULTS_PATH" to SYSTEM_DEFAULTS_FILE,
            // Otherwise the CLI relaunches itself in a second Node with --max-old-space-size set to half the RAM.
            "GEMINI_CLI_NO_RELAUNCH" to "true",
            "GEMINI_TELEMETRY_ENABLED" to "false",
            "NO_BROWSER" to "true",
        ),
        versionCommand = "V=\"${'$'}(GEMINI_CLI_NO_RELAUNCH=true $BIN --version 2>&1 | tail -n 1)\" && echo \"${'$'}V\" && [ \"${'$'}V\" = \"$VERSION\" ]",
        tokenEnv = KEY_ENV,
        loginCommand = "",
        authMethodId = "gemini-api-key",
        planModeId = "plan",
        planTurnNote = PLAN_TURN_NOTE,
        signIn = AcpSignIn.PROVIDER_KEY,
        homeDirsCleared = CLEARED_DIRS,
        readOnlyToolIds = READ_ONLY_TOOLS,
        knownSafeShellUnasked = true,
        planReadOnly = true,
        guestPreflight = ::foreignSystemPolicies,
        modelFlag = "-m",
        reportsContext = true,
        homeFiles = homeFiles(),
    )
}

/**
 * v22-gem: files an ACP engine needs under the guest's /root before it starts ([AcpEngineProfile.homeFiles]), and the
 * model flag of its launch line. Pure helpers, so the settings generation and the model flag are tested on the JVM.
 */
object AcpHomeFiles {
    private val MODEL_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")

    /** A guest-relative path that stays under /root: no absolute path, no `..`, no empty segment. */
    fun isSafeRelative(path: String): Boolean =
        path.isNotBlank() && !path.startsWith("/") && '\u0000' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    /**
     * Writes each file (mode 600, its folder 700) atomically and returns the paths it could NOT write (empty = all
     * written). Critic R1 S5/N3: the app writes on the host, so a guest path that is or crosses a symlink (an agent can
     * make /root/.outlaw a link to anywhere) is refused, and the real path must stay under the real [home]; the modes
     * are set again even when the content is already right.
     */
    fun write(home: File, files: Map<String, String>): List<String> {
        val failed = ArrayList<String>()
        for ((rel, content) in files) {
            val ok = isSafeRelative(rel) && runCatching { writeOne(home, rel, content) }.getOrDefault(false)
            if (!ok) failed += rel
        }
        return failed
    }

    private fun writeOne(home: File, rel: String, content: String): Boolean {
        if (java.nio.file.Files.isSymbolicLink(home.toPath()) || !home.isDirectory) return false
        val realHome = home.canonicalFile
        var cur = home
        val parts = rel.split('/')
        for ((index, part) in parts.withIndex()) {
            cur = File(cur, part)
            if (java.nio.file.Files.isSymbolicLink(cur.toPath())) return false
            if (index < parts.lastIndex) {
                if (!cur.isDirectory && !cur.mkdir()) return false
                ownerOnly(cur, dir = true)
            }
        }
        val target = cur
        val dir = target.parentFile ?: return false
        if (!target.canonicalPath.startsWith(realHome.path + File.separator)) return false
        if (target.exists() && !target.isFile) return false
        if (!(target.isFile && runCatching { target.readText() }.getOrNull() == content)) {
            val tmp = File(dir, ".${target.name}.tmp")
            if (java.nio.file.Files.isSymbolicLink(tmp.toPath())) tmp.delete()
            tmp.writeText(content)
            ownerOnly(tmp, dir = false)
            if (!tmp.renameTo(target)) { target.delete(); if (!tmp.renameTo(target)) { tmp.delete(); return false } }
        }
        ownerOnly(target, dir = false)
        return true
    }

    /**
     * beta-4 F3 (Gemini critic N4): empties each guest folder in [dirs] (relative to [home]) before a launch, so nothing an
     * earlier agent shell planted there (a user-tier extension, a policy) outlives its session. A folder that is a
     * symlink loses only the link; nothing is followed out of [home]. Returns the folders it could not empty.
     */
    fun clear(home: File, dirs: List<String>): List<String> = dirs.filter { rel ->
        !(isSafeRelative(rel) && runCatching { clearOne(home, rel) }.getOrDefault(false))
    }

    private fun clearOne(home: File, rel: String): Boolean {
        if (java.nio.file.Files.isSymbolicLink(home.toPath()) || !home.isDirectory) return false
        var cur = home
        val parts = rel.split('/')
        for ((index, part) in parts.withIndex()) {
            cur = File(cur, part)
            val p = cur.toPath()
            if (java.nio.file.Files.isSymbolicLink(p)) return if (index == parts.lastIndex) java.nio.file.Files.deleteIfExists(p).let { true } else false
            if (!cur.exists()) return true
        }
        val dir = cur
        if (!dir.isDirectory) return dir.delete()
        // Files.walk does not follow symlinks: a link inside is deleted as a link.
        java.nio.file.Files.walk(dir.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).filter { it != dir.toPath() }.forEach { java.nio.file.Files.delete(it) } }
        return dir.listFiles().isNullOrEmpty()
    }

    private fun ownerOnly(f: File, dir: Boolean) {
        f.setReadable(false, false); f.setReadable(true, true)
        f.setWritable(false, false); f.setWritable(true, true)
        f.setExecutable(false, false); if (dir) f.setExecutable(true, true)
    }

    /**
     * The launch line with the picked model: `launch + [flag, model]` when the profile has a model flag and the id is a
     * plain model id (letters, digits, . _ -), else the launch line unchanged (the CLI's own default model, « auto »).
     */
    fun launchWithModel(profile: AcpEngineProfile, model: String?): List<String> {
        val flag = profile.modelFlag ?: return profile.launch
        val id = model?.trim()?.takeIf { MODEL_ID.matches(it) && it != AcpEngineGemini.AUTO_MODEL } ?: return profile.launch
        return profile.launch + listOf(flag, id)
    }
}
