package com.jarves.mh.outlaw.godot

/**
 * The words the Godot tools put on their cards (French defaults, tutoiement, curly ’). The engine wiring sets [current]
 * from strings_godot.xml in the phone's language. %1$s-style placeholders, filled by [fmt].
 */
data class GodotTexts(
    val autoDone: String = "Fait automatiquement",
    val notInstalled: String = "Godot n’est pas installé : Réglages › Connecteurs › Godot",
    val noLinux: String = "Installe d’abord Linux dans Outlaw",
    val noStart: String = "Godot n’a pas démarré",
    val portTaken: String = "Le port de Godot est déjà pris",
    val noAnswer: String = "Godot ne répond pas",
    val dropped: String = "Godot s’est arrêté, il redémarre au prochain essai",
    val failed: String = "Godot : %1\$s",
    val needsApproval: String = "Demande ton accord : %1\$s",
    val projectInfo: String = "Projet Godot · fichiers : %1\$s",
    val sceneTree: String = "Scène · nœuds : %1\$s",
    val edited: String = "Godot · %1\$s",
    val scriptWritten: String = "Script écrit · %1\$s",
    val scriptError: String = "Script écrit, erreur de syntaxe · %1\$s",
    val ran: String = "Jeu testé · %1\$s s · erreurs : %2\$s",
    val shot: String = "Aperçu · %1\$s × %2\$s",
    val noRenderer: String = "Pas d’image sans affichage : utilise « Jouer »",
    val exportedWeb: String = "Prêt à jouer · %1\$s Mo",
    val exportedApk: String = "APK prêt · %1\$s Mo",
    val exportFailed: String = "L’export n’a pas abouti",
    val exportNoSpace: String = "Pas assez de place pour l’export (%1\$s Mo)",
    val exportTemplateFailed: String = "Le modèle d’export n’a pas pu être téléchargé",
    val signFailed: String = "APK exporté, signature impossible",
    val cloudNotConnected: String = "Aucun espace cloud relié : export sur le téléphone",
    val cloudCard: String = "Envoyer le projet Godot au cloud · fichiers : %1\$s · %2\$s Mo",
    val cloudChanged: String = "Le projet a changé depuis ton accord : rien n’a été envoyé",
    val cardEnd: String = "fin du script · lignes : %1\$s · caractères : %2\$s",
    val tooLong: String = "Script trop long pour être relu en entier : découpe-le",
    /** r3 MUST 2: a flagged call approved from the notification is not run; the yes belongs on the card in Outlaw. */
    val seeCard: String = "Script long : approuve-le sur la carte",
    /** r3 MUST 3: the approval card for flagged project files. */
    val flaggedEnd: String = "fin des fichiers signalés · fichiers : %1\$s · caractères : %2\$s",
    val flaggedUnshowable: String = "Ces fichiers ne peuvent pas être montrés en entier (binaire ou trop long) : rien n’est approuvé",
    /** R6 (critic R5 SHOULD): an autoload (or a file it loads) the check cannot follow: its own reason, not « binary or too long ». */
    val autoloadCantCheck: String = "Un autoload, ou un fichier qu’il charge, ne peut pas être vérifié : rien n’est approuvé",
    val flaggedNoPreview: String = "Impossible de relire les fichiers signalés : rien n’est approuvé",
    /** beta-4 F1 (critic R8B SHOULD 2): the entries the autoload card lists, said in the person's language. */
    val pinRoot: String = "le dossier du projet",
    val pinUids: String = "les fichiers uid du projet",
    val pinClasses: String = "les scripts class_name du projet",
    val changedMark: String = "%1\$s (modification pendant le démarrage de Godot)",
    val settingsSyntax: String = "%1\$s (syntaxe des réglages)",
    val moreFiles: String = "plus de %1\$s fichiers",
    /** What each risk the scan names means, on the approval card (the bridge's kind codes → plain words). */
    val kinds: Map<String, String> = mapOf(
        "process" to "lance des programmes",
        "system" to "touche au système",
        "network" to "réseau",
        "files" to "fichiers hors du projet",
        "native" to "code natif",
        "dynamic" to "code dynamique",
        "editor" to "outil d’éditeur",
        "unicode" to "caractères inhabituels dans le code",
        "outside_project" to "écrit hors du projet",
        "project_settings" to "réglages du projet",
    ),
) {
    /** A kind code in plain words; an unknown code stays as it is (never empty). */
    fun kindName(code: String): String = kinds[code] ?: code

    fun fmt(s: String, vararg a: String): String {
        var out = s
        a.forEachIndexed { i, v -> out = out.replace("%${i + 1}\$s", v) }
        return out
    }

    companion object {
        @Volatile var current = GodotTexts()
    }
}
