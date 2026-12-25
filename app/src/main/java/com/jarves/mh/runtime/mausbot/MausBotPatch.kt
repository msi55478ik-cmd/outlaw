package com.jarves.mh.runtime.mausbot

import java.io.File
import java.security.MessageDigest

/**
 * ENGM3-a (RV-ENGM MUST-1): MausBot's upstream SERVICE_ALLOW lets any session-less loopback caller (on a phone, ANY
 * installed app) list every bot with its conversation (GET /api/bots?messages=N), read threads and attachments and start
 * bot turns (POST .../messages/guarded, .../tasks). Right after the pinned package's sha256 check and extraction, and
 * before the first start, Outlaw rewrites that list (in the bundled dist-server/index.js the server really runs, and in
 * the module copy server/request-auth.js) down to health, auth/session, edition, brand and /api/internal/ (whose
 * capability bearer the handler checks; MausBot's own drivers use only those). The health route also echoes the
 * per-start nonce Outlaw passes in [MausBotStartChecks.NONCE_ENV] (ENGM3-c), so Outlaw can tell its own server from an
 * impostor on 8799.
 *
 * Each edit must match exactly once in the pinned original, and every patched file is pinned by a second sha256
 * ([FilePatch.patchedSha256], measured on x64 with node 24.22.0 + 0.1.144 on Nov 7 2026, the bundle now minified; the patched server was run and every
 * dropped route answered 403): any difference = refuse to
 * install and refuse to start (fail closed). Pure (no Android): unit-tested in MausBotPatchTest.
 */
object MausBotPatch {
    /** Written in the patch marker file once [patchInPlace] succeeded. */
    const val MARK = "outlaw-engm3-1"

    class Edit(val original: String, val patched: String)

    class FilePatch(val path: String, val originalSha256: String, val patchedSha256: String, val edits: List<Edit>)

    internal const val INDEX_ALLOW_ORIGINAL = "SERVICE_ALLOW=[{methods:[\"GET\"],path:/^\\/api\\/health\$/},{methods:[\"GET\"],path:/^\\/api\\/auth\\/session\$/},{methods:[\"GET\"],path:/^\\/api\\/edition\$/},{methods:[\"GET\"],path:/^\\/api\\/brand\$/},{methods:[\"GET\"],path:/^\\/api\\/bots\$/},{methods:[\"GET\"],path:/^\\/api\\/threads\\/[\\w-]+\\/messages\$/},{methods:[\"GET\"],path:/^\\/api\\/attachments\\/[\\w.-]+\$/},{methods:[\"POST\"],path:/^\\/api\\/bots\\/[\\w-]+\\/tasks\$/},{methods:[\"POST\"],path:/^\\/api\\/bots\\/[\\w-]+\\/messages\\/guarded\$/},\n{methods:[\"GET\"],path:/^\\/api\\/bots\\/[\\w-]+\\/requests\\/[\\w-]+\$/},{methods:[\"POST\"],path:/^\\/api\\/bots\\/[\\w-]+\\/requests\\/[\\w-]+\\/interrupt\$/},{methods:[\"DELETE\"],path:/^\\/api\\/bots\\/[\\w-]+\\/queue\\/[\\w-]+\$/},{methods:[\"POST\"],path:/^\\/api\\/threads\\/[\\w-]+\\/respond\$/},{methods:[\"GET\",\"POST\",\"PUT\",\"PATCH\",\"DELETE\"],path:/^\\/api\\/internal\\//},{methods:[\"POST\"],path:/^\\/api\\/testing\\/internal-capability\$/}];"
    internal const val INDEX_ALLOW_PATCHED = "SERVICE_ALLOW=[/* Outlaw ENGM3-a: any app on the phone is a session-less loopback caller; it gets health and identity only. */{methods:[\"GET\"],path:/^\\/api\\/health\$/},{methods:[\"GET\"],path:/^\\/api\\/auth\\/session\$/},{methods:[\"GET\"],path:/^\\/api\\/edition\$/},{methods:[\"GET\"],path:/^\\/api\\/brand\$/},{methods:[\"GET\",\"POST\",\"PUT\",\"PATCH\",\"DELETE\"],path:/^\\/api\\/internal\\//}];"
    internal const val INDEX_HEALTH_ORIGINAL = "app:\"openmausbot\",pid:process.pid,"
    internal const val INDEX_HEALTH_PATCHED = "app:\"openmausbot\",outlawNonce:String(process.env.OUTLAW_START_NONCE||\"\"),pid:process.pid,"
    internal const val AUTH_ALLOW_ORIGINAL = "export const SERVICE_ALLOW = [\n    { methods: [\"GET\"], path: /^\\/api\\/health\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/auth\\/session\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/edition\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/brand\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/bots\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/threads\\/[\\w-]+\\/messages\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/attachments\\/[\\w.-]+\$/ },\n    { methods: [\"POST\"], path: /^\\/api\\/bots\\/[\\w-]+\\/tasks\$/ },\n    { methods: [\"POST\"], path: /^\\/api\\/bots\\/[\\w-]+\\/messages\\/guarded\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/bots\\/[\\w-]+\\/requests\\/[\\w-]+\$/ },\n    { methods: [\"POST\"], path: /^\\/api\\/bots\\/[\\w-]+\\/requests\\/[\\w-]+\\/interrupt\$/ },\n    { methods: [\"DELETE\"], path: /^\\/api\\/bots\\/[\\w-]+\\/queue\\/[\\w-]+\$/ },\n    { methods: [\"POST\"], path: /^\\/api\\/threads\\/[\\w-]+\\/respond\$/ }, // decline only: see the handler\n    { methods: [\"GET\", \"POST\", \"PUT\", \"PATCH\", \"DELETE\"], path: /^\\/api\\/internal\\// }, // capability bearer checked in the handler\n    { methods: [\"POST\"], path: /^\\/api\\/testing\\/internal-capability\$/ }, // exists only with its private key\n];\n"
    internal const val AUTH_ALLOW_PATCHED = "export const SERVICE_ALLOW = [\n    // Outlaw ENGM3-a: any app on the phone is a session-less loopback caller; it gets health and identity only.\n    { methods: [\"GET\"], path: /^\\/api\\/health\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/auth\\/session\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/edition\$/ },\n    { methods: [\"GET\"], path: /^\\/api\\/brand\$/ },\n    { methods: [\"GET\", \"POST\", \"PUT\", \"PATCH\", \"DELETE\"], path: /^\\/api\\/internal\\// }, // capability bearer checked in the handler\n];\n"

