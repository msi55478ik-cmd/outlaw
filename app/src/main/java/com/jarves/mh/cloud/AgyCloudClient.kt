package com.jarves.mh.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * v22-ag « Ordinateur cloud » (Guest 12:52Z: « c'est une nouvelle fonctionnalité, une VM »): Google's Antigravity
 * managed agent on the Gemini API — the Antigravity harness working in a Linux VM Google hosts for the key's project
 * (ai.google.dev/gemini-api/docs/antigravity-agent and /agent-environment, read 2026-10-26; preview).
 *
 * Measured 2026-10-26 12:56Z with a real key: POST /v1beta/interactions {agent, input, environment:"remote"} → 200 in
 * 43 s with `environment_id`; the VM is gVisor x86_64, 10 CPUs, 15 GB, Python 3.12, Node 22, apt, internet, no Java;
 * a second interaction on the same id saw the file uploaded in between (PUT /upload/v1beta/environments/{id}/files/…);
 * GET …/files?recursive=true listed it, GET …/files/{path}?alt=media returned the bytes, DELETE → 200 then 404.
 * Docs: idle after 15 min (auto-snapshot), kept 7 days, then 404. Compute free during the preview; tokens billed.
 *
 * The key is the person's Gemini API key from the Coffre (same as agy key mode); it only ever rides the
 * `x-goog-api-key` header and is never logged (error texts are cut and the key is scrubbed from them).
 */
class AgyCloudClient(
    private val key: () -> String?,
    private val transport: CloudTransport = HttpCloudTransport(),
    private val base: String = BASE,
) {
    companion object {
        const val BASE = "https://generativelanguage.googleapis.com"
        const val AGENT = "antigravity-preview-09-2026"
        const val DEFAULT_BUDGET = 300_000L
        val BUDGETS = listOf(100_000L, 300_000L, 1_000_000L, 3_000_000L)
        const val MAX_DOWNLOAD_BYTES = 512L * 1024 * 1024
        /** Free space kept on the phone before writing a download or the project tar. */
        const val MIN_FREE_BYTES = 200L * 1024 * 1024
    }

    private fun apiKey(): String = key()?.trim()?.takeIf { it.isNotEmpty() } ?: throw CloudException(CloudError.NO_KEY, "")

    private fun headers(json: Boolean): Map<String, String> = buildMap {
        put("x-goog-api-key", apiKey())
        if (json) put("Content-Type", "application/json")
    }

    private fun call(method: String, url: String, body: ByteArray? = null, json: Boolean = body != null, envCall: Boolean = false, vmCall: Boolean = false, contentType: String? = null): CloudResponse {
        val h = headers(json).toMutableMap()
        if (contentType != null) h["Content-Type"] = contentType
        val r = try {
            transport.exchange(method, url, h, body)
        } catch (e: IOException) {
            throw CloudException(CloudError.NETWORK, scrub(e.message.orEmpty()))
        }
        if (r.code !in 200..299) {
            val text = scrub(r.text().take(600))
            throw CloudException(CloudErrors.classify(r.code, text, envCall, vmCall), text, r.code)
        }
        return r
    }

    private fun scrub(s: String): String {
        val k = key()?.trim().orEmpty()
        return if (k.length >= 8) s.replace(k, "…") else s
    }

    /**
     * One task in the VM. [environment] null = a fresh VM. [background] true returns at once (status in_progress);
     * poll [interaction] until it is done.
     */
    fun run(input: String, environment: String?, budget: Long, background: Boolean = false): CloudRun {
        require(input.isNotBlank())
        val body = JSONObject()
            .put("agent", AGENT)
            .put("input", input)
            .put("environment", environment ?: "remote")
            .put("agent_config", JSONObject().put("type", "antigravity").put("max_total_tokens", budget.coerceIn(10_000L, 10_000_000L)))
        if (background) body.put("background", true).put("store", true)
        val r = call("POST", "$base/v1beta/interactions", body.toString().toByteArray(), envCall = environment != null, vmCall = environment != null)
        return CloudParse.run(r.text())
    }

    fun interaction(id: String): CloudRun =
        CloudParse.run(call("GET", "$base/v1beta/interactions/${seg(id)}").text())

    fun cancel(id: String) {
        call("POST", "$base/v1beta/interactions/${seg(id)}:cancel", "{}".toByteArray())
    }

    /** null when the VM is gone (expired after 7 days, or deleted). */
    fun environment(id: String): CloudEnv? = try {
        CloudParse.env(call("GET", "$base/v1beta/environments/${seg(id)}", envCall = true, vmCall = true).text())
    } catch (e: CloudException) {
        if (e.error == CloudError.EXPIRED) null else throw e
    }

    fun files(env: String, dir: String = "", recursive: Boolean = true): List<CloudFile> {
        val p = if (dir.isEmpty()) "" else "/" + CloudPaths.remote(dir)
        return CloudParse.files(call("GET", "$base/v1beta/environments/${seg(env)}/files$p?recursive=$recursive", envCall = true).text())
    }

    /** Downloads one file (or a folder as .tar) into [dest]; refuses past [MAX_DOWNLOAD_BYTES]. */
    fun download(env: String, path: String, dest: File, maxBytes: Long = MAX_DOWNLOAD_BYTES): Long {
        val r = call("GET", "$base/v1beta/environments/${seg(env)}/files/${CloudPaths.remote(path)}?alt=media", envCall = true)
        dest.parentFile?.mkdirs()
        // The file must fit with MIN_FREE_BYTES left over, and the write stops if the phone runs low meanwhile.
        val free = { dest.parentFile?.usableSpace ?: Long.MAX_VALUE }
        val refused = when {
            r.length > maxBytes -> CloudException(CloudError.TOO_BIG, "$maxBytes")
            free() < r.length.coerceAtLeast(0L) + MIN_FREE_BYTES -> CloudException(CloudError.DISK, "")
            else -> null
        }
        if (refused != null) {
            runCatching { r.body().close() } // release the connection before saying no
            throw refused
        }
        val tmp = File(dest.parentFile, ".${dest.name}.part")
        var n = 0L
        try {
            r.body().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val k = input.read(buf)
                        if (k < 0) break
                        n += k
                        if (n > maxBytes) throw CloudException(CloudError.TOO_BIG, "$maxBytes")
                        if (n % (4L * 1024 * 1024) < k && free() < MIN_FREE_BYTES) throw CloudException(CloudError.DISK, "")
                        out.write(buf, 0, k)
                    }
                }
            }
            if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
        } catch (e: IOException) {
            throw if ((dest.parentFile?.usableSpace ?: 0L) < 16L * 1024 * 1024 || "ENOSPC" in e.message.orEmpty()) CloudException(CloudError.DISK, "")
            else CloudException(CloudError.NETWORK, scrub(e.message.orEmpty()))
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        return n
    }

    /** Uploads [file] to [path] in the VM; [extract] unpacks a .tar there. [cancelled] is read every 64 KB sent. */
    fun upload(env: String, path: String, file: File, extract: Boolean = false, cancelled: () -> Boolean = { false }) {
        val q = if (extract) "?extract=true&overwrite=true" else "?overwrite=true"
        val type = if (extract) "application/x-tar" else "application/octet-stream"
        val r = try {
            transport.upload("$base/upload/v1beta/environments/${seg(env)}/files/${CloudPaths.remote(path)}${if (extract) "/" else ""}$q", headers(false) + ("Content-Type" to type), file, cancelled)
        } catch (e: UploadCancelled) {
            throw CloudException(CloudError.FAILED, "cancelled")
        } catch (e: IOException) {
            throw CloudException(CloudError.NETWORK, scrub(e.message.orEmpty()))
        }
        if (r.code !in 200..299) {
            val text = scrub(r.text().take(600))
            throw CloudException(CloudErrors.classify(r.code, text, envCall = true), text, r.code)
        }
    }

    fun delete(env: String) {
        try {
            call("DELETE", "$base/v1beta/environments/${seg(env)}", envCall = true, vmCall = true)
        } catch (e: CloudException) {
            if (e.error != CloudError.EXPIRED) throw e
        }
    }

    private fun seg(id: String): String {
        require(id.matches(Regex("[A-Za-z0-9_.:-]{1,200}")) && ".." !in id) { "bad id" }
        return id
    }
}

