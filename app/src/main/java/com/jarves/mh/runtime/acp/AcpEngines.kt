package com.jarves.mh.runtime.acp

import com.jarves.mh.model.AgentKind

/**
 * A coding agent reached through ACP: how it installs inside the Linux guest, how it is launched in ACP mode, and
 * how it signs in. Sources and dates: ACP_NOTES.md of lane L6 (Cursor docs cursor.com/docs/cli/acp, GitHub docs
 * copilot-cli-reference/acp-server, both read 2026-10-15). Real-account checks are still open (no accounts).
 */
data class AcpEngineProfile(
    val kind: AgentKind,
    /** Short id used in approval request ids and logs. */
    val engineId: String,
    val displayName: String,
    /** The binary inside the rootfs, relative (no leading slash), for the installed check. */
    val binaryGuestPath: String,
    val launch: List<String>,
    val installCommand: String,
    /** One short line shown in the install terminal instead of the whole script. */
    val installDisplay: String,
    /** Fixed environment for every launch (update switches off, auto-approve switches off). */
    val environment: Map<String, String>,
    val versionCommand: String,
    /** The environment variable that carries a saved token, if the person saved one. */
    val tokenEnv: String,
    /** Device or browser login run in the guest; its output carries the URL (and code) to show. */
    val loginCommand: String,
    /** ACP `authenticate` method to call after `initialize` when the agent offers it. */
    val authMethodId: String?,
    /** The session mode id that matches Plan, when the agent offers it. */
    val planModeId: String?,
    /**
     * PB2-1: true only once a phone test proved this agent raises session/request_permission for an MCP write tool in
     * « Demander ». False (all today): « Demander » / « Plan » sessions start without MCP servers.
     */
    val mcpWriteAsksVerified: Boolean = false,
    /** v2e: how the person signs in — the CLI's own account login, or a provider key only (Hermes Agent, OpenClaw). */
    val signIn: AcpSignIn = AcpSignIn.ACCOUNT,
    /**
     * v22-gem: the agent's own tool names whose calls only read inside the workspace although the agent reports them
     * with ACP kind `search` (Gemini CLI: list_directory, glob, grep_search). Matched on the tool call id the CLI
     * builds itself, `<tool>__<call id>` — the CLI puts the real tool name in front of the API's own call id, and MCP
     * tools start with `mcp_` ([AcpPermissionGate.isReadCall]); empty for every other engine.
     */
    val readOnlyToolIds: Set<String> = emptySet(),
    /**
     * v22-gem: the agent runs a shell command it judges read-only without asking (Gemini CLI's built-in « known safe »
     * override, which no policy rule turns off). The guard then lets such a run through only when Outlaw's own read-only
     * rule ([com.jarves.mh.hooks.SafeAutoAllow.isSafeCommand]) agrees on the exact command; anything else stops the turn.
     */
    val knownSafeShellUnasked: Boolean = false,
    /**
     * v22-gem (critic R1 S3): Outlaw's Plan is read-only for this engine — in Plan, a call that is not a workspace read
     * is refused by the gate, never offered to the person as an approval card.
     */
    val planReadOnly: Boolean = false,
    /**
     * v22-gem (critic R1 S1): checked on the host before every launch with the guest rootfs; a non-null answer names what
     * stops the engine from starting (Gemini CLI: a foreign policy in /etc/gemini-cli/policies).
     */
    val guestPreflight: ((rootfs: java.io.File) -> String?)? = null,
    /** v22-gem: the launch flag that selects the model (`-m` for Gemini CLI), or null when the engine has no model pick. */
    val modelFlag: String? = null,
    /** v22-gem: files written under the guest's /root before every launch (guest-relative path → content), mode 600. */
    val homeFiles: Map<String, String> = emptyMap(),
    /** v22-gem: the agent sends ACP `usage_update`; the pill shows only those numbers, hidden until the first one. */
    val reportsContext: Boolean = false,
    /** beta-4 F3 (Gemini critic N4): guest folders under /root emptied before every launch ([AcpHomeFiles.clear]). */
    val homeDirsCleared: List<String> = emptyList(),
    /**
     * B4.4 gap #6: put before the person's message on a Plan turn. Gemini CLI's own plan mode writes its plan to a file
     * and then calls exit_plan_mode, both refused in Outlaw's read-only Plan, so the note asks for the plan as the answer.
     */
    val planTurnNote: String? = null,
)

