package com.jarves.mh.outlaw.brain

import java.time.LocalDate

/**
 * OUTLAW 0.2.0 audit A5 (Guest, 29 oct. : « Et les résultats des examens » ; « Il ont quel résultat »): each trade's
 * held-out exam (v2, strict protocol, scored out of 100) — with its expert brain and with the classic brief — as the
 * bench measured it (scripts/build_brain_expert.py). Only measured trades are here; the others have not taken it yet.
 */
data class BrainExam(val slug: String, val withBrain: Double, val without: Double, val on: LocalDate) {
    val score: Int get() = Math.round(withBrain).toInt()
    val baseline: Int get() = Math.round(without).toInt()
}

object BrainExams {
    private val DAY = LocalDate.of(2026, 10, 31)
    val ALL: List<BrainExam> = listOf(
        BrainExam("android-kotlin", 90.3, 76.4, DAY),
        BrainExam("designer-ui", 87.2, 81.0, DAY),
        BrainExam("relecteur-code", 94.3, 76.6, DAY),
    )

    fun of(slug: String?): BrainExam? = slug?.let { s -> ALL.firstOrNull { it.slug == s } }
}