/** What went wrong, in words the card can say. */
enum class CloudError { NO_KEY, BAD_KEY, NO_ACCESS, QUOTA, EXPIRED, NOT_FOUND, API_CHANGED, NETWORK, SERVER, TOO_BIG, DISK, TIMEOUT, FAILED }

class CloudException(val error: CloudError, val detail: String, val code: Int = 0) : Exception("$error $code $detail")

object CloudErrors {
    /**
     * [envCall]: the call names a VM (its files or itself). Only a 404 that says the entity is not found counts as the
     * VM being gone (measured body: « Requested entity was not found. », code « not_found »); on a file path it is the
     * file that is missing ([CloudError.NOT_FOUND]) — the VM id is never forgotten on a guess.
     */
    fun classify(code: Int, body: String, envCall: Boolean, vmCall: Boolean = false): CloudError {
        val t = body.lowercase()
        // Only Google's JSON error naming the entity counts (measured: {"error":{"message":"Requested entity was not
        // found.","code":"not_found"}}); an HTML « Not Found » page (a moved endpoint, a proxy) never forgets the VM.
        // The VM is gone only when Google's JSON names the entity by code/status (never by message words: a moved
        // endpoint answers « Method not found. »). A file path's 404 only needs Google's JSON error (not an HTML page).
        val err = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
        val notFound = err != null && (err.optString("code").equals("not_found", true) || err.optString("status").equals("NOT_FOUND", true))
        val fileMissing = err != null && (notFound || "not found" in err.optString("message").lowercase())
        return when {
            code == 401 || "api key not valid" in t || "api_key_invalid" in t -> CloudError.BAD_KEY
            // Preview gating answers 403 too: that is not a refused key (the key works, the account lacks access).
            code == 403 && ("preview" in t || "allowlist" in t || "not enabled" in t || "has not been used" in t) -> CloudError.NO_ACCESS
            code == 403 && ("permission" in t || "api key" in t || "denied" in t) -> CloudError.BAD_KEY
            code == 429 || "resource_exhausted" in t || "quota" in t -> CloudError.QUOTA
            code == 404 && vmCall && notFound -> CloudError.EXPIRED
            code == 404 && envCall && !vmCall && fileMissing -> CloudError.NOT_FOUND
            code == 404 || (code == 400 && ("unknown name" in t || "invalid value" in t || "not supported" in t || "agent" in t)) -> CloudError.API_CHANGED
            code >= 500 -> CloudError.SERVER
            else -> CloudError.FAILED
        }
    }
}

