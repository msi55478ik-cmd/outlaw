package com.jarves.mh.ui.obsidian

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * v22-chatfix (Guest 2026-10-26 13:08Z « quand l'agent me répond avec une image ou un fichier il la renvoie encore à la
 * fin »): an image or a file the agent's answer already showed is not shown a second time at the end of the turn.
 */
@RunWith(RobolectricTestRunner::class)
class V22ChatFixMediaTest {
    private fun changes(vararg paths: String) = TurnChanges("b", "a", AgyMode.AUTO, paths.map { TurnFileChange(it, FileChangeKind.ADDED, 0, 0, null, "s", binary = true) })

    /** The timeline AgentTurnReducer builds: the person, a work block, the answer with the image, one more step, a closing line, the diff card. */
    private fun turn(answer: String, closing: String = "Terminé, tout est vérifié."): List<ChatMessage> {
        val tools = ChatMessage(fromUser = false, text = "", workItems = listOf(ActivityItem("Bash", "python3 render.py", tool = "Bash", isCommand = true)), workedMillis = 4_000L)
        val check = ChatMessage(fromUser = false, text = "", workItems = listOf(ActivityItem("Bash", "ls -la out", tool = "Bash", isCommand = true)), workedMillis = 900L)
        return listOf(
            ChatMessage(fromUser = true, text = "Fais-moi une image du logo"),
            tools,
            ChatMessage(fromUser = false, text = answer),
            check,
            ChatMessage(fromUser = false, text = closing),
            ChatMessage(fromUser = false, text = "", changes = changes("out/logo.png", "out/rapport.pdf")),
        )
    }

    private fun atTheEnd(messages: List<ChatMessage>): List<String> {
        val card = messages.indexOfLast { it.changes != null }
        return ChatMediaB2.turnFiles(messages[card].changes!!, emptySet(), ChatMediaB2.shownInTurn(messages, card, emptySet()))
    }

    @Test fun anImageTheAnswerShowedIsNotShownAgainUnderTheDiffCard() {
        // Before: only messages[index - 1] (« Terminé… ») counted as shown, so out/logo.png came back at the end.
        assertEquals(listOf("out/rapport.pdf"), atTheEnd(turn("Voici le logo :\n\n![logo](out/logo.png)")))
        assertEquals(emptyList<String>(), atTheEnd(turn("Voici le logo ![logo](/workspace/demo/out/logo.png) et le [rapport](out/rapport.pdf).")))
        // A bare guest path in prose counts too (its card shows under that answer).
        assertEquals(listOf("out/rapport.pdf"), atTheEnd(turn("Image enregistrée dans /workspace/demo/out/logo.png")))
    }

    @Test fun aPercentEncodedLinkIsTheSameFileAsThePlainDiffPath() {
        val m = turn("![logo](out/Mon%20logo.png)").toMutableList()
        m[m.lastIndex] = ChatMessage(fromUser = false, text = "", changes = changes("out/Mon logo.png"))
        assertEquals(emptyList<String>(), atTheEnd(m))
        assertTrue(ChatMediaB2.samePath("file:///workspace/demo/out/a.png", "out/a.png"))
        assertTrue(ChatMediaB2.samePath("sandbox:/workspace/demo/out/a.png", "/workspace/demo/out/a.png"))
        assertTrue(ChatMediaB2.samePath("./out/Mon%20logo.png", "out/Mon logo.png"))
    }

    @Test fun aLaterAnswerOfTheSameTurnDoesNotRepeatTheEarlierCard() {
        val m = turn("Voici le logo ![logo](out/logo.png)", closing = "J’ai enregistré /workspace/demo/out/logo.png.")
        val closing = m.indexOfFirst { it.text.startsWith("J’ai") }
        val earlier = ChatMediaB2.shownInTurn(m, closing, emptySet())
        // The closing line's own strip leaves out what the first answer showed.
        assertEquals(emptyList<String>(), ChatMediaB2.stripPaths(m[closing].text, earlier.toSet(), emptySet()))
    }

    @Test fun thePreviousTurnDoesNotCount() {
        val previous = turn("Ancien rendu ![logo](out/logo.png)")
        val now = previous + listOf(
            ChatMessage(fromUser = true, text = "Refais-le en bleu"),
            ChatMessage(fromUser = false, text = "C’est refait."),
            ChatMessage(fromUser = false, text = "", changes = changes("out/logo.png")),
        )
        // The new turn changed out/logo.png and its answer did not show it: it shows once, under the diff card.
        assertEquals(listOf("out/logo.png"), atTheEnd(now))
    }
}