/** v2e: [AcpSignIn.PROVIDER_KEY] engines show only the key field (no login button); the key rides [AcpEngineProfile.tokenEnv]. */
enum class AcpSignIn { ACCOUNT, PROVIDER_KEY }

object AcpEngines {
    /**
     * Cursor CLI pin (L6b, 2026-10-15): the version cursor.com/install served that day, and the sha256 of its two
     * Linux packages, computed here from downloads.cursor.com (arm64 181,758,368 B, x64 183,861,376 B). The official
     * script always takes the newest build and checks nothing, and the CLI updates itself; so we download the pinned
     * package, check its sha256, unpack it the way the script does, and launch the versioned binary directly, so a
     * self-update (which only moves the ~/.local/bin links) never changes what Outlaw runs.
     */
    const val CURSOR_VERSION = "2026.10.14-941492e"
    const val CURSOR_SHA256_ARM64 = "cbba40d90d7f699874e133a5c15bf3854cee006565bd3bb00a6c79b49d62b0d0"
    const val CURSOR_SHA256_X64 = "6f6bf39dd2df29dcd38643cdfab0155ce71699953889f732deec123f6562bb2d"
    private const val CURSOR_DIR = "/root/.local/share/cursor-agent/versions/$CURSOR_VERSION"
    private const val CURSOR_BIN = "$CURSOR_DIR/cursor-agent"

    /**
     * Copilot CLI pin (L6b; install rewritten by L6c after RV-ACP MUST 2): release v1.0.98. The official script
     * (gh.io/copilot-install) is a mutable URL piped to bash, and it installs unverified when SHA256SUMS.txt or
     * sha256sum is missing; so, like Cursor, we download the release tarball ourselves and check an EMBEDDED sha256
     * before unpacking. Sums from github.com/github/copilot-cli/releases/download/v1.0.98/SHA256SUMS.txt (read
     * 2026-10-16 00:12Z; the x64 one re-computed here from the download: 87ddb4b3…, 118,208,926 B, one file
     * `copilot`, whose `--version` prints "GitHub Copilot CLI 1.0.98."). Only the glibc builds: the guest is Ubuntu
     * (the official script never picks the musl ones either). The binary lives in an Outlaw-owned versioned folder,
     * reached only after the checksum AND the version check pass, and Outlaw launches that path, so a binary some
     * other install put at /usr/local/bin/copilot never counts as installed.
     */
    const val COPILOT_VERSION = "v1.0.98"
    const val COPILOT_SHA256_ARM64 = "a7509dcac0e5f22886788ba4c1e2f8b9b07367e84714e42b9e7cee4d8f9fa5f2"
    const val COPILOT_SHA256_X64 = "87ddb4b3f98462b7cb13c0a6857c68ee410ec9673e2e5f64ee5bedad45825b05"
    private const val COPILOT_DIR = "/opt/outlaw/copilot/$COPILOT_VERSION"
    private const val COPILOT_BIN = "$COPILOT_DIR/copilot"

