package com.jarves.mh.ui

import com.jarves.mh.ui.obsidian.ChatMediaB2
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.1 n°20 (check only): attachments of any type up to 20 MB already go through. The attach path
 * (MainViewModel.copyChatAttachment) refuses a file only above ChatMediaB2.attachmentCap for its type, while copying and
 * from its declared size; a 19 MB archive and a video are under it.
 */
class V021VAttachTest {
    private val mb19 = 19L * 1024 * 1024

    @Test fun a19MbZipAndAnMp4AreAccepted() {
        assertTrue(mb19 <= ChatMediaB2.attachmentCap("application/zip"))
        assertTrue(mb19 <= ChatMediaB2.attachmentCap("video/mp4"))
        // Any other type too (the picker asks for */*), and an unknown type falls back to the files' cap.
        for (mime in listOf("application/x-7z-compressed", "application/vnd.android.package-archive", "application/octet-stream", "audio/ogg", "")) {
            assertTrue(mime, 20L * 1024 * 1024 <= ChatMediaB2.attachmentCap(mime))
        }
    }
}
