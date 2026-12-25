package com.jarves.mh.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * ARCH-4: one atomic text write for the app's JSON files. The bytes go to a sibling temp file, are fsynced, then
 * renamed over [target]: a kill or a full disk mid-write leaves the previous file whole. Throws when the write fails;
 * the temp file never outlives the call.
 */
object AtomicText {
    fun write(target: File, text: String) {
        val dir = target.absoluteFile.parentFile ?: throw java.io.IOException("no parent folder")
        val tmp = File.createTempFile(".${target.name}.", ".tmp", dir)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(target)) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
