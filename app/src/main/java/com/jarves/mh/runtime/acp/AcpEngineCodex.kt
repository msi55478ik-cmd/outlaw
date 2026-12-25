package com.jarves.mh.runtime.acp

import com.jarves.mh.model.AgentKind

/**
 * OUTLAW 0.2.1 (Guest 2026-11-02 15:25 PT: « Met aussi codex dans les moteurs »): OpenAI's Codex CLI as an ACP engine, on
 * the same path as Cursor, Copilot, Hermes Agent, OpenClaw and Gemini CLI (AcpRuntimeBridge, AcpPermissionGate).
 *
 * Codex speaks ACP through the official adapter `@agentclientprotocol/codex-acp` (listed in the ACP registry, npm 2.5.0 of
 * 2026-10-29), which ships the matching `@openai/codex` (0.165.0) and its prebuilt linux-arm64 binary. Checked on the build
 * box (x86_64, 2026-11-02): `npm ci` from the lock below, `codex-acp --version` = « @agentclientprotocol/codex-acp 2.5.0 »,
 * `initialize` offers the `api-key` method (with NO_BROWSER set), `session/new` lists the models and four modes
 * (read-only, workspace-write, agent « Auto review », agent-full-access). NOT run on a phone (arm64 PRoot) yet.
 *
 * Approvals: the session starts in `read-only` (INITIAL_AGENT_MODE), where Codex asks before every edit and every network
 * access, so each request reaches Outlaw's gate, which answers by the project's level (Auto lets the safe ones through and
 * still shows the card for the risky ones). Never `agent-full-access`, never Codex's own « Auto review » (it would decide
 * for Outlaw).
 *
 * Install: the guest's shared Node runs `npm ci` on the lockfile written below, which pins every package (31 entries) to an
 * exact version and its sha512 integrity — npm refuses any tarball whose digest differs. Into an Outlaw-owned versioned
 * folder, swapped in only after both version checks pass; the previous folder is kept as `.previous` for « Revenir ».
 *
 * Sign-in: ChatGPT by device code (`codex login --device-auth`: a link and a one-time code shown in Outlaw, like Copilot),
 * or an OpenAI key from the Coffre (CODEX_API_KEY, never written to disk by Outlaw).
 */
object AcpEngineCodex {
    const val VERSION = "2.5.0"
    const val CODEX_VERSION = "0.165.0"
    const val ROOT = "/opt/outlaw/codex"

    /**
     * 0.2.1 engine updates: each version lives in its own folder; `current` and `previous` are RELATIVE links next to them
     * (so the app can read them from the host), switched only after the new folder passed both checks. Launch reads
     * `current`; « Revenir à la version précédente » swaps the two links back ([ROLLBACK]).
     */
    const val CURRENT = "$ROOT/current"
    const val PREVIOUS = "$ROOT/previous"
    const val BIN = "$CURRENT/node_modules/.bin/codex-acp"
    const val CODEX_BIN = "$CURRENT/node_modules/.bin/codex"

    /** Codex's own home (auth.json, sessions, config): away from /root/.codex, which another tool could have filled. */
    const val HOME = "/root/.outlaw/codex"
    const val KEY_ENV = "CODEX_API_KEY"

    /** The mode Codex starts in: asks before every edit and network access (see the class comment). */
    const val START_MODE = "read-only"

    /** The modes Outlaw never selects. */
    val FORBIDDEN_MODES: Set<String> = setOf("agent-full-access", "agent")

    private val VERSION_RE = Regex("""\d{1,4}\.\d{1,4}\.\d{1,4}""")

    const val PACKAGE_JSON_TEMPLATE = """{"name":"outlaw-codex","private":true,"version":"1.0.0","dependencies":{"@agentclientprotocol/codex-acp":"__V__"}}"""

