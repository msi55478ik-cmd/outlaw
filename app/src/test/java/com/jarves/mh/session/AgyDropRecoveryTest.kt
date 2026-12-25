package com.jarves.mh.session

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.ui.AgentTurnReducer
import com.jarves.mh.ui.TurnStrings
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AGYCUT (1.4.1): a dropped Antigravity reply is visible and recoverable, never a silent stop. The turn is rebuilt from
 * the events Guest's recording shows (2026-10-23 23:17Z), through the real reducer.
 */
class AgyDropRecoveryTest {
    private var now = 1_000L
    private val reducer = AgentTurnReducer(object : TurnStrings {
        override fun str(id: Int, vararg args: Any) = "s$id"
        override fun agentTitle(kind: AgentKind) = kind.name
        override fun providerTitle(kind: ProviderKind) = kind.name
    }) { now }

    private fun turn(user: ChatMessage, vararg events: RuntimeEvent, before: List<ChatMessage> = emptyList()): List<ChatMessage> {
        var s = ChatSessionState(isRunning = true, activeSessionId = "s1", taskStartedAtMillis = now, agentKind = AgentKind.ANTIGRAVITY,
            messages = before + user)
        events.forEach { now += 1_000L; s = reducer.reduce(s, it, planMode = false) }
        assertFalse("the turn ended", s.isRunning)
        return s.messages
    }

    private val continueMsg = ChatMessage(fromUser = true, text = "Continue")

    /** « Réflexion » → « Autoriser » ls -la → « A exécuté » → result with no word: the 1.4.0 cut. */
    private fun guestsCut(user: ChatMessage = continueMsg, before: List<ChatMessage> = emptyList()) = turn(
        user,
        RuntimeEvent.ThinkingDelta("s1", "Je regarde le dossier"),
        RuntimeEvent.ToolStarted("s1", "Bash", "ls -la /workspace/ttf"),
        RuntimeEvent.ToolCompleted("s1", "Bash", "total 8"),
        RuntimeEvent.SessionCompleted("s1"),
        before = before,
    )

