package com.jarves.mh.ui.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * B4.4 gap #7 (GAPS.md: « the manifest has no ACTION_SEND filter »): Outlaw is in Android's share sheet. A link, a text,
 * a photo or a file shared from any app lands in the home composer as the brief of a new chat; the person picks the
 * project (or none) and sends it, nothing starts by itself. A key in a shared text is masked before it is kept; at most
 * [MAX_FILES] files, each copied under the app's own cache with a safe name (the sending app's grant ends with its task).
 */
object ShareIntake {
    /** What was shared: [text] for the brief ("" when only files), [streams] the files' uris (at most [MAX_FILES]). */
    data class Item(val text: String, val streams: List<String>)

    const val MAX_FILES = 5
    private const val MAX_NAME = 120
    private const val MAX_TEXT = 20_000
    private const val ACTION_SEND = "android.intent.action.SEND"
    private const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    private val _incoming = MutableStateFlow<Item?>(null)
    /** The share waiting for the home composer, or null; the composer takes it once ([take]). */
    val incoming: StateFlow<Item?> = _incoming.asStateFlow()

    /** The composer took [item] (it is now its brief and chips). */
    fun take(item: Item) { _incoming.compareAndSet(item, null) }

    /** A share to hand to the composer (tests and [MainActivity][com.jarves.mh.MainActivity]). */
    fun offer(item: Item) { _incoming.value = item }

    /**
     * The share in an intent's parts, or null when it is not a share or carries nothing. A subject the text does not
     * already start with goes first, on its own line (a page title above its link).
     */
    fun parse(action: String?, text: CharSequence?, subject: String?, streams: List<String>): Item? {
        if (action != ACTION_SEND && action != ACTION_SEND_MULTIPLE) return null
        val body = text?.toString()?.trim().orEmpty()
        val title = subject?.trim().orEmpty()
        val joined = when {
            body.isEmpty() -> title
            title.isEmpty() || body.startsWith(title) -> body
            else -> "$title\n$body"
        }.take(MAX_TEXT)
        val masked = com.jarves.mh.outlaw.context.SecretRedaction.redact(joined)
        val files = streams.filter { it.isNotBlank() }.distinct().take(MAX_FILES)
        if (masked.isBlank() && files.isEmpty()) return null
        return Item(masked, files)
    }

    /** A file name safe to create in our cache: the last path segment, no control or reserved characters, ≤ 120. */
    fun safeName(name: String): String {
        val last = name.replace('\\', '/').substringAfterLast('/')
        val clean = last.filter { it >= ' ' && it !in "<>:\"|?*" }.trim().trimStart('.').take(MAX_NAME).trim()
        return clean.ifEmpty { "partage" }
    }

    /** The share in [intent] with its files copied under the app's cache, or null. Runs off the main thread. */
    fun fromIntent(context: Context, intent: Intent?): Item? {
        intent ?: return null
        val streams: List<Uri> = runCatching {
            @Suppress("DEPRECATION")
            when (intent.action) {
                ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
        val parsed = parse(intent.action, intent.getCharSequenceExtra(Intent.EXTRA_TEXT), intent.getStringExtra(Intent.EXTRA_SUBJECT), streams.map { it.toString() })
            ?: return null
        val root = File(context.cacheDir, "shared")
        // Code review SHOULD 5: yesterday's shares do not pile up in the cache.
        sweep(root, System.currentTimeMillis())
        val dir = File(root, "${System.currentTimeMillis()}")
        var budget = MAX_SHARE_BYTES
        val copied = parsed.streams.mapNotNull { s ->
            copy(context, Uri.parse(s), dir, minOf(MAX_FILE_BYTES, budget))?.also { budget -= it.length() }
        }
        return parsed.copy(streams = copied.map { Uri.fromFile(it).toString() })
    }

    const val MAX_FILE_BYTES = 100L * 1024 * 1024
    const val MAX_SHARE_BYTES = 200L * 1024 * 1024
    const val KEEP_MS = 24L * 60 * 60 * 1000

    /**
     * Code review SHOULD 4: a share that points at Outlaw's own provider (or any provider of this app) would copy the
     * app's private files (a project's .env) into the composer: refused.
     */
    fun refused(scheme: String?, authority: String?, ownPackage: String): Boolean =
        scheme != "content" || authority == null || authority == ownPackage || authority.startsWith("$ownPackage.")

    /** Copies at most [cap] bytes; false (and nothing kept) when the source is larger. */
    fun copyCapped(input: java.io.InputStream, target: File, cap: Long): Boolean {
        var total = 0L
        val ok = target.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > cap) return@use false
                out.write(buf, 0, n)
            }
            true
        }
        if (!ok) target.delete()
        return ok
    }

    /** Removes share folders older than [KEEP_MS]. */
    fun sweep(root: File, now: Long) {
        root.listFiles()?.forEach { d -> if (d.isDirectory && now - d.lastModified() > KEEP_MS) d.deleteRecursively() }
    }

    /** One shared file copied into [dir] under its safe display name (a second file of the same name gets a number). */
    private fun copy(context: Context, uri: Uri, dir: File, cap: Long): File? = runCatching {
        // Our own files are never « shared » back to us as a way to reach app-private data.
        if (refused(uri.scheme, uri.authority, context.packageName)) return null
        if (cap <= 0) return null
        var name: String? = null
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) }
        dir.mkdirs()
        val base = safeName(name ?: uri.lastPathSegment.orEmpty())
        var target = File(dir, base)
        var n = 2
        while (target.exists()) { target = File(dir, "$n-$base"); n++ }
        val ok = context.contentResolver.openInputStream(uri)?.use { input -> copyCapped(input, target, cap) } ?: return null
        if (!ok) return null
        target
    }.getOrNull()
}
