package com.jarves.mh.outlaw.devtools

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import android.os.Process
import androidx.core.content.FileProvider
import com.jarves.mh.outlaw.context.SecretRedaction
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.provider.codec.HttpErrors
import com.jarves.mh.outlaw.tool.OutputClip
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Images for the model: JPEG at most [maxBytes] (80 kB by default), so one screenshot never eats the 4G budget. */
object ImageBudget {
    const val DEFAULT_MAX_BYTES = 80 * 1024
    private const val MAX_SIDE = 1600
    private const val MIN_SIDE = 240

    /** Lower quality first (85 → 40), then shrink by 3/4 and retry, until it fits; null if even the smallest does not. */
    fun jpeg(bitmap: Bitmap, maxBytes: Int = DEFAULT_MAX_BYTES): ByteArray? {
        var current = scaleDown(bitmap, MAX_SIDE)
        try {
            while (true) {
                for (q in QUALITIES) {
                    val out = ByteArrayOutputStream()
                    current.compress(Bitmap.CompressFormat.JPEG, q, out)
                    if (out.size() <= maxBytes) return out.toByteArray()
                }
                val w = current.width * 3 / 4
                val h = current.height * 3 / 4
                if (minOf(w, h) < MIN_SIDE) return null
                val next = Bitmap.createScaledBitmap(current, w, h, true)
                if (current !== bitmap) current.recycle()
                current = next
            }
        } finally {
            if (current !== bitmap) current.recycle()
        }
    }

    /** Reads a photo / screenshot file (EXIF rotation applied), writes it as a JPEG ≤ [maxBytes] to [out]. */
    fun shrinkFile(src: File, out: File, maxBytes: Int = DEFAULT_MAX_BYTES): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeFile(src.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        val rotated = rotateByExif(src, decoded)
        try {
            val bytes = jpeg(rotated, maxBytes) ?: return false
            out.parentFile?.mkdirs()
            out.writeBytes(bytes)
            return true
        } finally {
            if (rotated !== decoded) rotated.recycle()
            decoded.recycle()
        }
    }