    private val CURSOR_INSTALL = """
        set -e
        case "${'$'}(uname -m)" in
          aarch64|arm64) A=arm64; S=$CURSOR_SHA256_ARM64 ;;
          x86_64|amd64) A=x64; S=$CURSOR_SHA256_X64 ;;
          *) echo "Cursor CLI: unsupported CPU ${'$'}(uname -m)" >&2; exit 1 ;;
        esac
        R=/root/.local/share/cursor-agent/versions; T="${'$'}R/.tmp-$CURSOR_VERSION"
        trap 'rm -rf "${'$'}T" "${'$'}T.tar.gz"' EXIT
        rm -rf "${'$'}T" "${'$'}T.tar.gz"; mkdir -p "${'$'}T" /root/.local/bin
        curl -fSL --retry 3 -o "${'$'}T.tar.gz" "https://downloads.cursor.com/lab/$CURSOR_VERSION/linux/${'$'}A/agent-cli-package.tar.gz"
        echo "${'$'}S  ${'$'}T.tar.gz" | sha256sum -c -
        tar --strip-components=1 -xzf "${'$'}T.tar.gz" -C "${'$'}T"
        rm -rf "$CURSOR_DIR"; mv "${'$'}T" "$CURSOR_DIR"
        ln -sfn "$CURSOR_BIN" /root/.local/bin/cursor-agent; ln -sfn "$CURSOR_BIN" /root/.local/bin/agent
    """.trimIndent()

    private val COPILOT_INSTALL = """
        set -e
        command -v sha256sum >/dev/null || { echo "Copilot CLI: sha256sum is missing, refusing to install unverified" >&2; exit 1; }
        case "${'$'}(uname -m)" in
          aarch64|arm64) A=arm64; S=$COPILOT_SHA256_ARM64 ;;
          x86_64|amd64) A=x64; S=$COPILOT_SHA256_X64 ;;
          *) echo "Copilot CLI: unsupported CPU ${'$'}(uname -m)" >&2; exit 1 ;;
        esac
        R=/opt/outlaw/copilot; T="${'$'}R/.tmp-$COPILOT_VERSION"
        trap 'rm -rf "${'$'}T" "${'$'}T.tar.gz"' EXIT
        rm -rf "${'$'}T" "${'$'}T.tar.gz"; mkdir -p "${'$'}T"
        curl -fSL --retry 3 -o "${'$'}T.tar.gz" "https://github.com/github/copilot-cli/releases/download/$COPILOT_VERSION/copilot-linux-${'$'}A.tar.gz"
        echo "${'$'}S  ${'$'}T.tar.gz" | sha256sum -c -
        tar -xzf "${'$'}T.tar.gz" -C "${'$'}T" copilot
        chmod 755 "${'$'}T/copilot"
        V="${'$'}(COPILOT_AUTO_UPDATE=false "${'$'}T/copilot" --version 2>&1)"; echo "${'$'}V"
        echo "${'$'}V" | grep -qE 'Copilot CLI ${COPILOT_VERSION.removePrefix("v")}([^0-9]|${'$'})' || { echo "Copilot CLI: expected $COPILOT_VERSION" >&2; exit 1; }
        rm -rf "$COPILOT_DIR"; mv "${'$'}T" "$COPILOT_DIR"
        mkdir -p /usr/local/bin; ln -sfn "$COPILOT_BIN" /usr/local/bin/copilot
    """.trimIndent()

    val CURSOR = AcpEngineProfile(
        kind = AgentKind.CURSOR,
        engineId = "cursor",
        displayName = "Cursor",
        binaryGuestPath = CURSOR_BIN.removePrefix("/"),
        launch = listOf(CURSOR_BIN, "acp"),
        installCommand = CURSOR_INSTALL,
        installDisplay = "install Cursor CLI $CURSOR_VERSION (sha256 checked)",
        // No documented switch turns Cursor's self-update off (cursor.com/docs/cli/reference/configuration, read
        // 2026-10-15); the versioned launch path above is what keeps the pin.
        environment = mapOf("NO_OPEN_BROWSER" to "1"),
        versionCommand = "$CURSOR_BIN --version",
        tokenEnv = "CURSOR_API_KEY",
        loginCommand = "NO_OPEN_BROWSER=1 $CURSOR_BIN login",
        authMethodId = "cursor_login",
        planModeId = "plan",
    )