    /** `npm install --package-lock-only` of codex-acp [VERSION] on 2026-11-02 (npm 10, lockfileVersion 3), minified. */
    const val PACKAGE_LOCK = """{"name":"outlaw-codex","version":"1.0.0","lockfileVersion":3,"requires":true,"packages":{"":{"name":"outlaw-codex","version":"1.0.0","dependencies":{"@agentclientprotocol/codex-acp":"2.5.0"}},"node_modules/@agentclientprotocol/codex-acp":{"version":"2.5.0","resolved":"https://registry.npmjs.org/@agentclientprotocol/codex-acp/-/codex-acp-2.5.0.tgz","integrity":"sha512-7e/4OhJwpvSTqsjiokoVYRV7O1XGem1CAsQgO1opmGYbRD5LvmydwDlJrldzQYO5TcPWueGzQ2Jdvyvp6l3qDw==","dependencies":{"@agentclientprotocol/sdk":"~2.1.0","@openai/codex":"^0.165.0","cross-spawn":"^7.0.6","diff":"^9.0.0","open":"^11.0.1","vscode-jsonrpc":"^9.0.1","zod":"^4.0.0"},"bin":{"codex-acp":"dist/index.js"}},"node_modules/@agentclientprotocol/sdk":{"version":"2.1.0","resolved":"https://registry.npmjs.org/@agentclientprotocol/sdk/-/sdk-2.1.0.tgz","integrity":"sha512-IuKjJmHLPzbmbg26eK9Jopd8AVxgLuu8fX114YzYAU6tLYclCo2DUzLL4vbCpYGr9mzvs2T0kigE3ZCueL06tg==","peerDependencies":{"@modelcontextprotocol/server":"^2.4.0","zod":"^3.25.76 || ^4.0.0"},"peerDependenciesMeta":{"@modelcontextprotocol/server":{"optional":true}}},"node_modules/@openai/codex":{"version":"0.165.0","resolved":"https://registry.npmjs.org/@openai/codex/-/codex-0.165.0.tgz","integrity":"sha512-aiwtQVp2KBhJld966CuU5bVfQ46VNB4mNTl6giX3WGZdt4euI3tv2RUqJpnupPNA8DXHg2z+RoQ0Zfw87dy8Lw==","bin":{"codex":"bin/codex.js"},"engines":{"node":">=16"},"optionalDependencies":{"@openai/codex-darwin-arm64":"npm:@openai/codex@0.165.0-darwin-arm64","@openai/codex-darwin-x64":"npm:@openai/codex@0.165.0-darwin-x64","@openai/codex-linux-arm64":"npm:@openai/codex@0.165.0-linux-arm64","@openai/codex-linux-x64":"npm:@openai/codex@0.165.0-linux-x64","@openai/codex-win32-arm64":"npm:@openai/codex@0.165.0-win32-arm64","@openai/codex-win32-x64":"npm:@openai/codex@0.165.0-win32-x64"}},"node_modules/@openai/codex-darwin-arm64":{"name":"@openai/codex","version":"0.165.0-darwin-arm64","resolved":"https://registry.npmjs.org/@openai/codex/-/codex-0.165.0-darwin-arm64.tgz","integrity":"sha512-MQ/Z0Xw9v08DHunnzodi9NwA844MI3+RO72IM8o0Lr/UemnlEoBMCxpojstxX6mf5ZQwUrIg0yekDd9cFZ29hg==","cpu":["arm64"],"optional":true,"os":["darwin"],"engines":{"node":">=16"}},"node_modules/@openai/codex-darwin-x64":{"name":"@openai/codex","version":"0.165.0-darwin-x64","resolved":"https://registry.npmjs.org/@openai/codex/-/codex-0.165.0-darwin-x64.tgz","integrity":"sha512-mxMtlntnUq0Xb8rjvHph3Ws045Q82BLbeKRRdkN70Es9mho/D/Blh1ShZvzQOnsoeVw8lbV9fOLjW1vncoufKQ==","cpu":["x64"],"optional":true,"os":["darwin"],"engines":{"node":">=16"}},"node_modules/@openai/codex-linux-arm64":{"name":"@openai/codex","version":"0.165.0-linux-arm64","resolved":"https://registry.npmjs.org/@openai/codex/-/codex-0.165.0-linux-arm64.tgz","integrity":"sha512-qdrYdcabxn3biX2qTtb/GuuMk20ZAQYxcmY7lHcp6CkAzyqsXbL0vIJFwWJr83/pNM+CUZH4YaTPns2kN7ZIfA==","cpu":["arm64"],"optional":true,"os":["linux"],"engines":{"node":">=16"}},"node_modules/@openai/codex-linux-x64":{"name":"@openai/codex","version":"0.165.0-linux-x64","resolved":"https://registry.npmjs.org/@openai/codex/-/codex-0.165.0-linux-x64.tgz","integrity":"sha512-FotDc7bVHwaommtsdDP8PPrH0a5IwC/t8H/LhdEcH4EBqgeYFRCtptiHcuwgvNRCLbTbOyFE/Ur6GzYCljgaSQ==","cpu":["x64"],"optional":true,"os":["linux"],"engines":{"node":">=16"}},"node_modules/@openai/codex-win32-arm64":{"name":"@openai/codex","version":"0.165.0-win32-arm64","resolved":"https://registry.npmjs.org/@openai/codex/-/codex-0.165.0-win32-arm64.tgz","integrity":"sha512-6HLE44VQECPITRZN85NCV/w268Fw/083VKe+5ReOKO9wlL6Kyq1j1mLP2vZ3rmr0goG/HOykrJpZZT0aUD1ntg==","cpu":["arm64"],"optional":true,"os":["win32"],"engines":{"node":">=16"}},"node_modules/@openai/codex-win32-x64":{"name":"@openai/codex","version":"0.165.0-win32-x64","resolved":"https://registry.npmjs.org/@openai/codex/-/codex-0.165.0-win32-x64.tgz","integrity":"sha512-f5LMyugPSnAovnTnR1N+SNHSTfWZ+ym5A4H3zZHz/zhuMGMGZD8IxUdlSUlEbiENYyPXrJ8G3Jh+CLyzTfQB6Q==","cpu":["x64"],"optional":true,"os":["win32"],"engines":{"node":">=16"}},"node_modules/bundle-name":{"version":"4.1.1","resolved":"https://registry.npmjs.org/bundle-name/-/bundle-name-4.1.1.tgz","integrity":"sha512-DdH81/zPLVS11EUgWq3tEu/xn+EzljlMYooDNdzWEnFha3R3NBMpMV1UqYIpjYHV/SgpFKMIX1Oh7o06SjM/oA==","dependencies":{"run-applescript":"^7.0.0"},"engines":{"node":">=18"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/cross-spawn":{"version":"7.0.6","resolved":"https://registry.npmjs.org/cross-spawn/-/cross-spawn-7.0.6.tgz","integrity":"sha512-uV2QOWP2nWzsy2aMp8aRibhi9dlzF5Hgh5SHaB9OiTGEyDTiJJyx0uy51QXdyWbtAHNua4XJzUKca3OzKUd3vA==","dependencies":{"path-key":"^3.1.0","shebang-command":"^2.0.0","which":"^2.0.1"},"engines":{"node":">= 8"}},"node_modules/default-browser":{"version":"5.5.1","resolved":"https://registry.npmjs.org/default-browser/-/default-browser-5.5.1.tgz","integrity":"sha512-m1pAzaJgZ/gssEqlOhJkPJp8Xly7QyW6xcrkUa2KKcDeDSEMP7X8xipU3snUcfisTQx0w1AGae+9UtJSfVnXGw==","dependencies":{"bundle-name":"^4.1.0","default-browser-id":"^5.0.0"},"engines":{"node":">=18"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/default-browser-id":{"version":"5.0.1","resolved":"https://registry.npmjs.org/default-browser-id/-/default-browser-id-5.0.1.tgz","integrity":"sha512-x1VCxdX4t+8wVfd1so/9w+vQ4vx7lKd2Qp5tDRutErwmR85OgmfX7RlLRMWafRMY7hbEiXIbudNrjOAPa/hL8Q==","engines":{"node":">=18"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/define-lazy-prop":{"version":"3.0.0","resolved":"https://registry.npmjs.org/define-lazy-prop/-/define-lazy-prop-3.0.0.tgz","integrity":"sha512-N+MeXYoqr3pOgn8xfyRPREN7gHakLYjhsHhWGT3fWAiL4IkAt0iDw14QiiEm2bE30c5XX5q0FtAA3CK5f9/BUg==","engines":{"node":">=12"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/diff":{"version":"9.0.0","resolved":"https://registry.npmjs.org/diff/-/diff-9.0.0.tgz","integrity":"sha512-svtcdpS8CgJyqAjEQIXdb3OjhFVVYjzGAPO8WGCmRbrml64SPw/jJD4GoE98aR7r25A0XcgrK3F02yw9R/vhQw==","engines":{"node":">=0.3.1"}},"node_modules/is-docker":{"version":"3.0.0","resolved":"https://registry.npmjs.org/is-docker/-/is-docker-3.0.0.tgz","integrity":"sha512-eljcgEDlEns/7AXFosB5K/2nCM4P7FQPkGc/DWLy5rmFEWvZayGrik1d9/QIY5nJ4f9YsVvBkA6kJpHn9rISdQ==","bin":{"is-docker":"cli.js"},"engines":{"node":"^12.20.0 || ^14.13.1 || >=16.0.0"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/is-in-ssh":{"version":"1.0.0","resolved":"https://registry.npmjs.org/is-in-ssh/-/is-in-ssh-1.0.0.tgz","integrity":"sha512-jYa6Q9rH90kR1vKB6NM7qqd1mge3Fx4Dhw5TVlK1MUBqhEOuCagrEHMevNuCcbECmXZ0ThXkRm+Ymr51HwEPAw==","engines":{"node":">=20"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/is-inside-container":{"version":"1.0.0","resolved":"https://registry.npmjs.org/is-inside-container/-/is-inside-container-1.0.0.tgz","integrity":"sha512-KIYLCCJghfHZxqjYBE7rEy0OBuTd5xCHS7tHVgvCLkx7StIoaxwNW3hCALgEUjFfeRk+MG/Qxmp/vtETEF3tRA==","dependencies":{"is-docker":"^3.0.0"},"bin":{"is-inside-container":"cli.js"},"engines":{"node":">=14.16"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/is-wsl":{"version":"3.1.1","resolved":"https://registry.npmjs.org/is-wsl/-/is-wsl-3.1.1.tgz","integrity":"sha512-e6rvdUCiQCAuumZslxRJWR/Doq4VpPR82kqclvcS0efgt430SlGIk05vdCN58+VrzgtIcfNODjozVielycD4Sw==","dependencies":{"is-inside-container":"^1.0.0"},"engines":{"node":">=16"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/isexe":{"version":"2.0.0","resolved":"https://registry.npmjs.org/isexe/-/isexe-2.0.0.tgz","integrity":"sha512-RHxMLp9lnKHGHRng9QFhRCMbYAcVpn69smSGcq3f36xjgVVWThj4qqLbTLlq7Ssj8B+fIQ1EuCEGI2lKsyQeIw=="},"node_modules/open":{"version":"11.0.4","resolved":"https://registry.npmjs.org/open/-/open-11.0.4.tgz","integrity":"sha512-++Zlftm0kVLPmzC06t6epuWmcRMDbI4z5P3NNX979WA/k23+NtSOynEGzsVfZwguKw2mi5umVgnBlJQMwRz4Pg==","dependencies":{"default-browser":"^5.5.1","define-lazy-prop":"^3.0.0","is-in-ssh":"^1.0.0","is-inside-container":"^1.0.0","powershell-utils":"^0.2.1","wsl-utils":"^1.0.0"},"engines":{"node":">=20"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/path-key":{"version":"3.1.1","resolved":"https://registry.npmjs.org/path-key/-/path-key-3.1.1.tgz","integrity":"sha512-ojmeN0qd+y0jszEtoY48r0Peq5dwMEkIlCOu6Q5f41lfkswXuKtYrhgoTpLnyIcHm24Uhqx+5Tqm2InSwLhE6Q==","engines":{"node":">=8"}},"node_modules/powershell-utils":{"version":"0.2.1","resolved":"https://registry.npmjs.org/powershell-utils/-/powershell-utils-0.2.1.tgz","integrity":"sha512-C+y9x90UElAddDZmV4qOx9W53B61PO7cIqWz2dQsWlwswuq4mr8NEwytdGKboYbQlGZ3awrkTeNvcZiZNHnQ8A==","engines":{"node":">=20"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/run-applescript":{"version":"7.1.0","resolved":"https://registry.npmjs.org/run-applescript/-/run-applescript-7.1.0.tgz","integrity":"sha512-DPe5pVFaAsinSaV6QjQ6gdiedWDcRCbUuiQfQa2wmWV7+xC9bGulGI8+TdRmoFkAPaBXk8CrAbnlY2ISniJ47Q==","engines":{"node":">=18"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/shebang-command":{"version":"2.0.0","resolved":"https://registry.npmjs.org/shebang-command/-/shebang-command-2.0.0.tgz","integrity":"sha512-kHxr2zZpYtdmrN1qDjrrX/Z1rR1kG8Dx+gkpK1G4eXmvXswmcE1hTWBWYUzlraYw1/yZp6YuDY77YtvbN0dmDA==","dependencies":{"shebang-regex":"^3.0.0"},"engines":{"node":">=8"}},"node_modules/shebang-regex":{"version":"3.0.0","resolved":"https://registry.npmjs.org/shebang-regex/-/shebang-regex-3.0.0.tgz","integrity":"sha512-7++dFhtcx3353uBaq8DDR4NuxBetBzC7ZQOhmTQInHEd6bSrXdiEyzCvG07Z44UYdLShWUyXt5M/yhz8ekcb1A==","engines":{"node":">=8"}},"node_modules/vscode-jsonrpc":{"version":"9.0.3","resolved":"https://registry.npmjs.org/vscode-jsonrpc/-/vscode-jsonrpc-9.0.3.tgz","integrity":"sha512-qETYf9PCl1lVfwR+oBmMfc4vP2nqLNA35ABxorw3j06+xlKRgDVxbLgKm4Y/xPL0YWdeDjLoI4ImICIT3nB0zQ==","engines":{"node":">=14.0.0"}},"node_modules/which":{"version":"2.0.2","resolved":"https://registry.npmjs.org/which/-/which-2.0.2.tgz","integrity":"sha512-BLI3Tl1TW3Pvl70l3yq3Y64i+awpwXqsGBYWkkqMtnbXgrMD+yj7rhW0kuEDxzJaYXGjEW5ogapKNMEKNMjibA==","dependencies":{"isexe":"^2.0.0"},"bin":{"node-which":"bin/node-which"},"engines":{"node":">= 8"}},"node_modules/wsl-utils":{"version":"1.0.1","resolved":"https://registry.npmjs.org/wsl-utils/-/wsl-utils-1.0.1.tgz","integrity":"sha512-c16PKLIRxBYpR3jSWsdS7SFp0COm5SOQdiFjY818dYFHJbMGuLBszpF07LBWmOS1uzrHa9VGdynsEgoeKy0oOQ==","dependencies":{"is-wsl":"^3.1.0","powershell-utils":"^0.2.0"},"engines":{"node":">=20"},"funding":{"url":"https://github.com/sponsors/sindresorhus"}},"node_modules/zod":{"version":"4.6.7","resolved":"https://registry.npmjs.org/zod/-/zod-4.6.7.tgz","integrity":"sha512-g8W2D2kU6a8untc053fX1uVBKzM7yqAxW/3zwk83+6RyF2+SKOuV+c0wBDhUwzV1PaGapmZH+rmcUzPf+3CGwg==","funding":{"url":"https://github.com/sponsors/colinhacks"}}}}"""