    private fun rotateByExif(src: File, bmp: Bitmap): Bitmap {
        val degrees = runCatching {
            when (ExifInterface(src.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (degrees == 0f) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
    }

    private fun scaleDown(bmp: Bitmap, maxSide: Int): Bitmap {
        val side = maxOf(bmp.width, bmp.height)
        if (side <= maxSide) return bmp
        val f = maxSide.toFloat() / side
        return Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt().coerceAtLeast(1), (bmp.height * f).toInt().coerceAtLeast(1), true)
    }

    private val QUALITIES = listOf(85, 70, 55, 40)
}

/** Secrets out of anything Outlaw sends or shares: H5's [SecretRedaction] + H2's [HttpErrors.clean], plus e-mails and the person's paths. */
object BugRedaction {
    private val EMAIL = Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b")
    private val ANDROID_USER_PATH = Regex("/(?:data/user/\\d+|data/data|storage/emulated/\\d+)/[A-Za-z0-9._-]+")

    fun redact(text: String, extraSecrets: Collection<String> = emptyList()): String {
        // Known secrets first, whole, before the pattern masks can cut them into pieces.
        var raw = text
        extraSecrets.filter { it.length >= 8 }.sortedByDescending { it.length }.forEach { raw = raw.replace(it, SecretRedaction.MASK) }
        var out = SecretRedaction.redact(HttpErrors.clean(com.jarves.mh.outlaw.vault.VaultMask.maskKnown(raw)))
        out = EMAIL.replace(out, "‹email›")
        out = ANDROID_USER_PATH.replace(out) { m -> m.value.substringBeforeLast('/') + "/‹app›" }
        return out
    }
}

/**
 * « Montre le bug » (FINAL_SCOPE 17): the composer's photo / screenshot / log attachments become the person's message
 * for the native engine. Images are shrunk to JPEG ≤ 80 kB into [ModelMessage.User.imagePaths]; a log or text file is
 * clipped (error lines + tail), redacted, and quoted in the message with its name, so the model reads the useful part
 * and never a key. Anything else is named but not sent.
 */
class BugAttachments(
    /** App cache folder for the shrunk copies (`cacheDir/outlaw/attachments`). */
    private val dir: File,
    private val maxImageBytes: Int = ImageBudget.DEFAULT_MAX_BYTES,
    private val maxLogChars: Int = 8_000,
    private val maxImages: Int = 4,
) {
    data class Prepared(val message: ModelMessage.User, val notes: List<String>)

    suspend fun prepare(text: String, attachments: List<File>): Prepared = withContext(Dispatchers.IO) {
        val images = ArrayList<String>()
        val quoted = StringBuilder()
        val notes = ArrayList<String>()
        dir.mkdirs()
        for (f in attachments) {
            if (!f.isFile) { notes += "${f.name}: introuvable"; continue }
            when (kindOf(f)) {
                Kind.IMAGE -> {
                    if (images.size >= maxImages) { notes += "${f.name}: ignorée (au plus $maxImages images)"; continue }
                    val out = File(dir, "img-${System.currentTimeMillis()}-${images.size}.jpg")
                    if (ImageBudget.shrinkFile(f, out, maxImageBytes)) images += out.absolutePath else notes += "${f.name}: image illisible"
                }
                Kind.LOG -> {
                    val raw = runCatching { f.readText() }.getOrNull()
                    if (raw == null) { notes += "${f.name}: illisible"; continue }
                    val excerpt = BugRedaction.redact(logExcerpt(raw, maxLogChars))
                    val lines = raw.count { it == '\n' } + 1
                    quoted.append("\n\n[journal joint : ${f.name}, $lines lignes${if (excerpt.length < raw.length) ", extrait" else ""}]\n```\n").append(excerpt).append("\n```")
                }
                Kind.OTHER -> notes += "${f.name}: type non pris en charge (image ou texte seulement)"
            }
        }
        Prepared(ModelMessage.User(text + quoted, images), notes)
    }

    private enum class Kind { IMAGE, LOG, OTHER }

    private fun kindOf(f: File): Kind = when (f.extension.lowercase()) {
        "jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif" -> Kind.IMAGE
        "txt", "log", "out", "err", "json", "xml", "md", "csv", "trace", "stacktrace", "" -> Kind.LOG
        else -> if (looksText(f)) Kind.LOG else Kind.OTHER
    }

    private fun looksText(f: File): Boolean = runCatching {
        val head = f.inputStream().use { s -> ByteArray(2048).let { b -> b.copyOf(s.read(b).coerceAtLeast(0)) } }
        head.none { it == 0.toByte() }
    }.getOrDefault(false)

    companion object {
        /** Error / exception lines with context, then the tail; the whole log when it is short. */
        fun logExcerpt(log: String, maxChars: Int): String {
            if (log.length <= maxChars) return log
            val lines = log.replace("\r\n", "\n").lines()
            val err = Regex("(?i)(\\berror\\b|exception|fatal|caused by|panic|traceback|failed|\\bE/|\\bF/)")
            val picked = sortedSetOf<Int>()
            lines.forEachIndexed { i, l -> if (err.containsMatchIn(l)) (maxOf(0, i - 1)..minOf(lines.lastIndex, i + 6)).forEach { picked += it } }
            val errors = picked.toList().takeLast(150).joinToString("\n") { lines[it] }
            val tail = lines.takeLast(60).joinToString("\n")
            return OutputClip.clip(if (errors.isBlank()) tail else "$errors\n…\n$tail", maxChars)
        }
    }
}

/**
 * One-tap redacted bug report (HARNESS_ALL 74): app and device facts, the Doctor's lines, the app's own recent log
 * (logcat of Outlaw's process only, which Android allows without any permission), and what the caller adds (the last
 * run's events). Everything goes through [BugRedaction] before it is written. The file lands in
 * `cacheDir/bugreports/` and [shareIntent] hands it to the system share sheet; nothing is sent anywhere by Outlaw itself.
 */
class BugReporter(
    private val context: Context,
    /** Every key the app holds (all ApiKeyVault providers, github, registered secrets): masked whatever the caller passes. */
    private val vaultSecrets: () -> Collection<String> = {
        runCatching { com.jarves.mh.data.ApiKeyVault(context).allSecrets() }.getOrDefault(emptyList()) +
            com.jarves.mh.runtime.DiagnosticSecrets.all()
    },
) {
    data class Report(val file: File, val text: String)

    suspend fun create(
        note: String?,
        doctor: List<Doctor.Result> = emptyList(),
        recentEvents: String? = null,
        extraSecrets: Collection<String> = emptyList(),
        logcatLines: Int = 1_500,
    ): Report = withContext(Dispatchers.IO) {
        val pkg = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val stamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val raw = buildString {
            appendLine("Outlaw — rapport de bug ($stamp)")
            appendLine("app: ${context.packageName} ${pkg?.versionName ?: "?"} (${pkg?.longVersionCode ?: "?"})")
            appendLine("android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine()
            appendLine("## Ce qui s’est passé")
            appendLine(note?.takeIf { it.isNotBlank() } ?: "(pas de description)")
            if (doctor.isNotEmpty()) {
                appendLine()
                appendLine("## Docteur")
                doctor.forEach { appendLine(Doctor.line(it)) }
            }
            if (!recentEvents.isNullOrBlank()) {
                appendLine()
                appendLine("## Derniers événements")
                appendLine(OutputClip.clip(recentEvents, 12_000))
            }
            // ARCH-H G16: the newest local crash logs (classes and frames only; BugRedaction still runs below).
            val crashes = runCatching { CrashLog.recent(File(context.filesDir, CrashLog.DIR)) }.getOrDefault(emptyList())
            if (crashes.isNotEmpty()) {
                appendLine()
                appendLine("## Derniers plantages")
                crashes.forEach { f -> runCatching { appendLine(OutputClip.clip(f.readText(), 8_000)) } }
            }
            appendLine()
            appendLine("## Journal de l’app (logcat, processus Outlaw)")
            appendLine(ownLogcat(logcatLines))
        }
        val text = BugRedaction.redact(raw, extraSecrets + runCatching { vaultSecrets() }.getOrDefault(emptyList()))
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() }
        val file = File(dir, "outlaw-bug-${stamp.replace(":", "-")}.txt")
        file.writeText(text)
        Report(file, text)
    }

    /** ACTION_SEND for [report] through the app's FileProvider (authority `<applicationId>.files`, path `bugreports/`). */
    fun shareIntent(report: Report): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", report.file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Outlaw — rapport de bug")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun ownLogcat(lines: Int): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", lines.toString(), "--pid=${Process.myPid()}", "-v", "threadtime").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { r -> r.readText() }
        if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroy()
        BugAttachments.logExcerpt(BugLogFilter.nonContent(out), 40_000).ifBlank { "(journal vide)" }
    }.getOrElse { "(journal indisponible : ${it.javaClass.simpleName})" }

