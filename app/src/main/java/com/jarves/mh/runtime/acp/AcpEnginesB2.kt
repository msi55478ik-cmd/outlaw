package com.jarves.mh.runtime.acp

import com.jarves.mh.model.AgentKind

/**
 * Lane v2e (2.0.0-beta2): Hermes Agent and OpenClaw, the two engines Guest asked for, reached through the same ACP path
 * as Cursor and Copilot (AcpRuntimeBridge, AcpPermissionGate, AcpUnaskedToolGuard). Both sign in with a provider key
 * (OpenRouter) kept in Outlaw's vault, passed to the agent as OPENROUTER_API_KEY at launch, never written to disk.
 *
 * Sources (read 2026-10-25, every flag below appears in them; nothing was invented):
 * - Hermes Agent: github.com/NousResearch/hermes-agent, tag v0.22.5 — scripts/install.sh (its own option parser),
 *   website/docs/user-guide/features/acp.md (ACP extra, `hermes acp`, `--version`, `--check`),
 *   website/docs/developer-guide/acp-internals.md (approvals: timeout or error deny), website/docs/user-guide/security.md
 *   (`approvals.mode` smart | manual | off, HERMES_YOLO_MODE), website/docs/reference/environment-variables.md
 *   (OPENROUTER_API_KEY, HERMES_HOME), hermes_cli/subcommands/acp.py.
 * - OpenClaw: github.com/openclaw/openclaw main + npm openclaw@2026.10.7 — docs/cli/acp.md (`openclaw acp --url --token-file`),
 *   docs/cli/gateway/running.md (`openclaw gateway run --bind loopback --port --auth token`, OPENCLAW_GATEWAY_TOKEN,
 *   gateway.mode=local), docs/cli/onboard.md (non-interactive onboarding, `--secret-input-mode ref`),
 *   docs/cli/approvals.md (`openclaw exec-policy set`), docs/providers/openrouter.md (`openrouter-api-key`).
 *
 * The installer syncs the « all » extra (pyproject.toml v0.22.5), which carries `acp` (agent-client-protocol 0.9.0),
 * so no separate extra step runs; `hermes acp --check` then proves the adapter imports.
 *
 * Both rows ship as « expérimental » ([AgentKind.preview]): neither was run on a phone, and each has a known gap with
 * Outlaw's « Demander » contract (every changing tool asks), (the row's « expérimental » badge; beta-4 dropped the explanation block):
 * Hermes asks only before edits and commands it judges dangerous, and OpenClaw reports a tool as running before it relays
 * its approval request, so in « Demander » the unasked-tool guard stops their turns; both run fully in « Auto ».
 */
object AcpEnginesB2 {
    /** Hermes Agent release v0.22.5 (2026-10-23): the tag's commit, and the sha256 of the installer at that tag. */
    const val HERMES_VERSION = "v0.22.5"
    const val HERMES_COMMIT = "bf0203a794a07aac3ff764972ab9087baa4e4f4e"
    const val HERMES_INSTALLER_SHA256 = "99cb3691d55019c6973a7acb775a915648666cc24e483ca827a1cdbb3531a674"
    const val HERMES_HOME = "/root/.hermes"
    private const val HERMES_BIN = "$HERMES_HOME/hermes-agent/.hermes/bin/hermes"

    /** OpenClaw 2026.10.7 needs Node >= 24.22.1 (package.json engines); the guest's shared Node is older, so it gets its own. */
    const val OPENCLAW_VERSION = "2026.10.7"
    const val OPENCLAW_NODE_VERSION = "v24.22.1"
    /** From nodejs.org/dist/v24.22.1/SHASUMS256.txt (read 2026-10-25). */
    const val OPENCLAW_NODE_SHA256_ARM64 = "33c37be234ba8bee041961047b19160f4d7d0f164e8e246f78bdd10feff148b3"
    const val OPENCLAW_NODE_SHA256_X64 = "eb6728e77c576a35162c122c45ccadf224d89ff00abc8dae46cc2897c6002d7c"
    private const val OPENCLAW_DIR = "/opt/outlaw/openclaw/$OPENCLAW_VERSION"
    private const val OPENCLAW_BIN = "$OPENCLAW_DIR/node/bin/openclaw"
    private const val OPENCLAW_LAUNCHER = "$OPENCLAW_DIR/outlaw-openclaw-acp"
    /** Loopback only: the gateway never listens beyond the phone. */
    const val OPENCLAW_GATEWAY_PORT = 18789

