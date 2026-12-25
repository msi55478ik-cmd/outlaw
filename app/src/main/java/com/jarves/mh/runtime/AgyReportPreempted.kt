package com.jarves.mh.runtime

/**
 * Critic R3 S1 / R4 S1: the report was not run, or was stopped, because agy was busy (a turn, a side call such as the chat
 * title or the auto-review, a hello). It is no answer and no failure: the report cache keeps nothing and runs it again
 * once the bridge's busy gate is free.
 */
class AgyReportPreempted : Exception("agy is busy")

/**
 * F2 (pill critic R5 S1): the automatic after-turn /usage refresh did not run because an idle warm agy is parked (kept
 * for the chat's next message). Starting the report beside it would put two PRoot + agy in memory at once, which a 4 GB
 * phone cannot hold. No answer and no failure: the report cache keeps nothing and does not retry; the last rows stay
 * with their age, and a tap on the gauge (which ends the warm agy first) or the next turn refreshes.
 */
class AgyReportSkipped : Exception("an idle warm agy is parked")
