package com.jarves.mh.outlaw.assets

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.UnknownHostException

/**
 * 2.2 « connecte-les à Tripo et autres » (Guest 12:03Z): one layer for 3D assets coming from outside — free libraries
 * (search → download into the project) and text/image→3D generators (submit → poll with progress → download a GLB into
 * the project). Every result is honest: no key, quota/credits, offline, or the provider's own words. Keys live in the
 * Coffre (read by [keys] at each call), never logged, never in a tool output or [toString].
 *
 * Measured/read 2026-10-26: Poly Haven (no key, CC0, tested live: 521 models, glTF 1k/2k/4k); Sketchfab (user token,
 * downloadable CC models only, licence per model); Tripo (key; V2 retired 31/10/2026, V3 at openapi.tripo3d.ai/v3);
 * Meshy (key; free plan 100 credits/month per its docs); Hyper3D Rodin (key; api.hyper3d.com/api/v2); Hunyuan3D
 * (Tencent Cloud SecretId/SecretKey signed requests, paid).
 */
enum class AssetProvider(val id: String, val label: String, val kind: Kind, val keySlot: String?, val host: String) {
    POLYHAVEN("polyhaven", "Poly Haven", Kind.LIBRARY, null, "api.polyhaven.com"),
    SKETCHFAB("sketchfab", "Sketchfab", Kind.LIBRARY, "assets.sketchfab.token", "api.sketchfab.com"),
    TRIPO("tripo", "Tripo", Kind.GENERATOR, "assets.tripo.key", "openapi.tripo3d.ai"),
    MESHY("meshy", "Meshy", Kind.GENERATOR, "assets.meshy.key", "api.meshy.ai"),
    RODIN("rodin", "Hyper3D Rodin", Kind.GENERATOR, "assets.rodin.key", "api.hyper3d.com"),
    HUNYUAN("hunyuan", "Hunyuan3D", Kind.GENERATOR, "assets.hunyuan.key", "ai3d.tencentcloudapi.com");

    enum class Kind { LIBRARY, GENERATOR }

    companion object {
        fun of(id: String?): AssetProvider? = entries.firstOrNull { it.id == id?.trim()?.lowercase() }
        /** Where downloads and generated models land in the project (files, memory, Blender and Godot see them). */
        const val PROJECT_DIR = "assets/3d"
    }
}

/** One answer from a provider. Never carries a key. */
sealed interface AssetResult<out T> {
    data class Ok<T>(val value: T) : AssetResult<T>
    data class NoKey(val provider: AssetProvider) : AssetResult<Nothing>
    data class Quota(val provider: AssetProvider, val message: String) : AssetResult<Nothing>
    data object Offline : AssetResult<Nothing>
    data class Failed(val message: String) : AssetResult<Nothing>
}

/** A library hit, with the licence the person must see. */
data class AssetHit(val provider: AssetProvider, val id: String, val name: String, val licence: String, val tags: List<String> = emptyList())

/** A generation job's state ([progress] 0..1 when the provider says). */
data class AssetJob(val provider: AssetProvider, val id: String, val status: Status, val progress: Float?, val modelUrl: String? = null, val message: String? = null) {
    enum class Status { QUEUED, RUNNING, DONE, FAILED }
}

interface AssetLibrary {
    val provider: AssetProvider
    suspend fun search(query: String, limit: Int): AssetResult<List<AssetHit>>
    /** Downloads [hit] (glTF/GLB and its textures) into [dir]; returns the main model file. */
    suspend fun download(hit: AssetHit, dir: File, maxBytes: Long = MAX_DOWNLOAD_BYTES): AssetResult<File>

    companion object { const val MAX_DOWNLOAD_BYTES = 80L * 1024 * 1024 }
}

interface AssetGenerator {
    val provider: AssetProvider
    suspend fun submit(prompt: String, imageFile: File? = null): AssetResult<AssetJob>
    suspend fun poll(jobId: String): AssetResult<AssetJob>
    suspend fun download(job: AssetJob, dir: File, maxBytes: Long = AssetLibrary.MAX_DOWNLOAD_BYTES): AssetResult<File>
}

/** The smallest HTTP the providers need; a fake in tests. */
interface AssetHttp {
    /** GET [url] → status + body text (headers: auth when a key is involved). Throws IOException when offline. */
    suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): Pair<Int, String>
    /** GET [url] into [dest], at most [maxBytes]; returns bytes written, or -1 when the cap was hit. */
    suspend fun download(url: String, dest: File, maxBytes: Long, headers: Map<String, String> = emptyMap()): Long
}

/** [AssetHttp] on HttpURLConnection; https only. */
class UrlAssetHttp(private val timeoutMs: Int = 20_000) : AssetHttp {
    companion object { const val MAX_TEXT_BYTES = 8 * 1024 * 1024 }

    private fun open(url: String, headers: Map<String, String>): HttpURLConnection {
        val u = URI(url)
        require(u.scheme == "https") { "https only" }
        return (u.toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs; readTimeout = timeoutMs
            setRequestProperty("User-Agent", "Outlaw/2.2 (Android)")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
    }

    override suspend fun getText(url: String, headers: Map<String, String>): Pair<Int, String> = withContext(Dispatchers.IO) {
        val c = open(url, headers)
        try {
            val code = c.responseCode
            // N8: a JSON answer is a few hundred KB; past MAX_TEXT_BYTES the provider is not answering what we asked.
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > MAX_TEXT_BYTES) throw IOException("answer larger than ${MAX_TEXT_BYTES / 1_000_000} MB")
                    out.write(buf, 0, n)
                }
                out.toString(Charsets.UTF_8.name())
            }.orEmpty()
            code to body
        } finally { c.disconnect() }
    }

    override suspend fun download(url: String, dest: File, maxBytes: Long, headers: Map<String, String>): Long = withContext(Dispatchers.IO) {
        val c = open(url, headers)
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, ".${dest.name}.part")
            var total = 0L
            c.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) { out.close(); tmp.delete(); return@withContext -1L }
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!tmp.renameTo(dest)) { tmp.delete(); throw IOException("rename failed") }
            total
        } finally { c.disconnect() }
    }
}