    /** The one provider key both engines read (Hermes: environment-variables.md; OpenClaw: providers/openrouter.md). */
    const val KEY_ENV = "OPENROUTER_API_KEY"

    private val HERMES_INSTALL = """
        set -e
        command -v git >/dev/null || { echo "Hermes Agent: git is missing" >&2; exit 1; }
        command -v sha256sum >/dev/null || { echo "Hermes Agent: sha256sum is missing, refusing to install unverified" >&2; exit 1; }
        T="${'$'}(mktemp -d)"; trap 'rm -rf "${'$'}T"' EXIT
        curl -fSL --retry 3 -o "${'$'}T/install.sh" "https://raw.githubusercontent.com/NousResearch/hermes-agent/$HERMES_VERSION/scripts/install.sh"
        echo "$HERMES_INSTALLER_SHA256  ${'$'}T/install.sh" | sha256sum -c -
        export HERMES_HOME=$HERMES_HOME
        bash "${'$'}T/install.sh" --commit $HERMES_COMMIT --non-interactive --skip-browser --skip-computer-use </dev/null
        $HERMES_BIN config set approvals.mode manual
        $HERMES_BIN acp --check
    """.trimIndent()

    /**
     * The launcher OpenClaw runs through: onboards once (key read from the environment as a reference, never stored),
     * asks for every command (exec policy ask always, fallback deny), starts the loopback Gateway with a random token
     * when it is not up, then becomes `openclaw acp`. Everything but the ACP stream goes to stderr.
     */
    private val OPENCLAW_LAUNCH_SCRIPT = """
        #!/bin/bash
        set -e
        export PATH="$OPENCLAW_DIR/node/bin:${'$'}PATH"
        S=/root/.openclaw; mkdir -p "${'$'}S"
        [ -n "${'$'}$KEY_ENV" ] || { echo "OpenClaw: no OpenRouter key saved in Outlaw" >&2; exit 3; }
        if [ ! -f "${'$'}S/.outlaw-onboarded" ]; then
          openclaw onboard --non-interactive --accept-risk --skip-health --auth-choice openrouter-api-key --secret-input-mode ref >&2
          openclaw exec-policy set --host gateway --security allowlist --ask always --ask-fallback deny >&2
          touch "${'$'}S/.outlaw-onboarded"
        fi
        T="${'$'}S/outlaw-gateway.token"
        [ -s "${'$'}T" ] || ( umask 077; head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n' > "${'$'}T" )
        up() { (exec 3<>/dev/tcp/127.0.0.1/$OPENCLAW_GATEWAY_PORT) 2>/dev/null; }
        if ! up; then
          OPENCLAW_GATEWAY_TOKEN="${'$'}(cat "${'$'}T")" nohup openclaw gateway run --bind loopback --port $OPENCLAW_GATEWAY_PORT --auth token >"${'$'}S/outlaw-gateway.log" 2>&1 </dev/null &
          for i in ${'$'}(seq 1 90); do up && break; sleep 1; done
          up || { echo "OpenClaw: the Gateway did not start" >&2; tail -n 20 "${'$'}S/outlaw-gateway.log" >&2; exit 4; }
        fi
        exec openclaw acp --url ws://127.0.0.1:$OPENCLAW_GATEWAY_PORT --token-file "${'$'}T"
    """.trimIndent()

