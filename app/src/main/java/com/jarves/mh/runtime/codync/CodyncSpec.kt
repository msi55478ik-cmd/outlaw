package com.jarves.mh.runtime.codync

import java.io.File
import java.security.MessageDigest

/**
 * ENG-C: Codync (https://github.com/leepokai/Codync, Apache-2.0) as an optional « expérimental » engine.
 * Codync has no web UI (its clients are an iPhone app, Electron and a terminal UI), so Outlaw opens Codync's own TUI in
 * Outlaw's terminal (DECISION C125b / ENG-C-1). Everything here is pure and unit-tested (CodyncSpecTest).
 *
 * Security (MUST, ENG-C-2): upstream `codync-host serve` binds 0.0.0.0:19222 by default (host/src/main.rs:75-77 at
 * v2.20.0) and a bare `codync-host` with no subcommand also serves on 0.0.0.0 (main.rs:330). Outlaw only ever runs
 * `serve --bind 127.0.0.1` (the flag is main.rs:76-77, used by the one listener at main.rs:509-510), never a bare
 * invocation. The bearer token is created by the host inside the PRoot at $CODYNC_HOME/token (main.rs:315-317) and the
 * TUI reads it from there (main.rs:176-178): it never appears on a command line, in Outlaw's environment or in a log.
 */
object CodyncPins {
    const val VERSION = "2.20.0"
    const val TAG = "v2.20.0"
    const val ARCHIVE_URL = "https://github.com/leepokai/Codync/releases/download/v2.20.0/codync-host-linux-arm64.tar.gz"
    /** From the release's own codync-host-linux-arm64.tar.gz.sha256 asset, re-hashed on the downloaded file (ENG-C-3). */
    const val ARCHIVE_SHA256 = "fd640150f4d28990d42b904c65854946ed46adebbfb3cec88719f00f59401a6e"
    const val ARCHIVE_BYTES = 29_208_168L
    const val ARCHIVE_FILE = "codync-host-$VERSION-linux-arm64.tar.gz"
    /** The only two files Outlaw keeps (codync-screen and cua-driver are never extracted). */
    const val BINARY_ENTRY = "codync-host-linux-arm64/codync-host"
    const val LICENSE_ENTRY = "codync-host-linux-arm64/LICENSE"

    /** Shown before the download (« approximatif » for the installed size). */
    const val DOWNLOAD_MB = 29
    const val INSTALLED_MB_APPROX = 17

    const val GUEST_DIR = "/opt/codync"
    const val BINARY_GUEST_PATH = "/opt/codync/codync-host"
    const val HOME_GUEST_DIR = "/root/.codync"
    const val HOST = "127.0.0.1"
    const val PORT = 19222
}

class CodyncShaMismatch(expected: String, actual: String) :
    SecurityException("Codync archive sha256 mismatch: expected $expected, got $actual")

object CodyncArchive {
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Fail closed: anything but the exact pinned hash refuses the install before a single byte is extracted. */
    fun requirePinned(actual: String, expected: String = CodyncPins.ARCHIVE_SHA256) {
        val a = actual.trim().lowercase()
        if (!HEX64.matches(expected) || a != expected) throw CodyncShaMismatch(expected, a)
    }

    /** Which archive entries are kept, and where (relative to the guest dir); everything else is skipped. */
    fun keep(entryName: String): String? = when (entryName.removePrefix("./")) {
        CodyncPins.BINARY_ENTRY -> "codync-host"
        CodyncPins.LICENSE_ENTRY -> "LICENSE"
        else -> null
    }
}

/**
 * The one shell line « Ouvrir Codync » hands to Outlaw's terminal (run inside the PRoot): the host serves on loopback
 * only for as long as the TUI is open, then is stopped. If the host did not come up (port 19222 already taken by
 * something else), the TUI is NOT started, so our token is never sent to a stranger's server.
 */
object CodyncLaunch {
    fun command(port: Int = CodyncPins.PORT): String {
        require(port in 1024..65535) { "port" }
        val bin = CodyncPins.BINARY_GUEST_PATH
        val home = CodyncPins.HOME_GUEST_DIR
        return listOf(
            "mkdir -p $home",
            "chmod 700 $home",
            "export CODYNC_HOME=$home",
            "$bin serve --bind ${CodyncPins.HOST} --port $port >$home/host.log 2>&1 & CODYNC_PID=\$!",
            // IH24 (ENG-C RV SHOULD-1): Ctrl-C, a closed terminal or a killed shell still stops the host, so it never
            // outlives its terminal; the trap is cleared once the host is stopped.
            "trap 'kill \$CODYNC_PID 2>/dev/null' EXIT INT TERM HUP",
            "sleep 2",
            "if ! kill -0 \$CODYNC_PID 2>/dev/null; then echo \"Codync n’a pas démarré (port $port déjà pris ?). Rien n’a été ouvert.\"; else $bin tui --port $port; kill \$CODYNC_PID 2>/dev/null; wait \$CODYNC_PID 2>/dev/null; fi",
            "trap - EXIT INT TERM HUP",
        ).joinToString("; ")
    }

    /** What a launch line must hold before Outlaw runs it; anything else is refused (fail closed). */
    fun isLoopbackOnly(cmd: String): Boolean {
        if (cmd.contains("0.0.0.0") || cmd.contains("::") || cmd.contains("--token") || cmd.contains("CODYNC_TOKEN")) return false
        val bin = CodyncPins.BINARY_GUEST_PATH
        var serves = 0
        var i = cmd.indexOf(bin)
        while (i >= 0) {
            val rest = cmd.substring(i + bin.length).trimStart()
            when {
                rest.startsWith("serve ") -> {
                    if (!rest.startsWith("serve --bind ${CodyncPins.HOST} ")) return false
                    serves++
                }
                rest.startsWith("tui ") || rest.startsWith("tui;") -> Unit
                else -> return false // a bare `codync-host` serves on 0.0.0.0 (main.rs:330), any other subcommand is unknown here
            }
            i = cmd.indexOf(bin, i + bin.length)
        }
        return serves == 1
    }
}

object CodyncSecrets {
    /**
     * IH24 (ENG-C RV SHOULD-2): what the project terminal keeps for a finished command. A Codync launch line's output is
     * redacted before it is persisted in the project's terminal history; every other command's output is kept exactly.
     */
    fun forTranscript(command: String, output: String): String =
        if (command.contains(CodyncPins.BINARY_GUEST_PATH)) redact(output) else output

    /** Anything shown behind « Détails » or kept: the token (if known), any bearer value and token= values masked. */
    fun redact(text: String, vararg secrets: String?): String {
        var out = text
        secrets.filterNotNull().map { it.trim() }.filter { it.length >= 8 }.forEach { out = out.replace(it, "••••") }
        out = out.replace(Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+"), "$1••••")
        out = out.replace(Regex("(?i)(\"?token\"?\\s*[:=]\\s*\"?)[A-Za-z0-9._~+/=-]{8,}"), "$1••••")
        return out
    }
}
