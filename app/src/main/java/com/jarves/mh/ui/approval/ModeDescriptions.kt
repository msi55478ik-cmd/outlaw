package com.jarves.mh.ui.approval

import androidx.annotation.StringRes
import com.jarves.mh.R
import com.jarves.mh.hooks.AgyDemanderGate
import com.jarves.mh.hooks.ModeMigration

/**
 * REVIEW_A item 2: the « Demander » description must say what the engine really does.
 *
 * agy 1.3.5 has no mode that asks before each command (REL-043, real binary): « Demander » launches it with
 * `--mode accept-edits`, and commands are asked only through « Demander avant les commandes ». Until the H0 probe
 * proves an agy ask mode ([AgyDemanderGate.requestModeProven]), agy shows 0.4.3's truthful text
 * (`l03_mode_review_desc_agy`); the « chaque commande attend ton tap » text is shown only where it is true.
 */
object ModeDescriptions {
    /** 2.2 copy cut: only the agy caveat stays (a fact the person needs); « Demander » needs no caption where it is true. */
    @StringRes
    fun reviewDesc(engine: ModeMigration.Engine, agyProven: Boolean = AgyDemanderGate.requestModeProven): Int? =
        if (engine == ModeMigration.Engine.AGY && !agyProven) R.string.l03_mode_review_desc_agy else null
}
