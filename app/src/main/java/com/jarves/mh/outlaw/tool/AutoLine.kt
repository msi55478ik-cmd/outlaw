package com.jarves.mh.outlaw.tool

/**
 * 2.2 approvals « Auto »: a tool whose card says « Fait automatiquement » when Auto ran it without asking (one neutral
 * line, so the person sees what happened on their phone without a card to tap). The Blender lane (v22-bl) has the same
 * idea as a name list (BlenderPhone.AUTO_LINE_TOOLS); merging both: let its tools implement this too.
 */
interface AutoLine {
    /** The words appended to the card's summary, in the phone's language. */
    fun autoLine(): String = com.jarves.mh.outlaw.godot.GodotTexts.current.autoDone
}
