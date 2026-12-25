package com.jarves.mh.mission

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * UXA A4 (UX_CHAT #2): the « Récent » line showed the first line of the last answer as raw Markdown
 * (« [`/workspace/mrr`](file:///…) », seen on Guest’s screenshot). RUNS the real reduction [FileTranscriptSource.tailOf]
 * on a stored transcript: the preview is plain text. Old API only; RED on 3f049946 (the line was taken as is).
 */
class UxAPreviewPlainTextRedTest {
    private fun preview(text: String): String {
        val arr = JSONArray().put(
            JSONObject().put("id", "m1").put("fromUser", false).put("text", text).put("createdAt", "2026-10-21T10:00:00Z"),
        )
        return FileTranscriptSource.tailOf(arr)!!.preview
    }

    @Test
    fun linksCodeAndEmphasisAreShownAsPlainText() {
        assertEquals("Voilà : /workspace/mrr", preview("Voilà : [`/workspace/mrr`](file:///data/user/0/x/mrr)\nsuite"))
        assertEquals("Fini : tests ok", preview("## **Fini** : `tests ok`"))
        assertEquals("le lien", preview("\n- [le lien](https://example.org/a)"))
        assertEquals("capture", preview("![capture](shot.png)"))
    }
}