    private val OPENCLAW_INSTALL = """
        set -e
        command -v sha256sum >/dev/null || { echo "OpenClaw: sha256sum is missing, refusing to install unverified" >&2; exit 1; }
        case "${'$'}(uname -m)" in
          aarch64|arm64) A=arm64; S=$OPENCLAW_NODE_SHA256_ARM64 ;;
          x86_64|amd64) A=x64; S=$OPENCLAW_NODE_SHA256_X64 ;;
          *) echo "OpenClaw: unsupported CPU ${'$'}(uname -m)" >&2; exit 1 ;;
        esac
        R=/opt/outlaw/openclaw; T="${'$'}R/.tmp-$OPENCLAW_VERSION"
        trap 'rm -rf "${'$'}T"' EXIT
        rm -rf "${'$'}T"; mkdir -p "${'$'}T/node"
        curl -fSL --retry 3 -o "${'$'}T/node.tar.gz" "https://nodejs.org/dist/$OPENCLAW_NODE_VERSION/node-$OPENCLAW_NODE_VERSION-linux-${'$'}A.tar.gz"
        echo "${'$'}S  ${'$'}T/node.tar.gz" | sha256sum -c -
        tar --strip-components=1 -xzf "${'$'}T/node.tar.gz" -C "${'$'}T/node"; rm -f "${'$'}T/node.tar.gz"
        [ "${'$'}("${'$'}T/node/bin/node" --version)" = "$OPENCLAW_NODE_VERSION" ] || { echo "OpenClaw: expected Node $OPENCLAW_NODE_VERSION" >&2; exit 1; }
        PATH="${'$'}T/node/bin:${'$'}PATH" npm install -g --prefix "${'$'}T/node" --no-audit --no-fund openclaw@$OPENCLAW_VERSION
        V="${'$'}(PATH="${'$'}T/node/bin:${'$'}PATH" "${'$'}T/node/bin/openclaw" --version 2>&1)"; echo "${'$'}V"
        echo "${'$'}V" | grep -qF "$OPENCLAW_VERSION" || { echo "OpenClaw: expected $OPENCLAW_VERSION" >&2; exit 1; }
        rm -rf "$OPENCLAW_DIR"; mkdir -p "$OPENCLAW_DIR"; mv "${'$'}T/node" "$OPENCLAW_DIR/node"
        cat > "$OPENCLAW_LAUNCHER" <<'OUTLAW_EOF'
    """.trimIndent() + "\n" + OPENCLAW_LAUNCH_SCRIPT + "\nOUTLAW_EOF\n" + """
        chmod 755 "$OPENCLAW_LAUNCHER"
    """.trimIndent()

    val HERMES = AcpEngineProfile(
        kind = AgentKind.HERMES_AGENT,
        engineId = "hermes",
        displayName = "Hermes Agent",
        binaryGuestPath = HERMES_BIN.removePrefix("/"),
        // HERMES_YOLO_MODE turns every approval off (security.md): removed from the launch environment whatever it says.
        launch = listOf("/usr/bin/env", "-u", "HERMES_YOLO_MODE", HERMES_BIN, "acp"),
        installCommand = HERMES_INSTALL,
        installDisplay = "install Hermes Agent $HERMES_VERSION (installer sha256 checked, commit pinned)",
        environment = mapOf("HERMES_HOME" to HERMES_HOME),
        versionCommand = "HERMES_HOME=$HERMES_HOME $HERMES_BIN acp --version",
        tokenEnv = KEY_ENV,
        loginCommand = "",
        authMethodId = null,
        planModeId = null,
        signIn = AcpSignIn.PROVIDER_KEY,
    )

    val OPENCLAW = AcpEngineProfile(
        kind = AgentKind.OPENCLAW,
        engineId = "openclaw",
        displayName = "OpenClaw",
        binaryGuestPath = OPENCLAW_LAUNCHER.removePrefix("/"),
        launch = listOf("/bin/bash", OPENCLAW_LAUNCHER),
        installCommand = OPENCLAW_INSTALL,
        installDisplay = "install OpenClaw $OPENCLAW_VERSION with Node $OPENCLAW_NODE_VERSION (sha256 + version checked)",
        environment = emptyMap(),
        versionCommand = "PATH=$OPENCLAW_DIR/node/bin:${'$'}PATH $OPENCLAW_BIN --version | grep -F $OPENCLAW_VERSION",
        tokenEnv = KEY_ENV,
        loginCommand = "",
        authMethodId = null,
        planModeId = null,
        signIn = AcpSignIn.PROVIDER_KEY,
    )

    val all: List<AcpEngineProfile> = listOf(HERMES, OPENCLAW)

    /** The launcher script OpenClaw's install writes (exposed for the tests). */
    internal val openClawLauncher: String get() = OPENCLAW_LAUNCH_SCRIPT
}
