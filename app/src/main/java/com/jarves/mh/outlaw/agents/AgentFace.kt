package com.jarves.mh.outlaw.agents

import kotlin.random.Random

/**
 * 2.2 « Changer l’avatar » (Guest 2026-10-26 09:56Z, his closest reference: a flat shape with a face, a colour, ten
 * expressions and ten shapes). An agent's flat avatar: [shape] filled with [color], a face drawn with [expression].
 * Our own drawings (ui/agents/FlatAvatar.kt); the clay mascots stay for the agents that have one. Pure and unit-tested.
 */
data class AgentFace(
    val shape: FaceShape = FaceShape.SQUARE,
    val expression: FaceExpression = FaceExpression.CALM,
    val color: AgentHue = AgentHue.GRAPHITE,
) {
    /** « HEART|GRUMPY|CORAL »: what [PersonalAgentStore] keeps. */
    fun encode(): String = listOf(shape.name, expression.name, color.name).joinToString("|")

    companion object {
        /** Null for null/blank/garbage (the agent keeps its mascot); an unknown expression or colour falls back. */
        fun decode(text: String?): AgentFace? {
            val p = text?.trim()?.split('|')?.takeIf { it.size == 3 } ?: return null
            val shape = FaceShape.entries.firstOrNull { it.name == p[0] } ?: return null
            return AgentFace(
                shape,
                FaceExpression.entries.firstOrNull { it.name == p[1] } ?: FaceExpression.CALM,
                AgentHue.entries.firstOrNull { it.name == p[2] } ?: AgentHue.GRAPHITE,
            )
        }

        /** « Surprends-moi »: any shape, expression and colour, never [avoid]. */
        fun random(random: Random, avoid: AgentFace? = null): AgentFace {
            repeat(8) {
                val f = AgentFace(FaceShape.entries.random(random), FaceExpression.entries.random(random), AgentHue.CLASSIC.random(random))
                if (f != avoid) return f
            }
            return AgentFace(FaceShape.entries.first { it != avoid?.shape })
        }
    }
}

/** The ten shapes, in the editor's order. */
/** 2.2 (Guest 10:13Z « formes variées »): ten clearly different silhouettes, no plain circle. */
enum class FaceShape { SQUARE, BUBBLE, HEART, STAR, CLOUD, TRIANGLE, DROP, GEAR, BELL, GHOST }

/** The ten faces, in the editor's order: eyes and brows only (no mouth), like the reference. */
enum class FaceExpression { CALM, FOCUSED, SKEPTICAL, DETERMINED, SURPRISED, HAPPY, WINK, GRUMPY, SLEEPY, ANGRY }