    companion object {
        const val DIR = "bugreports"
        private const val KEEP = 5
    }
}

/**
 * ARCH-2: the one-tap report is shared by the person, so its logcat keeps only Outlaw's own diagnostic tags
 * (setup, bridges' exit codes, crashes) and drops every other tag and every line that carries engine output,
 * prompts or file lists. [BugRedaction] still runs on what is left.
 */
object BugLogFilter {
    val NON_CONTENT_TAGS: Set<String> = setOf(
        "ClaudeBridge", "DshBridge", "AcpBridge", "RuntimeBridge", "RuntimeInstaller", "RuntimeSetup",
        "FormatGateway", "OutlawSchedules", "MainViewModel", "Outlaw", "AndroidRuntime",
    )
    private val CONTENT_PREFIXES = listOf("OUTPUT:", "TRAILING OUTPUT:", "Launching command:", "Changed files: [")
    private val THREADTIME = Regex("""^(\S+\s+\S+\s+\d+\s+\d+)\s+([VDIWEF])\s+([^:]+?)\s*: ?(.*)$""")

    /**
     * SEC-P5e (RV-125 #6): the engine bridges' tags. A throwable logged there carries its message (an engine's or a
     * provider's error text, which can echo a prompt): the class is kept, the message and any continuation line of
     * the same trace are dropped; stack frames stay.
     */
    private val ENGINE_TAGS = setOf("ClaudeBridge", "DshBridge", "AcpBridge", "RuntimeBridge")

