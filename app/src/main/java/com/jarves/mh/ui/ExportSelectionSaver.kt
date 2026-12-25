package com.jarves.mh.ui

import androidx.compose.runtime.saveable.Saver

/**
 * F4 (audit C #29): the export selection survives the activity being recreated while the system « Enregistrer » picker is
 * open (rotation, dark mode, low memory). With a plain remember it came back as « everything included », and the files
 * the person had unticked (a .env) went into the ZIP.
 */
internal val ExportSelectionSaver: Saver<ExportSelection, Any> = Saver(
    save = { s -> arrayListOf<Any>(s.defaultIncluded, ArrayList(s.overrides.keys), ArrayList(s.overrides.values)) },
    restore = { v ->
        val l = v as? List<*> ?: return@Saver null
        val keys = (l.getOrNull(1) as? List<*>)?.map { it as? String ?: return@Saver null } ?: return@Saver null
        val values = (l.getOrNull(2) as? List<*>)?.map { it as? Boolean ?: return@Saver null } ?: return@Saver null
        if (keys.size != values.size) return@Saver null
        ExportSelection(defaultIncluded = l.getOrNull(0) as? Boolean ?: return@Saver null, overrides = keys.zip(values).toMap())
    },
)
