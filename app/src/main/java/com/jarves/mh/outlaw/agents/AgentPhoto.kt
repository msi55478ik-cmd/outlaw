package com.jarves.mh.outlaw.agents

import java.io.File

/**
 * OUTLAW 0.2.2 B3 — a photo avatar: the person picks a picture in the system photo picker, it is cropped to a centred
 * square (at most [SIZE] px) and kept in the app's own files (`agent-photos/<agent>-<time>.jpg`); the avatar draws it in
 * a circle. Only a file of ours is accepted as a photo (never a path the agent or a message could name).
 */
object AgentPhoto {
    const val DIR = "agent-photos"
    const val SIZE = 512

    fun isPhoto(path: String): Boolean {
        val f = File(path)
        return f.parentFile?.name == DIR && f.name.endsWith(".jpg") && !path.contains("..")
    }

    /** The centred square of a [w] × [h] picture: left, top, side. */
    fun centreSquare(w: Int, h: Int): Triple<Int, Int, Int> {
        val side = minOf(w, h)
        return Triple((w - side) / 2, (h - side) / 2, side)
    }

    fun fileFor(filesDir: File, agentKey: String, now: Long = System.currentTimeMillis()): File =
        File(File(filesDir, DIR).apply { mkdirs() }, agentKey.filter { it.isLetterOrDigit() }.take(16).ifEmpty { "agent" } + "-" + now + ".jpg")
}