data class CloudRun(
    val id: String,
    val status: String,
    val environmentId: String?,
    val text: String,
    val totalTokens: Long,
    val commands: List<String>,
) {
    val done get() = status == "completed" || status == "failed" || status == "cancelled" || status == "incomplete"
    val ok get() = status == "completed"
}

data class CloudEnv(val id: String, val status: String, val lastAccessed: String?, val fileCount: Long, val sizeBytes: Long) {
    /** « active » while a task runs; « idle » (snapshot, 15 min) and « offline » (kept 7 days) resume on the next task. */
    val state: CloudVmState get() = when (status.lowercase()) {
        "active", "running" -> CloudVmState.ACTIVE
        "idle", "offline", "stopped", "suspended" -> CloudVmState.SLEEPING
        else -> CloudVmState.SLEEPING
    }
}

enum class CloudVmState { NONE, ACTIVE, SLEEPING, EXPIRED }

data class CloudFile(val path: String, val directory: Boolean, val size: Long)

object CloudParse {
    fun run(text: String): CloudRun {
        val o = JSONObject(text)
        val steps = o.optJSONArray("steps") ?: JSONArray()
        val outs = ArrayList<String>()
        val cmds = ArrayList<String>()
        for (i in 0 until steps.length()) {
            val s = steps.optJSONObject(i) ?: continue
            when (s.optString("type")) {
                "model_output" -> s.optJSONArray("content")?.let { c ->
                    for (k in 0 until c.length()) c.optJSONObject(k)?.optString("text")?.takeIf { it.isNotBlank() }?.let(outs::add)
                }
                "code_execution_call" -> s.optJSONObject("arguments")?.optString("code")?.takeIf { it.isNotBlank() }?.let(cmds::add)
            }
        }
        val text2 = outs.joinToString("\n\n").ifEmpty { o.optString("output_text", "") }
        return CloudRun(
            id = o.optString("id"),
            status = o.optString("status", "unknown"),
            environmentId = o.optString("environment_id").takeIf { it.isNotEmpty() },
            text = text2,
            totalTokens = o.optJSONObject("usage")?.optString("total_tokens")?.toLongOrNull() ?: 0L,
            commands = cmds,
        )
    }

    fun env(text: String): CloudEnv {
        val o = JSONObject(text)
        return CloudEnv(
            id = o.optString("id"),
            status = o.optString("status", "unknown"),
            lastAccessed = o.optString("last_accessed").takeIf { it.isNotEmpty() },
            fileCount = o.optString("file_count").toLongOrNull() ?: 0L,
            sizeBytes = o.optString("size_bytes").toLongOrNull() ?: 0L,
        )
    }

    fun files(text: String): List<CloudFile> {
        val a = JSONObject(text).optJSONArray("files") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            CloudFile(it.optString("path"), it.optString("type") == "DIRECTORY", it.optString("size_bytes").toLongOrNull() ?: 0L)
        }.filter { it.path.isNotEmpty() }
    }
}

