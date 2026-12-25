package com.jarves.mh.outlaw.agents

import kotlin.random.Random

/**
 * 2.2 « Nouvel agent » (Guest 2026-10-26 09:47Z and 09:50Z « garde nos mascottes 3D »): what an agent wears on its
 * clay mascot — a hat, glasses and one accessory, each « Aucun » by default. The shell colour is [PersonalAgent.tint].
 * Our own drawings (ui/agents/MascotOutfit.kt); nothing is copied from the reference app. Pure and unit-tested.
 */
data class AgentOutfit(
    val hat: OutfitHat = OutfitHat.NONE,
    val glasses: OutfitGlasses = OutfitGlasses.NONE,
    val accessory: OutfitAccessory = OutfitAccessory.NONE,
) {
    val isEmpty: Boolean get() = hat == OutfitHat.NONE && glasses == OutfitGlasses.NONE && accessory == OutfitAccessory.NONE

    /** « CAP|NONE|SCARF »: what [PersonalAgentStore] keeps (null for an empty outfit). */
    fun encode(): String? = if (isEmpty) null else listOf(hat.name, glasses.name, accessory.name).joinToString("|")

    companion object {
        /** Null/blank/garbage = no outfit; an unknown part name (a later version's) is « Aucun » for that part. */
        fun decode(text: String?): AgentOutfit {
            val parts = text?.trim()?.split('|')?.takeIf { it.size == 3 } ?: return AgentOutfit()
            return AgentOutfit(
                OutfitHat.entries.firstOrNull { it.name == parts[0] } ?: OutfitHat.NONE,
                OutfitGlasses.entries.firstOrNull { it.name == parts[1] } ?: OutfitGlasses.NONE,
                OutfitAccessory.entries.firstOrNull { it.name == parts[2] } ?: OutfitAccessory.NONE,
            )
        }

        /**
         * « Surprends-moi »: a random outfit, never [avoid] (a tap always changes something). About half the parts stay
         * « Aucun », so a mascot stays readable at 40 dp.
         */
        fun random(random: Random, avoid: AgentOutfit? = null): AgentOutfit {
            repeat(12) {
                val o = AgentOutfit(
                    if (random.nextBoolean()) OutfitHat.entries.random(random) else OutfitHat.NONE,
                    if (random.nextInt(3) == 0) OutfitGlasses.entries.random(random) else OutfitGlasses.NONE,
                    if (random.nextBoolean()) OutfitAccessory.entries.random(random) else OutfitAccessory.NONE,
                )
                if (o != avoid) return o
            }
            return if (avoid?.hat == OutfitHat.CAP) AgentOutfit(OutfitHat.CROWN) else AgentOutfit(OutfitHat.CAP)
        }
    }
}

enum class OutfitHat { NONE, CAP, BEANIE, TOP_HAT, CROWN, PARTY }

enum class OutfitGlasses { NONE, ROUND, SQUARE, SHADES, MONOCLE }

enum class OutfitAccessory { NONE, SCARF, BOWTIE, HEADPHONES, FLOWER, ANTENNA }