    /**
     * The install script for codex-acp [version]. For [VERSION] the lock above pins every package to its sha512; for a newer
     * version picked on « Mettre à jour », npm writes the lock from the registry first (each tarball still checked against
     * the registry's sha512 by `npm ci`). Then: both version checks, links switched, older folders removed.
     */
    fun installScript(version: String = VERSION): String {
        require(VERSION_RE.matches(version)) { "bad version" }
        val pkg = PACKAGE_JSON_TEMPLATE.replace("__V__", version)
        val lockStep = if (version == VERSION) {
            "cat > \"${'$'}T/package-lock.json\" <<'OUTLAW_EOF'\n$PACKAGE_LOCK\nOUTLAW_EOF\n"
        } else {
            "( cd \"${'$'}T\" && npm install --package-lock-only --ignore-scripts --no-audit --no-fund )\n"
        }
        return """
            set -e
            command -v npm >/dev/null || { echo "Codex: Node.js is missing" >&2; exit 1; }
            mkdir -p "$ROOT"
            T="${'$'}(mktemp -d "$ROOT/.tmp-XXXXXX")"
            trap 'rm -rf "${'$'}T"' EXIT
            cat > "${'$'}T/package.json" <<'OUTLAW_EOF'
        """.trimIndent() + "\n" + pkg + "\nOUTLAW_EOF\n" + lockStep + """
            ( cd "${'$'}T" && npm ci --no-audit --no-fund --ignore-scripts )
            V="${'$'}("${'$'}T/node_modules/.bin/codex-acp" --version 2>&1 | tail -n 1)"; echo "${'$'}V"
            [ "${'$'}V" = "@agentclientprotocol/codex-acp $version" ] || { echo "Codex: expected codex-acp $version" >&2; exit 1; }
            C="${'$'}(CODEX_HOME=$HOME "${'$'}T/node_modules/.bin/codex" --version 2>&1 | tail -n 1)"; echo "${'$'}C"
            echo "${'$'}C" | grep -q '^codex-cli ' || { echo "Codex: the codex binary did not start" >&2; exit 1; }
            rm -rf "$ROOT/$version"; mv "${'$'}T" "$ROOT/$version"; trap - EXIT
            cd "$ROOT"
            OLD="${'$'}(readlink current 2>/dev/null || true)"
            if [ -n "${'$'}OLD" ] && [ "${'$'}OLD" != "$version" ]; then ln -sfn "${'$'}OLD" previous; fi
            ln -sfn "$version" current
            KEEP_P="${'$'}(readlink previous 2>/dev/null || true)"
            for d in */; do d="${'$'}{d%/}"; case "${'$'}d" in current|previous|"$version"|"${'$'}KEEP_P") ;; *) rm -rf "$ROOT/${'$'}d" ;; esac; done
            mkdir -p $HOME
        """.trimIndent()
    }

