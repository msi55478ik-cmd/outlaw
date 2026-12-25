package com.jarves.mh.ui.myagents

/**
 * Design critic B1 R1 S5: French writes « Ordinateur d’Astra », not « Ordinateur de Astra ». True when [name] starts with
 * a vowel (accents ignored: É, Î, Œ…). A name starting with H or Y keeps « de »: whether its h is mute or its y a vowel is
 * not knowable from the letters, and « de Hugo » is always correct where « d’Hanna » may not be.
 */
internal fun elidesDe(name: String): Boolean {
    val first = name.trimStart().firstOrNull() ?: return false
    if (first == 'Œ' || first == 'œ' || first == 'Æ' || first == 'æ') return true
    val base = java.text.Normalizer.normalize(first.toString(), java.text.Normalizer.Form.NFD).firstOrNull()?.lowercaseChar() ?: return false
    return base in "aeiou"
}
