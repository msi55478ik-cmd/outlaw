package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CHAIN127 (2026-10-21): the 1.2.7 full chain went red at 00:27 UTC on S3SheetsShots « files »: its fixture file
 * "package.json" sits 26 h before the wall clock, and between 00:00 and 02:00 UTC that is two calendar days back,
 * so the Files row read « Avant-hier » instead of the golden's « Hier ». D5Shots had already met this (0.4.1) and
 * wears [MiddayTimeZone]; S3SheetsShots did not. This guard makes the rule hold for every screenshot class:
 * a fixture placed a non-whole number of days before `now` must run under [MiddayTimeZone].
 */
class GoldenMiddayClockGuardTest {
    private val offset = Regex("""now\s*-\s*([0-9_]+)\s*\*\s*(3_600_000|86_400_000)L?""")

    @Test fun `screenshot fixtures with a part-day offset run under MiddayTimeZone`() {
        val root = File("src/test/java")
        assertTrue("test sources not found from ${File(".").absolutePath}", root.isDirectory)
        val offenders = root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") && it.name != "GoldenMiddayClockGuardTest.kt" }
            .mapNotNull { file ->
                val text = file.readText()
                if (!text.contains(": ScreenshotBase()")) return@mapNotNull null
                val partDay = offset.findAll(text).any { m ->
                    val n = m.groupValues[1].replace("_", "").toLong()
                    val hours = if (m.groupValues[2] == "86_400_000") n * 24 else n
                    hours % 24 != 0L
                }
                if (partDay && !text.contains("MiddayTimeZone()")) file.name else null
            }.toList()
        assertEquals("screenshot classes whose day groups/labels depend on the hour the suite runs", emptyList<String>(), offenders)
    }

    @Test fun `MiddayTimeZone puts the local clock at noon on the UTC date`() {
        val rule = MiddayTimeZone()
        val saved = java.util.TimeZone.getDefault()
        val apply = rule.apply(object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val utc = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
                val local = java.time.ZonedDateTime.now(java.util.TimeZone.getDefault().toZoneId())
                assertTrue("local hour ${local.hour}", local.hour in 11..13)
                assertEquals(utc.toLocalDate(), local.toLocalDate())
            }
        }, org.junit.runner.Description.EMPTY)
        apply.evaluate()
        assertEquals(saved, java.util.TimeZone.getDefault())
    }
}
