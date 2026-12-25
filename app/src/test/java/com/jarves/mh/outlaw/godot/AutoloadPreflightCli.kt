package com.jarves.mh.outlaw.godot

import java.io.File

/**
 * The autoload pre-flight as a command, for scripts/godot/test_bridge.py (real Godot 4.7.2): prints « clean »,
 * « flagged <files> » or « unresolved <entries> » for the project folder given, exactly as GodotEngine decides.
 */
object AutoloadPreflightCli {
    @JvmStatic fun main(args: Array<String>) {
        println(
            when (val v = GodotAutoloads.preflight(File(args[0]))) {
                is GodotAutoloads.Verdict.Clean -> "clean"
                is GodotAutoloads.Verdict.Flagged -> "flagged " + v.files.joinToString(",") { it.path }
                is GodotAutoloads.Verdict.Unresolved -> "unresolved " + v.entries.joinToString(",")
            },
        )
    }
}
