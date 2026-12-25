package com.jarves.mh.ui.v021.turn

/**
 * OUTLAW 0.2.1 (lane T): the lines the Antigravity prompt carries so agy writes the blocks the thread draws natively
 * (task list, « Compte rendu », plan to review). The main builder appends [INSTRUCTIONS] to the workspace prompt.
 * Kept short: agy reads it on every turn.
 */
object TurnFencePrompt {
    const val INSTRUCTIONS: String =
        "When a task has 3 or more steps, first write the list once as a fenced block ```outlaw-tasks with one JSON line " +
            "{\"id\":\"t1\",\"items\":[\"step\",\"step\"],\"done\":[]} ; after finishing steps write ```outlaw-tasks {\"id\":\"t1\",\"done\":[0,1]} " +
            "(indexes from 0, all finished so far).\n" +
            "When you were asked for a plan (or the change is large), write it as Markdown inside ```outlaw-plan and stop: the person " +
            "replies « Continue avec ce plan. » or sends comments.\n" +
            "At the end of a task that changed things, write ```outlaw-report {\"summary\":\"…\",\"changes\":[\"…\"],\"files\":[\"path\"],\"media\":[\"/abs/path.png\"]} " +
            "in the person's language (screenshots or videos you made go in media)."
}
