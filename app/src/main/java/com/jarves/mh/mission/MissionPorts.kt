package com.jarves.mh.mission

import kotlinx.coroutines.flow.StateFlow

/**
 * Lane N seams for the background-run lane (R): interfaces with no Android UI type, so a Service / WorkManager
 * worker drives missions and the slot with no Activity or ViewModel. [MissionIndex] and [RunSlots] implement them.
 */
interface MissionStore {
    val missions: StateFlow<List<MissionSummary>>
    fun get(id: String): MissionSummary?
    fun upsert(summary: MissionSummary)
    fun update(id: String, transform: (MissionSummary) -> MissionSummary): MissionSummary?
    fun setState(id: String, state: MissionState, now: Long): MissionSummary?
    fun remove(id: String)
    fun transcriptChanged(projectId: String, chatId: String)
    fun applyQueue(queue: List<QueuedRef>)
    fun flushNow()
}

interface RunSlotPort {
    val slot: StateFlow<RunSlots.Slot>
    val holder: String?
    val isFree: Boolean
    fun canStart(missionId: String): Boolean
    fun acquire(missionId: String): Boolean
    fun park(missionId: String, askId: String): Boolean
    /** Slot bookkeeping only — never an approval (the broker owns those). [allowed] labels the slot history. */
    fun answer(missionId: String, askId: String? = null, allowed: Boolean): Boolean
    fun tick(): String?
    fun release(missionId: String): Boolean
}
