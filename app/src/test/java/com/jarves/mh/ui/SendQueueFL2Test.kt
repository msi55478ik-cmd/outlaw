package com.jarves.mh.ui

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Minors 9 and 11. */
class SendQueueFL2Test {
    private fun q(id: String, project: String, chat: String?) = QueuedFollowUp(id = id, prompt = id, projectId = project, attachments = emptyList(), chatId = chat)

    @Test fun otherChatsItem_isFoundForTheSameProjectOnly() {
        val queue = listOf(q("a", "p2", "c9"), q("b", "p1", "c1"), q("c", "p1", "c2"), q("d", "p1", null))
        assertEquals("c", SendQueueStore.nextInOtherChat(queue, "p1", "c1")?.id)
        assertNull(SendQueueStore.nextInOtherChat(queue.take(2), "p1", "c1"))
        assertNull(SendQueueStore.nextInOtherChat(queue, null, "c1"))
    }

    @Test fun longRuns_foldTheirOldestSteps_withACount() {
        val items = (1..40).map { ActivityItem("Bash", "step $it", kind = ActivityKind.TOOL) }
        val once = AgentTurnReducer.boundWork(items)
        assertEquals(AgentTurnReducer.MAX_VISIBLE_WORK_ITEMS, once.size)
        assertEquals(ActivityKind.EARLIER, once.first().kind)
        assertEquals("9", once.first().detail)
        assertEquals("step 40", once.last().detail)
        val twice = AgentTurnReducer.boundWork(once + (41..45).map { ActivityItem("Bash", "step $it", kind = ActivityKind.TOOL) })
        assertEquals("14", twice.first().detail)
        assertEquals(once.first().id, twice.first().id)
        assertEquals(45, workStepCount(twice))
        assertEquals(items.take(5), AgentTurnReducer.boundWork(items.take(5)))
    }
}
