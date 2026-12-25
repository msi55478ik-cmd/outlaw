package com.jarves.mh.outlaw.connect

import com.jarves.mh.R

/**
 * 0.2.2 B3 — the plugins catalogue (Hark « Connecteurs » / ChatGPT « Plugins », Guest's videos 3:05–3:08 PM): every row
 * has a one-line description, every plugin page a few prompts to try. Only what really works is listed: the real API
 * connectors ([ConnectorId.real]; Drive and Dropbox stay hidden) and the built-in web tools, which are always on.
 * Access is given once, on the connect page: after that the plugin's reads never ask; a send or a change always asks.
 */
object PluginGuide {
    /** The built-in plugins: real tools every agent has, nothing to connect (web_search / web_fetch, weather, places). */
    enum class Builtin(val key: String, val title: Int, val description: Int, val tools: List<String>) {
        WEB("web", R.string.b3p_web, R.string.b3p_d_web, listOf("web_search", "web_fetch")),
        WEATHER("weather", R.string.b3p_weather, R.string.b3p_d_weather, listOf("weather")),
        MAPS("maps", R.string.b3p_maps, R.string.b3p_d_maps, listOf("places")),
        ;

        companion object {
            fun of(key: String?): Builtin? = entries.firstOrNull { it.key == key }
        }
    }

    /** The one-line description under a connector's name (never empty for a listed connector). */
    fun description(id: ConnectorId): Int = when (id) {
        ConnectorId.MAIL -> R.string.b3p_d_mail
        ConnectorId.GOOGLE_CALENDAR -> R.string.b3p_d_calendar
        ConnectorId.NOTION -> R.string.b3p_d_notion
        ConnectorId.GITHUB -> R.string.b3p_d_github
        ConnectorId.SLACK -> R.string.b3p_d_slack
        ConnectorId.TELEGRAM -> R.string.b3p_d_telegram
        ConnectorId.DISCORD -> R.string.b3p_d_discord
        ConnectorId.COMPOSIO, ConnectorId.MCP_SERVER -> R.string.b3p_d_composio
        ConnectorId.OPENROUTER, ConnectorId.GEMINI, ConnectorId.GROQ, ConnectorId.OPENAI_COMPATIBLE -> R.string.b3p_d_ai
        ConnectorId.GOOGLE_DRIVE, ConnectorId.DROPBOX -> 0
    }

    private fun ex(a: Int, b: Int, c: Int) = listOf(a, b, c)

    /** The prompts the plugin page offers to try (a model key or a server has none: it is not a plugin you ask things of). */
    fun examples(id: ConnectorId): List<Int> = when (id) {
        ConnectorId.MAIL -> ex(R.string.b3p_ex_mail_1, R.string.b3p_ex_mail_2, R.string.b3p_ex_mail_3)
        ConnectorId.GOOGLE_CALENDAR -> ex(R.string.b3p_ex_calendar_1, R.string.b3p_ex_calendar_2, R.string.b3p_ex_calendar_3)
        ConnectorId.NOTION -> ex(R.string.b3p_ex_notion_1, R.string.b3p_ex_notion_2, R.string.b3p_ex_notion_3)
        ConnectorId.GITHUB -> ex(R.string.b3p_ex_github_1, R.string.b3p_ex_github_2, R.string.b3p_ex_github_3)
        ConnectorId.SLACK -> ex(R.string.b3p_ex_slack_1, R.string.b3p_ex_slack_2, R.string.b3p_ex_slack_3)
        ConnectorId.TELEGRAM -> ex(R.string.b3p_ex_telegram_1, R.string.b3p_ex_telegram_2, R.string.b3p_ex_telegram_3)
        ConnectorId.DISCORD -> ex(R.string.b3p_ex_discord_1, R.string.b3p_ex_discord_2, R.string.b3p_ex_discord_3)
        else -> emptyList()
    }

    fun examples(b: Builtin): List<Int> = when (b) {
        Builtin.WEB -> ex(R.string.b3p_ex_web_1, R.string.b3p_ex_web_2, R.string.b3p_ex_web_3)
        Builtin.WEATHER -> ex(R.string.b3p_ex_weather_1, R.string.b3p_ex_weather_2, R.string.b3p_ex_weather_3)
        Builtin.MAPS -> ex(R.string.b3p_ex_maps_1, R.string.b3p_ex_maps_2, R.string.b3p_ex_maps_3)
    }

    /** A plugin you ask things of shows the « access once » line on its connect page (a model key does not). */
    fun grantsAccess(id: ConnectorId): Boolean = examples(id).isNotEmpty()

    /**
     * The connector tools that only READ the connected service: connecting was the consent, so they never ask again.
     * Everything else a connector does (send, post, flag, open an issue) keeps asking in every mode.
     */
    val READ_TOOLS = setOf("mail_list", "mail_read", "github_get", "notion_search", "calendar_events")
}
