package com.jarves.mh.runtime.mausbot

/**
 * ENG-M: MausBot (OpenMausBot), an optional « expérimental » engine like OpenCode. Everything here is pure (no Android),
 * so the pins, the serve command line and the redaction rules are unit-tested (MausBotSpecTest).
 *
 * Security (MUST, ENGM-2): Android apps share the loopback interface and MausBot's default (« owner » loopback trust)
 * hands full control to any local caller. Outlaw therefore always starts the server with OMB_LOOPBACK_TRUST=service:
 * a session-less loopback caller may reach only MausBot's own SERVICE_ALLOW routes (health, identity, bot capability
 * routes), never settings, keys, people, pairing or approvals. The pairing code is minted with a random owner token that
 * only Outlaw holds (written once on the server's stdin, never on its command line or environment), and the WebView
 * signs in with that single-use code (MausBot's /pair page sets an HttpOnly session cookie in the WebView's own jar).
 */
object MausBotPins {
    const val VERSION = "0.1.144"
    const val PACKAGE_URL = "https://registry.npmjs.org/openmausbot/-/openmausbot-0.1.144.tgz"
    const val PACKAGE_SHA256 = "ce76ff384d053fa22e138cd8b8c9094bffabe62e902e9a8db427f88d2e35f39b"
    const val PACKAGE_BYTES = 18_452_101L

    const val NODE_VERSION = "24.22.0"
    /** gzip, not xz: the app's commons-compress has no xz codec (ENGM-3); 58 MB instead of 31 MB. */
    const val NODE_URL = "https://nodejs.org/dist/v24.22.0/node-v24.22.0-linux-arm64.tar.gz"
    const val NODE_SHA256 = "b7e7991d5407815adfa74a2a9cd4db683552c8ce32ff4a295c22e972849c3f5d"
    const val NODE_BYTES = 57_997_377L
    /** The one file Outlaw keeps from the Node archive (npm and headers are not needed to serve). */
    const val NODE_ARCHIVE_ENTRY = "node-v24.22.0-linux-arm64/bin/node"
    const val NODE_LICENSE_ENTRY = "node-v24.22.0-linux-arm64/LICENSE"

    /** Approximate, shown before the download (« approximatif »). */
    const val DOWNLOAD_MB_APPROX = 76
    const val INSTALLED_MB_APPROX = 195

    const val NODE_GUEST_PATH = "/opt/outlaw-node24/bin/node"
    const val PACKAGE_GUEST_DIR = "/opt/openmausbot"
    /** The server itself (cli.js would drop OMB_CLI_OWNER_STDIN and run its own guided start). */
    const val SERVER_GUEST_ENTRY = "/opt/openmausbot/dist-server/index.js"
    const val DATA_GUEST_DIR = "/root/.openmausbot"

    const val PORT = 8799
    const val HOST = "127.0.0.1"
    const val HEALTH_PATH = "/api/health"
    const val PAIRING_PATH = "/api/auth/pairing"
    const val OWNER_HEADER = "x-openmausbot-cli-owner"

    /** OpenBot is never installed: its web app talks to the person's own server (PC or VPS). */
    const val OPENBOT_URL = "https://openbot.run/app"

    data class Download(val name: String, val url: String, val sha256: String, val bytes: Long, val fileName: String)

    /** Install plan, in order; each file resumes from its .part with a Range request (RuntimeInstaller.downloadVerified). */
    val downloads: List<Download> = listOf(
        Download("Node.js $NODE_VERSION", NODE_URL, NODE_SHA256, NODE_BYTES, "node-v$NODE_VERSION-linux-arm64.tar.gz"),
        Download("OpenMausBot $VERSION", PACKAGE_URL, PACKAGE_SHA256, PACKAGE_BYTES, "openmausbot-$VERSION.tgz"),
    )
}

/** The exact process Outlaw starts inside the PRoot. Never carries the owner token or a pairing code. */
data class MausBotServeSpec(val command: List<String>, val environment: Map<String, String>) {
    companion object {
        fun create(port: Int = MausBotPins.PORT): MausBotServeSpec {
            require(port in 1024..65535) { "port" }
            return MausBotServeSpec(
                command = listOf(MausBotPins.NODE_GUEST_PATH, MausBotPins.SERVER_GUEST_ENTRY),
                environment = linkedMapOf(
                    "OMB_PORT" to port.toString(),
                    // Fail closed: never the « owner » loopback default (ENGM-2).
                    "OMB_LOOPBACK_TRUST" to "service",
                    // The owner token arrives on stdin only (never argv/env, never a log line).
                    "OMB_CLI_OWNER_STDIN" to "1",
                    "OMB_DATA_DIR" to MausBotPins.DATA_GUEST_DIR,
                    "HOME" to "/root",
                    "BROWSER" to "true",
                    "NO_COLOR" to "1",
                ),
            )
        }

        /** What a serve spec must hold before Outlaw runs it; anything else is refused (fail closed). */
        fun isLockedDown(spec: MausBotServeSpec): Boolean =
            spec.environment["OMB_LOOPBACK_TRUST"] == "service" &&
                spec.environment["OMB_CLI_OWNER_STDIN"] == "1" &&
                spec.environment.keys.none { it == "OMB_PUBLIC_URL" || it == "OMB_LOCAL_BROWSER_TRUST" || it.startsWith("OMB_ADMIN") } &&
                spec.command.none { it == "--no-pair" || it == "--tunnel" || it == "--tailscale" || it.startsWith("--public-url") || it == "--domain" }
    }
}

object MausBotSecrets {
    private val CODE = Regex("^[A-Za-z0-9]{2,12}(-[A-Za-z0-9]{2,12}){0,5}$")
    private val TOKEN = Regex("^[A-Za-z0-9_-]{43}$")

    fun isOwnerToken(value: String): Boolean = TOKEN.matches(value)
    fun isPairingCode(value: String): Boolean = CODE.matches(value)

    /** The URL the WebView opens once to sign in (MausBot's own /pair page, single-use code in the fragment). */
    fun pairUrl(code: String, port: Int = MausBotPins.PORT): String {
        require(isPairingCode(code)) { "pairing code" }
        return "http://${MausBotPins.HOST}:$port/pair#code=$code"
    }

    /** Text shown behind « Détails » or kept anywhere: every known secret and every session-looking value masked. */
    fun redact(text: String, vararg secrets: String?): String {
        var out = text
        secrets.filterNotNull().filter { it.length >= 4 }.forEach { out = out.replace(it, "••••") }
        out = out.replace(Regex("omb_sess_[A-Za-z0-9_-]+"), "omb_sess_••••")
        out = out.replace(Regex("(?i)(code=)[A-Za-z0-9-]+"), "$1••••")
        return out
    }
}