    /**
     * FIX128 (RV-ARCHH SHOULD-6): tags whose throwable headers lose their message. The bridges, plus AndroidRuntime:
     * a fatal crash line `java.lang.X: <message>` can echo a prompt or a provider error, like the G16 crash log never
     * keeps; its class, « FATAL EXCEPTION » and stack frames stay.
     */
    private val MASKED_MESSAGE_TAGS = ENGINE_TAGS + "AndroidRuntime"
    private val THROWABLE_HEADER = Regex("""^((?:Caused by: |Suppressed: )?(?:[\w$]+\.)*[\w$]*(?:Exception|Error|Throwable)[\w$]*)(:.*)?$""")
    private val WHITESPACE = Regex("""\s+""")
    private val FRAME = Regex("""^\s*(at |\.\.\. \d+ more)""")
    /** ARCH-H (RV-125b #6): any `<package.Class>: message` header, whatever the class is called (no Exception suffix). */
    private val FQCN_HEADER = Regex("""^((?:Caused by: |Suppressed: )?(?:[a-z_][\w$]*\.)+[A-Z$][\w$]*)(:.*)$""")

    fun nonContent(logcat: String): String {
        if (logcat.isBlank()) return ""
        var dropped = 0
        var trace: String? = null // "pid tid|priority|tag" of the engine trace being printed
        val kept = logcat.replace("\r\n", "\n").lines().mapNotNull { line ->
            val m = THREADTIME.find(line) ?: return@mapNotNull null
            val stamp = m.groupValues[1]
            val level = m.groupValues[2]
            val tag = m.groupValues[3].trim()
            val message = m.groupValues[4]
            if (tag !in NON_CONTENT_TAGS || CONTENT_PREFIXES.any { message.startsWith(it) }) { dropped++; return@mapNotNull null }
            if (tag !in MASKED_MESSAGE_TAGS) return@mapNotNull line
            val header = THROWABLE_HEADER.find(message.trim()) ?: FQCN_HEADER.find(message.trim())
            // UXA S2 (RV-FIX128 SHOULD-2): a trace is keyed on pid + tid + priority + tag, not on the timestamp. A long
            // crash is printed in ~4 KB chunks at one priority, each chunk with its own millisecond stamp; a message
            // continuation in a later chunk must stay masked, while the thread's next log at another priority ends it.
            val key = stamp.trim().split(WHITESPACE).takeLast(2).joinToString(" ") + "|" + level + "|" + tag
            val inTrace = trace == key
            when {
                header != null -> {
                    trace = key
                    if (header.groupValues[2].length > 1) { dropped++; line.removeSuffix(message) + header.groupValues[1] + ": (message masqué)" } else line
                }
                inTrace && FRAME.containsMatchIn(message) -> line
                inTrace -> { dropped++; null }
                else -> { trace = null; line }
            }
        }
        val note = if (dropped > 0) "\n($dropped lignes masquées : texte des conversations ou d’autres sources)" else ""
        return kept.joinToString("\n") + note
    }
}
