package com.jarves.mh.outlaw.tool.web

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.tools.ApprovalKind
import java.net.URLEncoder
import org.json.JSONObject

/**
 * 0.2.2 B3 — the « Météo » and « Cartes » plugins (Guest's list: web, maps, weather). Real calls to public services that
 * need no key and no account: Open-Meteo (forecast + city search) and OpenStreetMap Nominatim (places). Reads only, like
 * web_search: they never ask (ToolAccess.READ).
 */
private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

private suspend fun HttpFetcher.json(url: String, headers: Map<String, String> = emptyMap()): String? {
    val r = get(url, 512 * 1024, headers)
    return if (r.code in 200..299) String(r.body, Charsets.UTF_8) else null
}

/** weather: current conditions and the next days' forecast for a city. */
class WeatherTool(private val fetcher: HttpFetcher = UrlConnectionFetcher) : Tool {
    override val spec = ToolSpec(
        name = NAME,
        description = "Weather for a city: current conditions and the daily forecast (min/max °C, rain chance). Use for any weather question.",
        parametersSchema = objectSchema(listOf("city" to stringProp("City name, e.g. Abidjan or Paris, France"), "days" to intProp("1-7, default 3")), listOf("city")),
        access = ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(ApprovalKind.NETWORK, "Météo", Args.parse(call.argumentsJson)?.str("city").orEmpty(), canAlwaysAllow = false)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"city": "Abidjan"}""")
        val city = a.str("city")?.trim()?.takeIf { it.isNotEmpty() } ?: return badArgs(NAME, "city is missing", """{"city": "Abidjan"}""")
        val days = (a.int("days") ?: 3).coerceIn(1, 7)
        return try {
            val geo = fetcher.json("https://geocoding-api.open-meteo.com/v1/search?count=1&format=json&name=" + enc(city))
                ?.let { JSONObject(it).optJSONArray("results")?.optJSONObject(0) } ?: return ToolOutcome("no place found for '$city'", "météo : lieu introuvable")
            val place = listOf(geo.optString("name"), geo.optString("admin1"), geo.optString("country")).filter { it.isNotBlank() }.distinct().joinToString(", ")
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${geo.optDouble("latitude")}&longitude=${geo.optDouble("longitude")}" +
                "&current=temperature_2m,weather_code,wind_speed_10m&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=$days"
            val f = fetcher.json(url)?.let { JSONObject(it) } ?: return toolError(NAME, "the forecast service did not answer")
            ToolOutcome(format(place, f), "météo · ${geo.optString("name")}")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            toolError(NAME, "weather failed: ${e.message}")
        }
    }

    companion object {
        const val NAME = "weather"

        fun format(place: String, f: JSONObject): String = buildString {
            append(place).append('\n')
            f.optJSONObject("current")?.let { c ->
                append("Now: ").append(c.optDouble("temperature_2m")).append(" °C, ").append(sky(c.optInt("weather_code")))
                append(", wind ").append(c.optDouble("wind_speed_10m")).append(" km/h\n")
            }
            f.optJSONObject("daily")?.let { d ->
                val t = d.optJSONArray("time") ?: return@let
                for (i in 0 until t.length()) {
                    append(t.optString(i)).append(": ").append(sky(d.optJSONArray("weather_code")?.optInt(i) ?: -1))
                    append(", ").append(d.optJSONArray("temperature_2m_min")?.optDouble(i)).append("–").append(d.optJSONArray("temperature_2m_max")?.optDouble(i)).append(" °C")
                    d.optJSONArray("precipitation_probability_max")?.optInt(i, -1)?.takeIf { it >= 0 }?.let { append(", rain ").append(it).append(" %") }
                    append('\n')
                }
            }
        }.trimEnd()

        /** WMO weather codes (Open-Meteo) in words. */
        fun sky(code: Int): String = when (code) {
            0 -> "clear"
            1, 2 -> "partly cloudy"
            3 -> "overcast"
            45, 48 -> "fog"
            51, 53, 55, 56, 57 -> "drizzle"
            61, 63, 65, 66, 67, 80, 81, 82 -> "rain"
            71, 73, 75, 77, 85, 86 -> "snow"
            95, 96, 99 -> "thunderstorm"
            else -> "unknown"
        }
    }
}

/** places: find a place (a shop, a monument, an address) and give its full address, coordinates and a map link. */
class PlacesTool(private val fetcher: HttpFetcher = UrlConnectionFetcher) : Tool {
    override val spec = ToolSpec(
        name = NAME,
        description = "Find a place or an address on the map (OpenStreetMap). Returns names, full addresses, coordinates and a map link.",
        parametersSchema = objectSchema(listOf("query" to stringProp("What to find, e.g. pharmacie Cocody Abidjan"), "max_results" to intProp("1-8, default 5")), listOf("query")),
        access = ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(ApprovalKind.NETWORK, "Cartes", Args.parse(call.argumentsJson)?.str("query").orEmpty(), canAlwaysAllow = false)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"query": "Louvre Paris"}""")
        val q = a.str("query")?.trim()?.takeIf { it.isNotEmpty() } ?: return badArgs(NAME, "query is missing", """{"query": "Louvre Paris"}""")
        val max = (a.int("max_results") ?: 5).coerceIn(1, 8)
        return try {
            val body = fetcher.json("https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=0&limit=$max&q=" + enc(q), mapOf("User-Agent" to USER_AGENT))
                ?: return toolError(NAME, "the map service did not answer")
            val list = org.json.JSONArray(body)
            if (list.length() == 0) return ToolOutcome("no place found for '$q'", "cartes : 0")
            ToolOutcome(format(list), "cartes « ${q.take(60)} » : ${list.length()}")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            toolError(NAME, "places failed: ${e.message}")
        }
    }

    companion object {
        const val NAME = "places"
        const val USER_AGENT = "Outlaw-Android (places plugin)"

        fun format(list: org.json.JSONArray): String = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapIndexed { i, p ->
            val lat = p.optString("lat"); val lon = p.optString("lon")
            "${i + 1}. ${p.optString("display_name")}\n   $lat, $lon\n   https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=17/$lat/$lon"
        }.joinToString("\n")
    }
}
