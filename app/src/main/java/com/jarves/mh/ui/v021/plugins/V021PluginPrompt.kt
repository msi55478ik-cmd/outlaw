package com.jarves.mh.ui.v021.plugins

/**
 * OUTLAW 0.2.1 n°7 and n°22: what the Antigravity engine is told about the two in-thread cards (first message of a
 * conversation only; agy keeps it after that). The ids are the catalogue's, so the agent never proposes a plugin the
 * app cannot add.
 */
object V021PluginPrompt {
    fun text(): String = buildString {
        append("Outlaw cards (write the block alone, JSON on one line; the person decides, nothing happens without their tap):\n")
        append("- A plugin would really help and is not connected: ```outlaw-plugin {\"id\":\"<id>\",\"why\":\"<one short sentence>\"}``` ")
        append("ids: ").append(PluginCatalog.KNOWN_IDS.keys.joinToString(",")).append(". At most one per reply.\n")
        append("- The person asks for something on a schedule (« every morning at 8 »): ```outlaw-schedule ")
        append("{\"title\":\"…\",\"prompt\":\"<self-contained task>\",\"repeat\":\"once|hourly|daily|weekdays|weekly\",\"time\":\"HH:MM\",\"day\":1}``` ")
        append("(day 1=Monday, weekly only; phone's time zone). Do not use sleep or your own timers for it.\n")
    }
}