    /** « Revenir à la version précédente »: swaps `current` and `previous` (fails when there is no previous folder). */
    val ROLLBACK = """
        set -e
        cd "$ROOT"
        P="${'$'}(readlink previous)"; C="${'$'}(readlink current)"
        [ -n "${'$'}P" ] && [ -x "$ROOT/${'$'}P/node_modules/.bin/codex-acp" ] || { echo "Codex: no previous version" >&2; exit 1; }
        ln -sfn "${'$'}P" current; ln -sfn "${'$'}C" previous
    """.trimIndent()

    /** The version a guest link points to ([CURRENT] or [PREVIOUS]), read on the host under [rootfs]; null when absent. */
    fun linkedVersion(rootfs: java.io.File, link: String): String? = runCatching {
        java.nio.file.Files.readSymbolicLink(java.io.File(rootfs, link.removePrefix("/")).toPath()).toString().trim()
    }.getOrNull()?.takeIf(VERSION_RE::matches)

    val CODEX = AcpEngineProfile(
        kind = AgentKind.CODEX,
        engineId = "codex",
        displayName = "Codex",
        binaryGuestPath = BIN.removePrefix("/"),
        launch = listOf(BIN),
        installCommand = installScript(VERSION),
        installDisplay = "install Codex $CODEX_VERSION with codex-acp $VERSION (every package sha512-checked)",
        environment = mapOf(
            "CODEX_HOME" to HOME,
            // Browser sign-in cannot open a browser inside the guest: the device code is shown by Outlaw instead.
            "NO_BROWSER" to "1",
            "INITIAL_AGENT_MODE" to START_MODE,
        ),
        versionCommand = "V=\"${'$'}($BIN --version 2>&1 | tail -n 1)\" && echo \"${'$'}V\" && echo \"${'$'}V\" | grep -q '^@agentclientprotocol/codex-acp '",
        tokenEnv = KEY_ENV,
        loginCommand = "CODEX_HOME=$HOME $CODEX_BIN login --device-auth",
        authMethodId = "api-key",
        planModeId = START_MODE,
    )
}
