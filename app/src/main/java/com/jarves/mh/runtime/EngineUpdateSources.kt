package com.jarves.mh.runtime

import org.json.JSONObject

/**
 * OUTLAW 0.2.1 (Guest 2026-11-02 15:30 PT: « Ajoute aussi un système pour pouvoir mettre à jour les moteurs »): where a newer
 * engine is read, and how its answer is checked. Read ONLY when the person checks (Moteurs › « Vérifier les mises à jour »,
 * or the quiet once-a-day check on app open) and installed ONLY on their « Mettre à jour » tap — never at app start, never
 * in silence (the 2026-10-14 bump came from an install on every start; AgyPin keeps the start check on the recorded build).
 * Pure parsing and comparison, so every rule is tested on the JVM.
 */
object EngineUpdateSources {
    /** Google's own manifest of the newest Antigravity CLI linux-arm64 build (the one install.sh reads). */
    const val AGY_MANIFEST_URL = "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/linux_arm64.json"

    /** npm's newest Codex ACP adapter (it carries its matching Codex). */
    const val CODEX_NPM_LATEST_URL = "https://registry.npmjs.org/@agentclientprotocol/codex-acp/latest"

    /** At most one quiet check a day. */
    const val CHECK_EVERY_MS: Long = 24L * 60 * 60 * 1000

    private val VERSION = Regex("""\d{1,4}\.\d{1,4}\.\d{1,4}""")
    private val SHA512 = Regex("[0-9a-f]{128}")
    private const val AGY_URL_PREFIX = "https://storage.googleapis.com/antigravity-public/antigravity-cli/"
    private const val AGY_URL_SUFFIX = "/linux-arm/cli_linux_arm64.tar.gz"

    /**
     * Google's manifest as an installable build, or null when anything is off: a version that is not x.y.z, an archive
     * outside Google's own bucket or for another platform, or a checksum that is not a sha512.
     */
    fun parseAgyManifest(raw: String?): AgyPin.Build? = runCatching {
        val o = JSONObject(raw.orEmpty())
        val version = o.getString("version").trim()
        val url = o.getString("url").trim()
        val sha = o.getString("sha512").trim().lowercase()
        if (!VERSION.matches(version)) return null
        if (!url.startsWith("$AGY_URL_PREFIX$version-") || !url.endsWith(AGY_URL_SUFFIX) || url.contains("..")) return null
        if (!SHA512.matches(sha)) return null
        AgyPin.Build(version, url, sha)
    }.getOrNull()

    /** npm's `latest` answer for a package: its version when it is a plain x.y.z (no pre-release), else null. */
    fun parseNpmLatest(raw: String?): String? = runCatching {
        JSONObject(raw.orEmpty()).getString("version").trim().takeIf(VERSION::matches)
    }.getOrNull()

    /** True when [candidate] is a newer plain release than [current] (numeric x.y.z comparison). */
    fun newer(candidate: String?, current: String?): Boolean {
        val a = candidate?.trim()?.takeIf(VERSION::matches) ?: return false
        val b = current?.trim()?.takeIf(VERSION::matches) ?: return true
        val x = a.split('.').map(String::toInt)
        val y = b.split('.').map(String::toInt)
        for (i in 0 until 3) if (x[i] != y[i]) return x[i] > y[i]
        return false
    }

    /** Whether the quiet daily check is due ([last] 0 = never ran). A clock set back counts as due. */
    fun dailyCheckDue(last: Long, now: Long): Boolean = last <= 0L || now < last || now - last >= CHECK_EVERY_MS
}
