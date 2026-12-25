package com.jarves.mh.b44

import com.jarves.mh.ui.share.ShareIntake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4.4 gap #7 (GAPS.md: « the manifest has no ACTION_SEND filter »): Outlaw is in Android's share sheet. A link, a
 * text, a photo or a file shared from any app lands in the home composer, where the person picks the project (or none)
 * and sends it as a new chat. Keys in a shared text are masked before anything is kept; at most five files, each copied
 * under the app's own cache with a safe name.
 */
class B44ShareIntoOutlawTest {
    @Test fun aSharedLinkOrTextBecomesTheBrief() {
        assertEquals("https://example.org/a", ShareIntake.parse("android.intent.action.SEND", "https://example.org/a", null, emptyList())!!.text)
        assertEquals("Titre de la page\nhttps://example.org/a", ShareIntake.parse("android.intent.action.SEND", "https://example.org/a", "Titre de la page", emptyList())!!.text)
        // A subject that the text already starts with is not repeated.
        assertEquals("Lis ceci https://x.io", ShareIntake.parse("android.intent.action.SEND", "Lis ceci https://x.io", "Lis ceci", emptyList())!!.text)
    }

    @Test fun aKeyInASharedTextIsMasked() {
        val item = ShareIntake.parse("android.intent.action.SEND", "ma clé sk-ant-api03-ABCDEFGHIJKLMNOPQRSTUVWXYZ012345", null, emptyList())!!
        assertFalse(item.text, "ABCDEFGHIJKLMNOPQRSTUVWXYZ" in item.text)
    }

    @Test fun filesAreKeptUpToFive() {
        val seven = (1..7).map { "content://media/$it" }
        val item = ShareIntake.parse("android.intent.action.SEND_MULTIPLE", null, null, seven)!!
        assertEquals(seven.take(5), item.streams)
        assertEquals("", item.text)
        assertEquals(listOf("content://a"), ShareIntake.parse("android.intent.action.SEND", null, null, listOf("content://a"))!!.streams)
    }

    @Test fun nothingSharedOrAnotherAction_isNothing() {
        assertNull(ShareIntake.parse("android.intent.action.SEND", "  ", null, emptyList()))
        assertNull(ShareIntake.parse("android.intent.action.VIEW", "x", null, emptyList()))
        assertNull(ShareIntake.parse(null, "x", null, emptyList()))
    }

    @Test fun aCopiedFileGetsASafeName() {
        assertEquals("passwd", ShareIntake.safeName("../../etc/passwd"))
        assertEquals("photo 1.jpg", ShareIntake.safeName("photo 1.jpg"))
        assertEquals("partage", ShareIntake.safeName(""))
        assertEquals("partage", ShareIntake.safeName(".."))
        assertTrue(ShareIntake.safeName("a".repeat(300)).length <= 120)
    }

    /**
     * Code review SHOULD 6: the share sheet's target is an invisible door that hands the share to THE Outlaw (its task,
     * onNewIntent) — MainActivity itself no longer answers the share sheet, so no second Outlaw comes up in the sender's task.
     */
    @Test fun theShareSheetReachesTheOneOutlaw() {
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val ns = "http://schemas.android.com/apk/res/android"
        val acts = doc.getElementsByTagName("activity")
        val sendBy = mutableMapOf<String, MutableSet<String>>()
        for (i in 0 until acts.length) {
            val a = acts.item(i) as org.w3c.dom.Element
            val name = a.getAttributeNS(ns, "name")
            val actions = a.getElementsByTagName("action")
            for (j in 0 until actions.length) {
                val act = (actions.item(j) as org.w3c.dom.Element).getAttributeNS(ns, "name")
                if (act.endsWith(".SEND") || act.endsWith(".SEND_MULTIPLE")) sendBy.getOrPut(name) { mutableSetOf() } += act
            }
            if (name == ".ShareTargetActivity") {
                assertEquals("true", a.getAttributeNS(ns, "noHistory"))
                assertEquals("true", a.getAttributeNS(ns, "excludeFromRecents"))
            }
        }
        assertEquals(mapOf(".ShareTargetActivity" to setOf("android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE")), sendBy)
        val f = com.jarves.mh.ShareTargetActivity.FORWARD_FLAGS
        for (flag in listOf(android.content.Intent.FLAG_ACTIVITY_NEW_TASK, android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP, android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)) {
            assertTrue("forward flag $flag", f and flag == flag)
        }
    }

    /** Code review SHOULD 4: a share pointing at Outlaw's own provider (a project's .env) is refused; other apps' files are not. */
    @Test fun aShareOfOutlawsOwnFilesIsRefused() {
        val own = "com.jarves.mh"
        assertTrue(ShareIntake.refused("content", "com.jarves.mh.files", own))
        assertTrue(ShareIntake.refused("content", own, own))
        assertTrue("never a file:// path", ShareIntake.refused("file", null, own))
        assertTrue(ShareIntake.refused("content", null, own))
        assertFalse(ShareIntake.refused("content", "com.android.providers.media.documents", own))
        assertFalse("a look-alike name is another app", ShareIntake.refused("content", "com.jarves.mhx.files", own))
    }

    /** Code review SHOULD 5: a file past its cap is not kept at all; old share folders are swept. */
    @Test fun sharedFilesAreCappedAndSwept() {
        val dir = java.nio.file.Files.createTempDirectory("share").toFile()
        try {
            val ok = File(dir, "ok.bin")
            assertTrue(ShareIntake.copyCapped(java.io.ByteArrayInputStream(ByteArray(1000)), ok, 1000))
            assertEquals(1000L, ok.length())
            val big = File(dir, "big.bin")
            assertFalse(ShareIntake.copyCapped(java.io.ByteArrayInputStream(ByteArray(200_000)), big, 100_000))
            assertFalse("nothing half-copied is kept", big.exists())
            val root = File(dir, "shared").apply { mkdirs() }
            val now = System.currentTimeMillis()
            val old = File(root, "1").apply { mkdirs(); File(this, "a.txt").writeText("x"); setLastModified(now - ShareIntake.KEEP_MS - 60_000) }
            val fresh = File(root, "2").apply { mkdirs(); File(this, "b.txt").writeText("y") }
            ShareIntake.sweep(root, now)
            assertFalse(old.exists())
            assertTrue(fresh.exists())
            assertTrue(ShareIntake.MAX_FILE_BYTES <= ShareIntake.MAX_SHARE_BYTES)
        } finally {
            dir.deleteRecursively()
        }
    }
}
