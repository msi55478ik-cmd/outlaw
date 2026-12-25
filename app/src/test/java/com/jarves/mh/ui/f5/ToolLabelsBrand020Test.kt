package com.jarves.mh.ui.f5

import org.junit.Assert.assertEquals
import org.junit.Test

/** OUTLAW 0.2.0 CO hide plumbing: a connector's tool step shows the connector's own name, never its server id. */
class ToolLabelsBrand020Test {
    @Test fun knownServersShowTheirName() {
        assertEquals(ToolLabel.Mcp("GitHub"), ToolLabels.of("mcp__github__create_issue", emptyMap()))
        assertEquals(ToolLabel.Mcp("Google Calendar"), ToolLabels.of("mcp__google_calendar__list_events", emptyMap()))
        assertEquals(ToolLabel.Mcp("Notion"), ToolLabels.of("mcp__NOTION__search", emptyMap()))
    }

    @Test fun unknownServerIsTidiedNeverRaw() {
        val l = ToolLabels.of("mcp__my_srv__do", emptyMap()) as ToolLabel.Mcp
        assertEquals("My srv", l.server)
        assertEquals(false, l.server.contains("__"))
    }
}
