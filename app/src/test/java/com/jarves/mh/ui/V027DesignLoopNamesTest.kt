package com.jarves.mh.ui

import com.jarves.mh.ui.myagents.ModelNames
import org.junit.Assert.assertEquals
import org.junit.Test

/** Design loop r1 (judge r0, model sheet): a raw model id never reaches the screen as « gemini-3-pro ». */
class V027DesignLoopNamesTest {
    @Test fun rawIdsReadAsDisplayNames() {
        assertEquals("Gemini 3 Pro", ModelNames.display("gemini-3-pro"))
        assertEquals("GPT 5.1 Codex", ModelNames.display("gpt-5.1-codex"))
        assertEquals("Claude Sonnet 5", ModelNames.display("claude-sonnet-5"))
        assertEquals("DeepSeek", ModelNames.display("DeepSeek"))
    }
}
