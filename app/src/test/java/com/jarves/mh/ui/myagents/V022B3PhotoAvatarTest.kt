package com.jarves.mh.ui.myagents

import com.jarves.mh.outlaw.agents.AgentPhoto
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 B3 item 6: a photo avatar beside the emoji — picked, cropped to a centred square, kept in the app's files. */
class V022B3PhotoAvatarTest {
    private val photo = "/data/user/0/ci.outlaw.harness/files/agent-photos/jules-1.jpg"

    @Test fun onlyOurOwnFilesAreAPhoto() {
        assertTrue(AgentPhoto.isPhoto(photo))
        assertFalse(AgentPhoto.isPhoto("/workspace/site/out/selfie.jpg"))
        assertFalse(AgentPhoto.isPhoto("/data/files/agent-photos/../secrets.jpg"))
        assertEquals(Triple(100, 0, 600), AgentPhoto.centreSquare(800, 600))
        assertEquals(Triple(0, 50, 300), AgentPhoto.centreSquare(300, 400))
        assertTrue(AgentPhoto.fileFor(File("/tmp/b3x"), "ab/../c", 7L).path.endsWith("agent-photos/abc-7.jpg"))
    }

    @Test fun aPhotoWinsAndAnotherPickClearsIt() {
        val look = AvatarEdits.photo(AgentLook(emoji = "🦊"), photo)
        assertEquals(photo, look.photo)
        assertNull(look.emoji)
        assertNull(AvatarEdits.emoji(look, "🐙").photo)
        assertEquals(photo, decodeLook(encodeLook(look)).photo)
    }

    @Test fun theAgentKeepsItsPhoto() {
        val a = com.jarves.mh.outlaw.agents.PersonalAgent("j", "Jules", "", photo = photo)
        assertEquals(photo, AgentLook.of(a).photo)
    }
}
