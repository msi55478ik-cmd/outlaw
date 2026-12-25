package com.jarves.mh.outlaw.godot

import java.io.File

/**
 * R8b (critic R8b SHOULD 2b), for scripts/godot/test_r8b_pin.py: runs the pinned pre-flight on args[0], prints
 * « pinned <verdict> », waits until the file args[1] exists (at most 120 s; the script starts the real Godot bridge in
 * between), then prints « unchanged » or « changed <labels> », exactly what GodotEngine re-reads after ready.
 */
object PinHoldCli {
    @JvmStatic fun main(args: Array<String>) {
        val p = GodotAutoloads.pinnedPreflight(File(args[0]))
        val v = when (val x = p.verdict) {
            is GodotAutoloads.Verdict.Clean -> "clean"
            is GodotAutoloads.Verdict.Flagged -> "flagged " + x.files.joinToString(",") { it.path }
            is GodotAutoloads.Verdict.Unresolved -> "unresolved " + x.entries.joinToString(",")
        }
        println("pinned $v"); System.out.flush()
        val go = File(args[1])
        val end = System.currentTimeMillis() + 120_000
        while (!go.exists() && System.currentTimeMillis() < end) Thread.sleep(100)
        val moved = p.pin.changed()
        println(if (moved.isEmpty()) "unchanged" else "changed " + moved.joinToString(",")); System.out.flush()
    }
}
