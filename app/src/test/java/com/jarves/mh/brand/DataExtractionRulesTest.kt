package com.jarves.mh.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * beta2 gauntlet (security): nothing of the app — chats, databases, the Coffre's wrapped keys, the Linux files, the
 * secret prefs — leaves the phone through Android's cloud backup or an Android 12+ phone-to-phone transfer. RED on
 * 3182eacd: only pocket_secrets.xml was excluded, so a device transfer copied the chats and the databases.
 */
class DataExtractionRulesTest {
    private val main: File = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }.absoluteFile
    private val domains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun parse(f: File) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement

    private fun children(e: Element, tag: String): List<Element> =
        (0 until e.childNodes.length).map { e.childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

    @Test fun everyDomainIsExcludedFromCloudBackupAndDeviceTransfer() {
        val root = parse(File(main, "res/xml/data_extraction_rules.xml"))
        assertEquals("data-extraction-rules", root.tagName)
        for (section in listOf("cloud-backup", "device-transfer")) {
            val s = children(root, section)
            assertEquals("one <$section>", 1, s.size)
            assertTrue("<$section> has no <include> (an include would back up exactly that)", children(s.single(), "include").isEmpty())
            val excluded = children(s.single(), "exclude").filter { it.getAttribute("path") == "." }.map { it.getAttribute("domain") }.toSet()
            assertEquals("<$section> excludes every domain whole", domains, excluded)
        }
    }

    @Test fun theManifestTurnsBackupOffAndPointsAtTheRules() {
        val app = children(parse(File(main, "AndroidManifest.xml")), "application").single()
        assertEquals("false", app.getAttribute("android:allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttribute("android:dataExtractionRules"))
        assertTrue("no full-backup rules that could re-include files", app.getAttribute("android:fullBackupContent").isEmpty())
    }
}
