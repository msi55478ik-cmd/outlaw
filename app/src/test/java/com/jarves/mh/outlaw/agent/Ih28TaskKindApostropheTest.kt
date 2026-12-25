package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.provider.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** IH28 (DR-IH27 NIT-1): the keyword match treats the typographic ’ (phone keyboards) like the straight '. */
class Ih28TaskKindApostropheTest {
    @Test fun quEstCeQueIsAnExploreRequestWithEitherApostrophe() {
        assertEquals(TaskKind.EXPLORE, TaskKindPicker.fromPrompt("Qu'est-ce que Gradle ?"))
        assertEquals(TaskKind.EXPLORE, TaskKindPicker.fromPrompt("Qu’est-ce que Gradle ?"))
    }

    @Test fun cEstQuoiIsAnExploreRequestWithEitherApostrophe() {
        assertEquals(TaskKind.EXPLORE, TaskKindPicker.fromPrompt("c'est quoi un intent"))
        assertEquals(TaskKind.EXPLORE, TaskKindPicker.fromPrompt("C’est quoi un intent"))
    }

    @Test fun doesntWorkIsADebugRequestWithEitherApostrophe() {
        assertEquals(TaskKind.DEBUG, TaskKindPicker.fromPrompt("my login doesn't work"))
        assertEquals(TaskKind.DEBUG, TaskKindPicker.fromPrompt("my login doesn’t work"))
    }
}
