package com.jarves.mh.outlaw.connect

/**
 * OUTLAW 0.2.0 lot I2 « connecteurs suggérés » : the catalogue's connectors whose Android app is on the phone come first,
 * under « Suggérés ». Only the packages listed here are asked about — each one is declared in the manifest's <queries>
 * (no QUERY_ALL_PACKAGES, no broad visibility) — and only for connectors that really work and are not connected yet.
 */
object SuggestedConnectors {
    val PACKAGES: Map<ConnectorId, List<String>> = mapOf(
        ConnectorId.MAIL to listOf("com.google.android.gm", "com.microsoft.office.outlook"),
        ConnectorId.GOOGLE_CALENDAR to listOf("com.google.android.calendar"),
        ConnectorId.NOTION to listOf("notion.id"),
        ConnectorId.GITHUB to listOf("com.github.android"),
        ConnectorId.SLACK to listOf("com.Slack"),
        ConnectorId.TELEGRAM to listOf("org.telegram.messenger"),
        ConnectorId.DISCORD to listOf("com.discord"),
        ConnectorId.GEMINI to listOf("com.google.android.apps.bard"),
    )

    /** At most [max] connectors, in the catalogue's order, whose app [installed] says is there and that are not [connected]. */
    fun suggested(installed: (String) -> Boolean, connected: (ConnectorId) -> Boolean, max: Int = 4): List<ConnectorId> =
        ConnectorId.entries.filter { id ->
            id.real && !connected(id) && PACKAGES[id].orEmpty().any { runCatching { installed(it) }.getOrDefault(false) }
        }.take(max)

    /** Android: whether [pkg] is installed (visible because it is declared in <queries>). */
    fun installedOn(context: android.content.Context): (String) -> Boolean = { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    }
}
