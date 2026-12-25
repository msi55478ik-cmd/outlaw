package com.jarves.mh.hooks

import android.content.Context
import java.io.File

/**
 * Installs `outlaw-ask` (asset [AndonProtocol.ASSET]) at [AndonProtocol.GUEST_SCRIPT] in the guest rootfs.
 * Idempotent: rewrites only when the bytes differ (an app update refreshes it). The integrator calls [ensure]
 * before each agent launch, in every mode (andon is not an approval; it works in Auto too).
 */
object AndonInstaller {
    fun script(context: Context): String = context.assets.open(AndonProtocol.ASSET).use { it.readBytes().decodeToString() }

    /** [rootfs] = the guest's `/` on the host (the parent of the guest HOME `root/`). Returns false on any I/O error. */
    fun ensure(rootfs: File, script: String): Boolean = runCatching {
        val target = File(rootfs, AndonProtocol.GUEST_SCRIPT.removePrefix("/"))
        if (!(target.isFile && target.readText() == script)) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".outlaw-ask.tmp")
            tmp.writeText(script)
            if (!tmp.renameTo(target)) { target.writeText(script); tmp.delete() }
        }
        // PRoot runs the guest under the app's own uid: owner read is enough (no world-readable file).
        target.setExecutable(true, false) && target.setReadable(true, true)
    }.getOrDefault(false)
}