    val COPILOT = AcpEngineProfile(
        kind = AgentKind.COPILOT,
        engineId = "copilot",
        displayName = "GitHub Copilot",
        binaryGuestPath = COPILOT_BIN.removePrefix("/"),
        // stdio is the default ACP transport; --stdio makes it explicit. Never --allow-all-tools / --allow-all / --yolo.
        launch = listOf(COPILOT_BIN, "--acp", "--stdio", "--no-auto-update"),
        installCommand = COPILOT_INSTALL,
        installDisplay = "install GitHub Copilot CLI $COPILOT_VERSION (sha256 + version checked)",
        // docs.github.com copilot-cli-reference (read 2026-10-15): COPILOT_AUTO_UPDATE=false stops self-updates;
        // COPILOT_ALLOW_ALL turns on approve-everything, so it is pinned off whatever the environment says.
        environment = mapOf("NO_OPEN_BROWSER" to "1", "COPILOT_AUTO_UPDATE" to "false", "COPILOT_ALLOW_ALL" to "false"),
        // Fails (non-zero) unless the pinned binary prints exactly 1.0.98: what RuntimeInstaller.verifyGuest requires.
        versionCommand = "V=\"${'$'}(COPILOT_AUTO_UPDATE=false $COPILOT_BIN --version 2>&1)\" && echo \"${'$'}V\" && " +
            "echo \"${'$'}V\" | grep -qE 'Copilot CLI ${COPILOT_VERSION.removePrefix("v")}([^0-9]|${'$'})'",
        tokenEnv = "COPILOT_GITHUB_TOKEN",
        loginCommand = "$COPILOT_BIN login",
        authMethodId = null,
        planModeId = null,
    )

    val all: List<AcpEngineProfile> = listOf(CURSOR, COPILOT) + AcpEnginesB2.all + AcpEngineGemini.GEMINI + AcpEngineCodex.CODEX

    fun of(kind: AgentKind): AcpEngineProfile? = all.firstOrNull { it.kind == kind }
}

/**
 * RV-ACP S4: the native launcher writes stdout and stderr into one file, where a stderr write landing inside a large
 * JSON-RPC line would corrupt that frame. The agent is started through `sh -c 'exec "$@" 2>>"$STDERR_ENV"'`, so
 * its stderr goes to its own guest file and the tailed output carries the JSON-RPC stream only.
 */
object AcpLaunch {
    const val STDERR_ENV = "OUTLAW_ACP_STDERR"

    fun withSeparateStderr(launch: List<String>): List<String> =
        listOf("/bin/sh", "-c", "exec \"${'$'}@\" 2>>\"${'$'}$STDERR_ENV\"", "outlaw-acp") + launch

    /** The last [maxBytes] of [file] (the agent's stderr), or "" when there is none. */
    fun tail(file: java.io.File, maxBytes: Int = 4_096): String = runCatching {
        if (!file.isFile) return ""
        java.io.RandomAccessFile(file, "r").use { f ->
            val start = (f.length() - maxBytes).coerceAtLeast(0L)
            f.seek(start)
            val bytes = ByteArray((f.length() - start).toInt())
            f.readFully(bytes)
            String(bytes, Charsets.UTF_8).let { if (start > 0) it.substringAfter('\n') else it }
        }
    }.getOrDefault("")
}

/** Cursor, Copilot, Hermes Agent, OpenClaw and Gemini CLI: driven through ACP; every non-read tool asks through the broker in « Demander ». */
val AgentKind.isAcp: Boolean get() = AcpEngines.of(this) != null

/** Engines whose runs always ask through the broker (the poll must run during their turns). */
val AgentKind.asksThroughBroker: Boolean get() = this == AgentKind.CLAUDE_CODE || isAcp || this == AgentKind.OUTLAW

/** What a login command printed: the first https URL and, for a device flow, the one-time code. */
data class AcpLoginPrompt(val url: String?, val code: String?)

object AcpLoginOutput {
    private val URL = Regex("""https://[^\s"'<>)]+""")
    private val CODE = Regex("""\b[A-Z0-9]{4}-[A-Z0-9]{4,5}\b""")

    fun parse(output: String): AcpLoginPrompt {
        val clean = output.replace(Regex("""\u001B\[[0-9;?]*[A-Za-z]"""), "")
        return AcpLoginPrompt(URL.find(clean)?.value?.trimEnd('.', ','), CODE.find(clean)?.value)
    }
}
