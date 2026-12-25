package com.jarves.mh.outlaw.godot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F1 (critic R8B SHOULD 2, GodotTools autoloadCard): the person's card listed the Unresolved entries as the
 * engine wrote them, in English (« • the project's uid files (changed while Godot was starting) ») under a French line.
 * The card now says them through GodotTexts in the phone's language; the model keeps the English entries.
 */
class GodotCardEntryI18nTest {
    private val fr = GodotTexts()
    private val unresolved = GodotAutoloads.Verdict.Unresolved(
        listOf(
            GodotAutoloads.PIN_UIDS + " " + GodotAutoloads.CHANGED_MARK,
            GodotAutoloads.PIN_ROOT + " " + GodotAutoloads.CHANGED_MARK,
            GodotAutoloads.PIN_CLASSES,
            "res://mark.gd " + GodotAutoloads.CHANGED_MARK,
            "res://override.cfg (settings syntax)",
            "more than 4000 files",
        ),
    )

    @Test fun theFrenchCardHasNoEnglishMark() {
        val prev = GodotTexts.current
        GodotTexts.current = fr
        try {
            val card = GodotTools.autoloadCard(unresolved).first
            listOf("changed while", "the project", "class_name scripts", "uid files", "settings syntax", "more than").forEach { en ->
                assertFalse("« $en » on the French card:\n$card", card.contains(en))
            }
            listOf(
                // Critic F1 S2: a noun form that agrees with any entry (« les fichiers … (modification …) »).
                "• les fichiers uid du projet (modification pendant le démarrage de Godot)",
                "• le dossier du projet (modification pendant le démarrage de Godot)",
                "• les scripts class_name du projet",
                "• \u2068res://mark.gd\u2069 (modification pendant le démarrage de Godot)",
                "• \u2068res://override.cfg\u2069 (syntaxe des réglages)",
                "• plus de 4000 fichiers",
            ).forEach { line -> assertTrue("missing « $line »:\n$card", card.contains(line)) }
            // Nothing is approved from this card.
            assertEquals(null, GodotTools.autoloadCard(unresolved).second)
        } finally {
            GodotTexts.current = prev
        }
    }

    @Test fun theModelStillReadsTheEnglishEntries() {
        val prev = GodotTexts.current
        GodotTexts.current = fr
        try {
            val model = GodotTools.autoloadOutcome(unresolved).content
            assertTrue(model, model.contains(GodotAutoloads.CHANGED_MARK) && model.contains("kept changing between the check and Godot's start"))
        } finally {
            GodotTexts.current = prev
        }
    }

    @Test fun aPathStaysVisibleAndUntranslated() {
        // A hidden character in a project path is still shown as its code (the card never hides one).
        // Critic F1 S4b: the path is an isolate (FSI…PDI) so it keeps its order inside an Arabic line.
        assertEquals("\u2068res://a\\u202Eb.gd\u2069", GodotTools.cardEntry("res://a\u202Eb.gd", fr))
        assertEquals("plus de 12 fichiers", GodotTools.cardEntry("more than 12 files", fr, java.util.Locale.FRENCH))
    }

    @Test fun theArabicCardCountsInArabicDigitsAndReadsRightToLeft() {
        // Critic F1 S3/S4b: « أكثر من ٤٠٠٠ ملف », and the changed-mark line opens with RLM.
        val ar = GodotTexts(moreFiles = "أكثر من %1\$s ملف", changedMark = "\u200F%1\$s (تغيير أثناء بدء Godot)")
        val arabic = java.util.Locale.forLanguageTag("ar")
        assertEquals("أكثر من ٤٠٠٠ ملف", GodotTools.cardEntry("more than 4000 files", ar, arabic))
        val line = GodotTools.cardEntry("res://mark.gd " + GodotAutoloads.CHANGED_MARK, ar, arabic)
        assertTrue(line, line.startsWith("\u200F\u2068res://mark.gd\u2069"))
    }

    @Test fun theChangedMarkIsANounInEveryLocale() {
        // Critic F1 S2: no verb that has to agree with « les fichiers », « la carpeta », « папка », « ملفات ».
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val verbs = mapOf("values-fr" to "a changé", "values-es" to "cambió", "values-ru" to "изменилось", "values-ar" to "تغيّر ", "values-hi" to "बदला)")
        verbs.forEach { (dir, verb) ->
            val v = Regex("<string name=\"godot_changed_mark\">(.*?)</string>").find(main.resolve("res/$dir/strings_godot.xml").readText())!!.groupValues[1]
            assertFalse("$dir agrees with nothing: $v", v.contains(verb))
        }
    }

    @Test fun everyLocaleSaysTheEntriesAndTheEngineWiresThem() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val keys = mapOf(
            "godot_pin_root" to false, "godot_pin_uids" to false, "godot_pin_classes" to false,
            "godot_changed_mark" to true, "godot_settings_syntax" to true, "godot_more_files" to true,
        )
        listOf("values", "values-fr", "values-ar", "values-es", "values-hi", "values-ru", "values-zh").forEach { dir ->
            val xml = main.resolve("res/$dir/strings_godot.xml").readText()
            keys.forEach { (k, placeholder) ->
                val v = Regex("<string name=\"$k\">(.*?)</string>").find(xml)?.groupValues?.get(1)
                assertTrue("$dir lacks $k", !v.isNullOrBlank())
                assertEquals("$dir $k placeholder", placeholder, v!!.contains("%1\$s"))
            }
        }
        val wiring = main.resolve("java/com/jarves/mh/ui/OutlawEngineWiring.kt").readText()
        listOf("pinRoot", "pinUids", "pinClasses", "changedMark", "settingsSyntax", "moreFiles").zip(keys.keys).forEach { (field, key) ->
            assertTrue("$field is wired", wiring.contains("$field = str(R.string.$key)"))
        }
    }
}
