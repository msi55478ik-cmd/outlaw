package com.jarves.mh.outlaw.godot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-3 critic SHOULDs S1 (token-less hello), S3 (res:// writes ask) and S5 (write_file waits out the parse check). */
class GodotShouldR3Test {
    // ---------------------------------------------------------------- S1
    @Test fun theTokenIsNeverSentToAProcessThatCannotProveIt() {
        FakeGodotBridge(proofs = false).use { squatter ->
            val client = GodotBridgeClient(squatter.port, { squatter.token })
            assertFalse(client.verifiedPing(2_000))
            assertTrue("the squatter never received the token", squatter.requests.none { it.has("token") })
            assertEquals("hello", squatter.requests.first().getString("cmd"))
        }
    }

    @Test fun theBridgeProvesTheTokenForItsOwnPortBeforeAnyTokenIsSent() {
        FakeGodotBridge().use { b ->
            assertTrue(b.client().verifiedPing(2_000))
            assertFalse(b.requests.first().has("token"))
        }
        // A relay that forwards the hello to the real bridge on another port gets a proof for that other port.
        FakeGodotBridge(provePort = 1).use { relay -> assertFalse(relay.client().verifiedPing(2_000)) }
    }

    // ---------------------------------------------------------------- S3
    @Test fun writesIntoTheProjectAsk() {
        for (src in listOf(
            "var f = FileAccess.open(\"res://gen.gd\", FileAccess.WRITE)",
            "var f = FileAccess.open(\"res://gen.gd\", FileAccess.READ_WRITE)",
            "func w(f):\n\tf.store_string(\"extends Node\")",
            "ResourceSaver.save(Resource.new(), \"res://x.tres\")",
            "ProjectSettings.save()",
            "var c = ConfigFile.new()\nc.save(\"res://override.cfg\")",
            "var s = load(\"res://../outside.gd\")",
        )) assertTrue(src, GodotScriptRisk.Kind.FILES in GodotScriptRisk.scan("extends Node\nfunc _ready():\n\t$src\n"))
    }

    @Test fun readingTheProjectStaysAutomatic() {
        for (src in listOf(
            "var f = FileAccess.open(\"res://data.json\", FileAccess.READ)\n\tprint(f.get_as_text())",
            "var t = load(\"res://icon.png\")",
            "var saved = 3",
        )) assertTrue(src, GodotScriptRisk.scan("extends Node\nfunc _ready():\n\t$src\n").isEmpty())
    }

    // ---------------------------------------------------------------- S5
    @Test fun writeFileWaitsLongerThanTheBridgesTwoParseChecks() {
        val bridge = listOfNotNull(System.getenv("OUTLAW_SRC_MAIN")?.let { "$it/../assets" }, "app/src/main/assets", "src/main/assets")
            .map { File(it, "godot/outlaw_godot_bridge.gd") }.first { it.isFile }.readText()
        val parse = Regex("""const PARSE_TIMEOUT_MS := (\d+)""").find(bridge)!!.groupValues[1].toInt()
        // write_file may run the parse check twice (raw, then with chat-app marks removed): Outlaw must outwait both.
        assertTrue("write_file waits ${GodotTools.WRITE_TIMEOUT_MS} ms; the bridge may take 2 × $parse ms",
            GodotTools.WRITE_TIMEOUT_MS >= 2 * parse + 10_000)
    }
}