    /**
     * v2j (Guest 2026-10-25 10:16:59 « result SUCCESS » → 10:17:01 « resuming the same conversation once »): this turn ended
     * on agy's SUCCESS result, so it is never resumed by itself any more; « Reprendre » is still offered.
     */
    @Test
    fun guestsRecording_aTurnClosedRightAfterTheApprovedCommand_offersReprendre_butSuccessIsNeverAutoResumed() {
        val messages = guestsCut()
        assertEquals(AgyDropRecovery.Drop.ENDED_AFTER_TOOL, AgyDropRecovery.dropOf(messages))
        assertFalse("agy said SUCCESS: no automatic resume", AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, messages, succeeded = true))
        assertTrue("and « Reprendre » is there if it cannot", AgyDropRecovery.canOfferResume(messages, isRunning = false, agent = AgentKind.ANTIGRAVITY))
        assertTrue(AgyDropRecovery.isDropNotice(messages, AgentKind.ANTIGRAVITY))
    }

    @Test
    fun aResumeThatDropsAgain_waitsForThePersonsReprendre() {
        val resume = ChatMessage(fromUser = true, text = "resume", auto = true, autoKind = AutoKind.RESUME)
        val messages = guestsCut(user = resume, before = guestsCut())
        assertEquals(AgyDropRecovery.Drop.ENDED_AFTER_TOOL, AgyDropRecovery.dropOf(messages))
        assertFalse("one automatic resume per drop, never a loop", AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, messages))
        assertTrue("« Reprendre » stays offered", AgyDropRecovery.canOfferResume(messages, isRunning = false, agent = AgentKind.ANTIGRAVITY))
        assertFalse("nothing is offered while a turn runs", AgyDropRecovery.canOfferResume(messages, isRunning = true, agent = AgentKind.ANTIGRAVITY))
    }

    @Test
    fun aStreamThatWentAway_isResumed_butAStopByThePersonOrTheAccountIsNot() {
        fun failed(kind: StopReason) = turn(
            continueMsg,
            RuntimeEvent.ToolStarted("s1", "Bash", "npm test"),
            RuntimeEvent.SessionFailed("s1", "Antigravity did not answer. Try again.", kind, "agy exited"),
        )
        for (k in listOf(StopReason.NETWORK, StopReason.UNREACHABLE, StopReason.TIMEOUT, StopReason.CRASH, StopReason.UNKNOWN)) {
            assertEquals(k.name, AgyDropRecovery.Drop.STREAM_STOPPED, AgyDropRecovery.dropOf(failed(k)))
            assertTrue(k.name, AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, failed(k)))
        }
        for (k in listOf(StopReason.USER, StopReason.AUTH, StopReason.QUOTA, StopReason.MODEL_UNAVAILABLE, StopReason.NOT_INSTALLED,
            StopReason.TIME_LIMIT, StopReason.ACCOUNT_NOT_ELIGIBLE)) {
            assertNull(k.name, AgyDropRecovery.dropOf(failed(k)))
            assertFalse(k.name, AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, failed(k)))
        }
    }

    @Test
    fun aNormalTurn_endsWithItsAnswer_andNothingIsResumed() {
        val messages = turn(
            continueMsg,
            RuntimeEvent.ToolStarted("s1", "Bash", "ls -la /workspace/ttf"),
            RuntimeEvent.ToolCompleted("s1", "Bash", "total 8"),
            RuntimeEvent.AssistantDelta("s1", "Le dossier contient 3 fichiers."),
            RuntimeEvent.SessionCompleted("s1"),
        )
        assertNull(AgyDropRecovery.dropOf(messages))
        assertFalse(AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, messages))
        assertFalse(AgyDropRecovery.canOfferResume(messages, isRunning = false, agent = AgentKind.ANTIGRAVITY))
        val textOnly = turn(continueMsg, RuntimeEvent.AssistantDelta("s1", "Bonjour"), RuntimeEvent.SessionCompleted("s1"))
        assertNull(AgyDropRecovery.dropOf(textOnly))
    }

    @Test
    fun otherEnginesKeepTheirOwnRecovery() {
        val messages = guestsCut()
        assertFalse(AgyDropRecovery.shouldAutoResume(AgentKind.CLAUDE_CODE, messages))
        assertFalse(AgyDropRecovery.isDropNotice(messages, AgentKind.CLAUDE_CODE))
        // The phone-killed-the-app case is unchanged (the transcript stops on the person's message).
        assertTrue(AgyDropRecovery.canOfferResume(listOf(ChatMessage(fromUser = false, text = "hi"), continueMsg), false, AgentKind.CLAUDE_CODE))
        val stop = ChatMessage(fromUser = false, text = "", workItems = listOf(ActivityItem("Task stopped", "x", kind = ActivityKind.STOPPED, stopReason = StopReason.USER)))
        assertNull(AgyDropRecovery.dropOf(listOf(continueMsg, stop)))
    }

    @Test
    fun theSessionResumesOnceThroughTheSameConversation_andDemanderStillAsks() {
        val src = listOf(File("src/main/java/com/jarves/mh/session/ChatSession.kt"), File("app/src/main/java/com/jarves/mh/session/ChatSession.kt"))
            .first { it.exists() }.readText()
        assertTrue("the finished turn goes through the drop check", src.contains("autoResumeAfterDrop() -> Unit"))
        assertTrue("a resume is an ordinary RESUME turn (same agy conversation, same mode, the hook still asks)",
            src.contains("startPrompt(host.str(R.string.agycut_resume_prompt), emptyList(), auto = true, autoKind = AutoKind.RESUME)"))
        assertFalse("nothing in the resume path answers an approval", src.substringAfter("private suspend fun autoResumeAfterDrop").substringBefore("\n    }\n").contains("answerApproval"))
    }

    /** v2j: SUCCESS wins over every drop shape, network drops included; a failed turn keeps its resumes. */
    @Test
    fun aSuccessResult_isNeverAutoResumed_whateverTheLastStep() {
        val agy = AgentKind.ANTIGRAVITY
        val net = listOf(continueMsg, ChatMessage(fromUser = false, text = "", workItems = listOf(
            ActivityItem(kind = ActivityKind.STOPPED, title = "stop", detail = "x", stopReason = StopReason.PHONE_NETWORK))))
        assertTrue("a cut line is resumed", AgyDropRecovery.shouldAutoResume(agy, net))
        assertFalse(AgyDropRecovery.shouldAutoResume(agy, net, succeeded = true))
        assertFalse(AgyDropRecovery.shouldAutoResume(agy, guestsCut(), succeeded = true))
        assertTrue("a turn that did not say SUCCESS keeps its one resume", AgyDropRecovery.shouldAutoResume(agy, guestsCut(), succeeded = false))
    }
}
