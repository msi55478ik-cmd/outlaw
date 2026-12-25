package com.jarves.mh.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.2 A3-2: the person's own attached image is never drawn back in the agent's answer. */
class V022BAttachmentEchoTest {
    @Test fun ownAttachmentsAreRecognisedInEveryForm() {
        for (s in listOf(
            "file:///workspace/quiet-lovelace/.outlaw/attachments/f5814bb9-c258-4a2e-abfc-94c4020265df/IMG_2041.jpg",
            "/workspace/quiet-lovelace/.outlaw/attachments/f5/IMG.jpg", ".outlaw/attachments/c1/a.png", "file:///workspace/p/.outlaw/attachments/c/photo%20x.jpg",
        )) assertTrue(s, AttachmentEcho.isOwnAttachment(s))
        for (s in listOf("/workspace/p/ecrans/home.png", "https://example.com/a.png", "/root/.gemini/antigravity-cli/brain/x/img.png"))
            assertFalse(s, AttachmentEcho.isOwnAttachment(s))
    }

    @Test fun theAnswersImageBlockSkipsThem() {
        val md = java.io.File("src/main/java/com/jarves/mh/ui/MarkdownText.kt").readText()
        val block = md.substring(md.indexOf("private fun ImagesBlock("), md.indexOf("val root = LocalMarkdownImageRoot.current", md.indexOf("private fun ImagesBlock(")))
        assertTrue(".filterNot { AttachmentEcho.isOwnAttachment(it.src) }" in block)
    }
}
