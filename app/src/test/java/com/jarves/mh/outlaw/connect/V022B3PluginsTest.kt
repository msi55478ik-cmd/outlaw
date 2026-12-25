package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.tool.web.HttpFetcher
import com.jarves.mh.outlaw.tool.web.HttpResponse
import com.jarves.mh.outlaw.tool.web.PlacesTool
import com.jarves.mh.outlaw.tool.web.WeatherTool
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 B3 item 1 — the real plugins catalogue: only what works, a description each, examples, access given once. */
class V022B3PluginsTest {
    @Test fun everyListedPluginSaysWhatItDoesAndUnfinishedOnesAreHidden() {
        val rows = ConnectCatalog.apiRows { true }
        assertFalse(ConnectorId.GOOGLE_DRIVE in rows)
        assertFalse(ConnectorId.DROPBOX in rows)
        rows.forEach { assertTrue("no description for $it", PluginGuide.description(it) != 0) }
        PluginGuide.Builtin.entries.forEach { assertTrue(it.description != 0 && PluginGuide.examples(it).size == 3) }
    }

    @Test fun theServicesYouAskThingsOfHaveThreeExamples() {
        listOf(ConnectorId.MAIL, ConnectorId.GOOGLE_CALENDAR, ConnectorId.NOTION, ConnectorId.GITHUB, ConnectorId.SLACK, ConnectorId.TELEGRAM, ConnectorId.DISCORD)
            .forEach { assertEquals("$it", 3, PluginGuide.examples(it).size); assertTrue(PluginGuide.grantsAccess(it)) }
        assertFalse(PluginGuide.grantsAccess(ConnectorId.OPENROUTER))
    }

    @Test fun readsOfAConnectedServiceNeverAskButSendsStillDo() {
        val src = File("src/main/java/com/jarves/mh/outlaw/connect/ConnectorTools.kt").readText()
        assertTrue(src.contains("if (tool in PluginGuide.READ_TOOLS) ToolAccess.READ else access"))
        PluginGuide.READ_TOOLS.forEach { assertTrue("$it is a connector tool", src.contains("\"$it\"")) }
        listOf("mail_draft", "slack_post", "telegram_send", "discord_send", "github_create_issue", "mail_flag").forEach { assertFalse(it in PluginGuide.READ_TOOLS) }
    }

    private fun fake(vararg answers: Pair<String, String>) = HttpFetcher { url, _, _ ->
        val body = answers.firstOrNull { url.contains(it.first) }?.second ?: "{}"
        HttpResponse(200, "application/json", body.toByteArray(), false, url)
    }

    @Test fun weatherReadsTheForecastForACity() = runBlocking {
        val f = fake(
            "geocoding-api" to """{"results":[{"name":"Abidjan","admin1":"Abidjan","country":"Côte d’Ivoire","latitude":5.35,"longitude":-4.0}]}""",
            "api.open-meteo.com" to """{"current":{"temperature_2m":29.5,"weather_code":61,"wind_speed_10m":12.0},"daily":{"time":["2026-11-04"],"weather_code":[3],"temperature_2m_min":[24.0],"temperature_2m_max":[31.0],"precipitation_probability_max":[70]}}""",
        )
        val out = WeatherTool(f).run(com.jarves.mh.outlaw.core.ToolCall("1", "weather", """{"city":"Abidjan"}"""), com.jarves.mh.outlaw.tool.ToolContext("r", "p", "p", File("."), "/workspace/p"))
        assertTrue(out.content, out.content.contains("Abidjan, Côte d’Ivoire"))
        assertTrue(out.content, out.content.contains("Now: 29.5 °C, rain"))
        assertTrue(out.content, out.content.contains("2026-11-04: overcast, 24.0–31.0 °C, rain 70 %"))
    }

    @Test fun placesGivesTheAddressAndAMapLink() {
        val list = org.json.JSONArray("""[{"display_name":"Musée du Louvre, Paris, France","lat":"48.86","lon":"2.33"}]""")
        val text = PlacesTool.format(list)
        assertTrue(text, text.startsWith("1. Musée du Louvre, Paris, France"))
        assertTrue(text, text.contains("https://www.openstreetmap.org/?mlat=48.86&mlon=2.33"))
    }
}