/** Poly Haven: free, no key, CC0 (api.polyhaven.com). Models as glTF 1k with their textures. */
class PolyHavenLibrary(private val http: AssetHttp = UrlAssetHttp()) : AssetLibrary {
    override val provider = AssetProvider.POLYHAVEN

    override suspend fun search(query: String, limit: Int): AssetResult<List<AssetHit>> = guard {
        val (code, body) = http.getText("https://api.polyhaven.com/assets?t=models")
        if (code != 200) return@guard AssetResult.Failed("Poly Haven answered HTTP $code")
        val all = JSONObject(body)
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        val hits = all.keys().asSequence().mapNotNull { id ->
            val o = all.optJSONObject(id) ?: return@mapNotNull null
            val tags = (o.optJSONArray("tags")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList()) +
                (o.optJSONArray("categories")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList())
            val hay = (id + " " + o.optString("name") + " " + tags.joinToString(" ")).lowercase()
            val score = words.count { hay.contains(it) }
            if (words.isNotEmpty() && score == 0) null else Triple(score, o.optInt("download_count", 0), AssetHit(provider, id, o.optString("name", id), "CC0", tags))
        }.sortedWith(compareByDescending<Triple<Int, Int, AssetHit>> { it.first }.thenByDescending { it.second }).take(limit.coerceIn(1, 50)).map { it.third }.toList()
        AssetResult.Ok(hits)
    }

    override suspend fun download(hit: AssetHit, dir: File, maxBytes: Long): AssetResult<File> = guard {
        require(hit.id.matches(Regex("[A-Za-z0-9_\\-]{1,80}"))) { "bad asset id" }
        val (code, body) = http.getText("https://api.polyhaven.com/files/${hit.id}")
        if (code != 200) return@guard AssetResult.Failed("Poly Haven answered HTTP $code")
        val gltf = JSONObject(body).optJSONObject("gltf")?.let { it.optJSONObject("1k") ?: it.optJSONObject("2k") }?.optJSONObject("gltf")
            ?: return@guard AssetResult.Failed("no glTF for ${hit.id}")
        // S6: never write through a symlink planted at the asset folder (it would send the download outside the project)
        val base = dir.canonicalFile
        val target = File(base, hit.id)
        require(!java.nio.file.Files.isSymbolicLink(target.toPath())) { "the asset folder is a link" }
        target.mkdirs()
        require(target.canonicalFile.parentFile == base) { "the asset folder points outside the project" }
        var budget = maxBytes
        val main = File(target, "${hit.id}.gltf")
        val n = http.download(gltf.getString("url"), main, budget)
        if (n < 0) return@guard AssetResult.Failed("larger than ${maxBytes / 1_000_000} MB")
        budget -= n
        val include = gltf.optJSONObject("include")
        include?.keys()?.forEach { rel ->
            val f = File(target, rel).canonicalFile
            require(f.toPath().startsWith(target.canonicalFile.toPath())) { "include outside the asset folder" }
            val m = http.download(include.getJSONObject(rel).getString("url"), f, budget)
            if (m < 0) return@guard AssetResult.Failed("larger than ${maxBytes / 1_000_000} MB")
            budget -= m
        }
        AssetResult.Ok(main)
    }
}

/**
 * A key-based provider not wired to its live API yet: says « no key » without one, and plainly that it is not
 * available yet with one (no fake success). Tripo V3, Meshy, Rodin and Hunyuan get their real clients here.
 */
class PendingGenerator(override val provider: AssetProvider, private val key: () -> String?) : AssetGenerator {
    override fun toString(): String = "PendingGenerator(${provider.id})"
    private fun gate(): AssetResult<Nothing> = if (key().isNullOrBlank()) AssetResult.NoKey(provider)
    else AssetResult.Failed("${provider.label}: connection not available in this version yet")
    override suspend fun submit(prompt: String, imageFile: File?): AssetResult<AssetJob> = gate()
    override suspend fun poll(jobId: String): AssetResult<AssetJob> = gate()
    override suspend fun download(job: AssetJob, dir: File, maxBytes: Long): AssetResult<File> = gate()
}

/** Maps transport failures to the honest states (offline, the provider's words) without ever echoing a header. */
internal suspend fun <T> guard(block: suspend () -> AssetResult<T>): AssetResult<T> = try {
    block()
} catch (e: UnknownHostException) {
    AssetResult.Offline
} catch (e: java.net.ConnectException) {
    AssetResult.Offline
} catch (e: java.net.SocketTimeoutException) {
    AssetResult.Offline
} catch (e: IllegalArgumentException) {
    AssetResult.Failed(e.message ?: "bad request")
} catch (e: IOException) {
    AssetResult.Failed(e.message ?: e.javaClass.simpleName)
} catch (e: org.json.JSONException) {
    AssetResult.Failed("unexpected answer")
}