object CloudPaths {
    /**
     * A checked path inside the VM as the VM's tools see it (« build/Mon jeu été.apk »): relative, no « .. », no control
     * characters (C0, DEL, C1), no format character (bidi controls, zero-width marks, BOM), no lone surrogate, no line
     * or paragraph separator (U+2028/U+2029) and no backtick, so the path pasted in
     * the agent's prompt between backticks stays one quoted token. Throws IllegalArgumentException otherwise (an empty
     * artefact name included).
     */
    fun clean(path: String): String {
        val trimmed = path.trim().trimStart('/')
        require(trimmed.isNotEmpty() && trimmed.length <= 512) { "empty path" }
        val parts = trimmed.split('/').filter { it.isNotEmpty() }
        require(parts.none { it == ".." || it == "." || it.any(::unsafe) || loneSurrogate(it) }) { "bad path" }
        return parts.joinToString("/")
    }

    private fun unsafe(c: Char): Boolean =
        c.code < 32 || c.code in 0x7f..0x9f || c == '\u2028' || c == '\u2029' || c == '`' ||
            Character.getType(c) == Character.FORMAT.toInt() // bidi controls, zero-width marks, BOM

    /** A high surrogate not followed by a low one, or a low one not preceded by a high one (an emoji pair is fine). */
    private fun loneSurrogate(s: String): Boolean = s.indices.any { i ->
        val c = s[i]
        (c.isHighSurrogate() && (i + 1 >= s.length || !s[i + 1].isLowSurrogate())) ||
            (c.isLowSurrogate() && (i == 0 || !s[i - 1].isHighSurrogate()))
    }

    /** [clean], percent-encoded once per segment for a URL (« build/Mon%20jeu%20%C3%A9t%C3%A9.apk »). */
    fun remote(path: String): String =
        clean(path).split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /** Where a download lands on the phone: inside [root]/cloud, plain file name, never outside. */
    fun localTarget(root: File, remotePath: String, directory: Boolean): File {
        // Letters, combining marks (Devanagari vowel signs, virama, nukta) and digits of any script are kept (« Mon jeu
        // été.apk », « फ़ाइल.apk »), composed first; anything else becomes « _ ».
        val raw = java.text.Normalizer.normalize(remotePath.trimEnd('/').substringAfterLast('/'), java.text.Normalizer.Form.NFC).trim()
        val name = raw.replace(Regex("[^\\p{L}\\p{M}\\p{N}._ -]"), "_").trimStart('.').trim().ifEmpty { "file" }.take(120)
            .let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }
        val link = File(root, "cloud")
        require(!java.nio.file.Files.isSymbolicLink(link.toPath())) { "cloud is a link" }
        val dir = link.canonicalFile
        require(dir.parentFile == root.canonicalFile) { "outside" }
        val f = File(dir, if (directory) "$name.tar" else name).canonicalFile
        require(f.parentFile == dir) { "outside" }
        return f
    }
}

class CloudResponse(val code: Int, val length: Long = -1L, private val stream: () -> InputStream) {
    fun body(): InputStream = stream()
    fun text(): String = stream().use { it.readBytes().toString(Charsets.UTF_8) }
}

/** The wire, swappable for tests. */
interface CloudTransport {
    @Throws(IOException::class)
    fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse

    /** Sends [file]; throws [UploadCancelled] as soon as [cancelled] turns true (checked every 64 KB). */
    @Throws(IOException::class)
    fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse
}

/** Annuler while a file is being sent: the connection is dropped, Google keeps a partial upload it never extracts. */
class UploadCancelled : IOException("cancelled")

class HttpCloudTransport(private val readTimeoutMs: Int = 10 * 60_000) : CloudTransport {
    private fun open(method: String, url: String, headers: Map<String, String>): HttpURLConnection {
        val u: URL = URI(url).toURL()
        require(u.protocol == "https") { "https only" }
        return (u.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
    }

    private fun answer(c: HttpURLConnection): CloudResponse {
        val code = c.responseCode
        return CloudResponse(code, c.contentLengthLong) { (if (code >= 400) c.errorStream else c.inputStream) ?: ByteArray(0).inputStream() }
    }

    override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
        val c = open(method, url, headers)
        if (body != null) {
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
        }
        return answer(c)
    }

    override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse {
        val c = open("PUT", url, headers)
        c.doOutput = true
        c.setFixedLengthStreamingMode(file.length())
        try {
            c.outputStream.use { out ->
                file.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) throw UploadCancelled()
                        val k = input.read(buf)
                        if (k < 0) break
                        out.write(buf, 0, k)
                    }
                }
            }
        } catch (e: IOException) {
            c.disconnect() // Annuler (UploadCancelled) or a broken connection: never leave the socket open
            throw e
        }
        return answer(c)
    }
}