    val INDEX = FilePatch(
        path = "dist-server/index.js",
        originalSha256 = "311abcedad62220d00970d627a5ab82bf2ed069b6749d6708c08137bce1c091d",
        patchedSha256 = "d694204ddaefec226acf965839c5731a552be16ebaa082bd583bcb973c3fea0f",
        edits = listOf(Edit(INDEX_ALLOW_ORIGINAL, INDEX_ALLOW_PATCHED), Edit(INDEX_HEALTH_ORIGINAL, INDEX_HEALTH_PATCHED)),
    )
    val REQUEST_AUTH = FilePatch(
        path = "dist-server/server/request-auth.js",
        originalSha256 = "cd36862b2bf1d1481521e175fecfcc51139efba7bb4fe63f74ee1e5bc3a4b3e1",
        patchedSha256 = "7c2040653e8a7ff77f3f048c8ef42f29b683872efe4b2a5b51378babc827a26e",
        edits = listOf(Edit(AUTH_ALLOW_ORIGINAL, AUTH_ALLOW_PATCHED)),
    )
    val FILES = listOf(INDEX, REQUEST_AUTH)

    /** The only routes a session-less local caller may still reach after the patch. */
    val SESSIONLESS_KEPT = listOf("/api/health", "/api/auth/session", "/api/edition", "/api/brand", "/api/internal/")

    class PatchException(message: String) : IllegalStateException(message)

    /** Applies [patch]'s edits to [original]; every edit must match exactly once. */
    fun apply(original: ByteArray, patch: FilePatch): ByteArray {
        var bytes = original
        for (edit in patch.edits) {
            val needle = edit.original.toByteArray(Charsets.UTF_8)
            val at = indexOf(bytes, needle, 0)
            if (at < 0) throw PatchException("${patch.path}: expected text not found")
            if (indexOf(bytes, needle, at + 1) >= 0) throw PatchException("${patch.path}: expected text found twice")
            val replacement = edit.patched.toByteArray(Charsets.UTF_8)
            val out = ByteArray(bytes.size - needle.size + replacement.size)
            System.arraycopy(bytes, 0, out, 0, at)
            System.arraycopy(replacement, 0, out, at, replacement.size)
            System.arraycopy(bytes, at + needle.size, out, at + replacement.size, bytes.size - at - needle.size)
            bytes = out
        }
        return bytes
    }

    /** Patches the extracted package under [root] in place, then checks each file against its second pin. */
    fun patchInPlace(root: File) {
        for (p in FILES) {
            val file = File(root, p.path)
            val original = file.readBytes()
            if (sha256(original) != p.originalSha256) throw PatchException("${p.path}: not the pinned original")
            val patched = apply(original, p)
            if (sha256(patched) != p.patchedSha256) throw PatchException("${p.path}: patched file does not match its pin")
            val staged = File(file.parentFile, file.name + ".outlaw-patch")
            staged.writeBytes(patched)
            if (!staged.renameTo(file)) { staged.delete(); throw PatchException("${p.path}: could not replace") }
            if (sha256(file) != p.patchedSha256) throw PatchException("${p.path}: written file does not match its pin")
        }
    }

    /** True only when every patched file under [root] is byte-for-byte the pinned patched file. */
    fun verify(root: File): Boolean = runCatching { FILES.all { sha256(File(root, it.path)) == it.patchedSha256 } }.getOrDefault(false)

    /** The JavaScript regexes of a SERVICE_ALLOW block, as Java regexes (the tests pin what the patch drops). */
    fun allowRegexes(block: String): List<Regex> =
        Regex("path: ?/(.+?)/ ?\\}").findAll(block).map { Regex(it.groupValues[1].replace("\\/", "/")) }.toList()

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun indexOf(hay: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return -1
        val first = needle[0]
        val last = hay.size - needle.size
        var i = from
        while (i <= last) {
            if (hay[i] == first) {
                var j = 1
                while (j < needle.size && hay[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }
}
