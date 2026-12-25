package com.jarves.mh.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

data class AppUpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val notes: String,
)

class AppUpdater(
    private val context: Context,
    /**
     * Optional manifest URL override. When non-empty, used in place of
     * [BuildConfig.APP_UPDATE_MANIFEST_URL]. Debug builds populate this
     * from Settings → Update channel so the update flow can be exercised
     * end-to-end against a Cloudflare Tunnel or ngrok HTTPS URL without
     * publishing a release to GitHub.
     */
    private val manifestUrlOverride: String = "",
    /** ARCH-8: how a URL is opened (tests answer with a local fake connection; the app opens the real one). */
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    /** Pause before retry n of a dropped download is n × this (2 s on the phone). */
    private val retryPauseMillis: Long = 2_000L,
) {
    private fun str(@androidx.annotation.StringRes id: Int, vararg args: Any): String =
        AppStrings.get(context, id, *args)

    fun check(): AppUpdateInfo? {
        val manifestUrl = manifestUrlOverride.ifBlank { BuildConfig.APP_UPDATE_MANIFEST_URL }
        if (!manifestUrl.startsWith("https://")) return null
        val connection = open(URL(manifestUrl))
        return try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/json")
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            val code = connection.responseCode
            if (code !in 200..299) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val versionCode = root.optLong("versionCode")
            if (versionCode <= BuildConfig.VERSION_CODE) return null
            val artifact = root.optJSONObject("artifacts")?.optJSONObject(BuildConfig.APP_VARIANT)
                ?: root.optJSONObject(BuildConfig.APP_VARIANT)
                ?: root
            val url = artifact.optString("url").ifBlank { artifact.optString("apkUrl") }
            if (!url.startsWith("https://")) return null
            // ARCH-9: an update without a full sha256 is not offered (a blank one used to skip the checksum).
            val sha256 = artifact.optString("sha256").trim().lowercase()
            if (!SHA256_HEX.matches(sha256)) return null
            AppUpdateInfo(
                versionCode = versionCode,
                versionName = root.optString("versionName", versionCode.toString()),
                apkUrl = url,
                sha256 = sha256,
                sizeBytes = artifact.optLong("sizeBytes", -1L),
                notes = root.optString("notes"),
            )
        } finally {
            connection.disconnect()
        }
    }

    fun download(info: AppUpdateInfo, progress: (Long, Long) -> Unit): File {
        val directory = File(context.filesDir, "updates").also { it.mkdirs() }
        val partial = File(directory, "outlaw-${BuildConfig.APP_VARIANT}.apk.part")
        val target = File(directory, "outlaw-${BuildConfig.APP_VARIANT}.apk")
        // A .part left by another version must not be resumed into this one.
        val stamp = File(directory, "${partial.name}.version")
        if (stamp.takeIf(File::isFile)?.readText()?.trim() != "${info.versionCode}:${info.sha256}") {
            partial.delete()
            stamp.writeText("${info.versionCode}:${info.sha256}")
        }
        // Slow 4G drops long transfers: resume the .part instead of restarting from zero.
        var attempt = 0
        while (true) {
            try {
                downloadOnce(info, partial, progress)
                break
            } catch (io: java.io.IOException) {
                if (++attempt >= 4) throw io
                Thread.sleep(retryPauseMillis * attempt)
            }
        }
        val actual = sha256(partial)
        if (!SHA256_HEX.matches(info.sha256.lowercase()) || !actual.equals(info.sha256, ignoreCase = true)) {
            partial.delete()
            error(str(R.string.rt_update_checksum_failed))
        }
        // A9 (2.1 audit): a file that fails the APK checks is not kept for a later resume either.
        try {
            verifyApk(partial, info.versionCode)
        } catch (e: Exception) {
            partial.delete()
            throw e
        }
        if (target.exists()) target.delete()
        check(partial.renameTo(target)) { str(R.string.rt_update_prepare_failed) }
        return target
    }

    private fun downloadOnce(info: AppUpdateInfo, partial: File, progress: (Long, Long) -> Unit) {
        val existing = partial.takeIf(File::isFile)?.length() ?: 0L
        val connection = open(URL(info.apkUrl))
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            if (existing > 0L) connection.setRequestProperty("Range", "bytes=$existing-")
            val code = connection.responseCode
            if (code == 416 && existing > 0L) return // already complete; the checksum decides
            check(code in 200..299) { str(R.string.rt_update_download_failed, code) }
            val resumed = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            val start = if (resumed) existing else 0L
            val total = connection.contentLengthLong.takeIf { it > 0 }?.plus(start) ?: info.sizeBytes
            // A9 (2.1 audit): never more than the declared size (+1 MiB), or [MAX_DOWNLOAD] when none is declared, and
            // only when the phone has room for it; a body that runs past the cap stops here and its .part is dropped.
            val cap = if (info.sizeBytes > 0) info.sizeBytes + MARGIN_BYTES else MAX_DOWNLOAD
            val free = runCatching { partial.parentFile?.usableSpace ?: Long.MAX_VALUE }.getOrDefault(Long.MAX_VALUE)
            if (free < (cap - start) + RESERVE_BYTES) { partial.delete(); error(str(R.string.rt_update_prepare_failed)) }
            connection.inputStream.use { input ->
                java.io.FileOutputStream(partial, resumed).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var downloaded = start
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (downloaded + count > cap) { output.close(); partial.delete(); error(str(R.string.rt_update_download_failed, code)) }
                        output.write(buffer, 0, count)
                        downloaded += count
                        progress(downloaded, total)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun verifyApk(apk: File, expectedVersionCode: Long) {
        val pm = context.packageManager
        val sdk = Build.VERSION.SDK_INT
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: error(str(R.string.rt_update_invalid_apk))
        val archiveVersion = archive.longVersionCode
        // FIX128 (RV-ARCHH SHOULD-5): Android 9–10 may leave signingInfo empty on an archive; signersOf falls back.
        val archiveSignatures = signersOf(sdk, archive) { flags -> pm.getPackageArchiveInfo(apk.absolutePath, flags) }
        val installedSignatures = signersOf(sdk, pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)) { flags ->
            pm.getPackageInfo(context.packageName, flags)
        }
        apkRefusal(
            archivePackage = archive.packageName,
            ownPackage = context.packageName,
            archiveVersion = archiveVersion,
            expectedVersionCode = expectedVersionCode,
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            archiveSigners = archiveSignatures.map { sha256(it.toByteArray()) }.toSet(),
            installedSigners = installedSignatures.map { sha256(it.toByteArray()) }.toSet(),
        )?.let { error(str(it)) }
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        /** A9: an update is never larger than its declared size plus this margin. */
        internal const val MARGIN_BYTES = 1L * 1024 * 1024
        /** A9: the ceiling when the manifest declares no size. */
        internal const val MAX_DOWNLOAD = 200L * 1024 * 1024
        /** A9: room left on the phone after the download. */
        internal const val RESERVE_BYTES = 50L * 1024 * 1024
        private val SHA256_HEX = Regex("[0-9a-f]{64}")

        /**
         * FIX128 (RV-ARCHH SHOULD-5): the signing certificates of [info], read with GET_SIGNING_CERTIFICATES. On
         * Android 9–10 (API 28–29) the archive parser can leave signingInfo empty unless GET_SIGNATURES is asked for,
         * which refused every update as a signature mismatch; there the package is read again with GET_SIGNATURES
         * ([query]) and its signatures are used. From API 30 no fallback: an empty set still refuses the update.
         */
        @Suppress("DEPRECATION") // GET_SIGNATURES / signatures: the API 28–29 fallback only
        internal fun signersOf(sdk: Int, info: PackageInfo?, query: (Int) -> PackageInfo?): List<Signature> {
            info?.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() }?.let { return it.toList() }
            if (sdk >= Build.VERSION_CODES.R) return emptyList()
            return query(PackageManager.GET_SIGNATURES)?.signatures?.toList().orEmpty()
        }

        /**
         * ARCH-8: why a downloaded APK must not be installed (the string to show), or null when it may: same package,
         * exactly the announced versionCode and newer than this app, and the same non-empty signing certificate set.
         */
        internal fun apkRefusal(
            archivePackage: String?,
            ownPackage: String,
            archiveVersion: Long,
            expectedVersionCode: Long,
            currentVersionCode: Long,
            archiveSigners: Set<String>,
            installedSigners: Set<String>,
        ): Int? = when {
            archivePackage != ownPackage -> R.string.rt_update_package_mismatch
            archiveVersion != expectedVersionCode || archiveVersion <= currentVersionCode -> R.string.rt_update_version_mismatch
            archiveSigners.isEmpty() || installedSigners.isEmpty() || archiveSigners != installedSigners -> R.string.rt_update_signature_mismatch
            else -> null
        }
    }
}
