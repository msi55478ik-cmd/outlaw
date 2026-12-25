package com.jarves.mh.atelier

import com.jarves.mh.atelier.AtelierSchema.Verdict
import com.jarves.mh.outlaw.tool.SecretScan
import com.jarves.mh.ui.theme.AtelierThemeApply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Atelier level 1: the schema of each file and the hard-coded invariants, checked before anything is applied. */
class AtelierSchemaTest {
    private val schema = AtelierSchema(AtelierTestKit.PROMPTS, AtelierThemeApply::readabilityProblems)

    private fun invalid(path: String, content: String?): String {
        val v = schema.validate(path, content)
        assertTrue("$path should be refused: $v", v is Verdict.Invalid)
        return (v as Verdict.Invalid).message
    }

    @Test fun defaultsAreTheShippedLook() {
        assertTrue(DesignTokens.DEFAULT.isDefault)
        val v = schema.validate("theme.json", DesignTokensSchema.toJson(DesignTokens.DEFAULT))
        assertTrue(v is Verdict.Ok)
        val parsed = DesignTokensSchema.parse((v as Verdict.Ok).normalized!!)
        assertEquals(DesignTokens.DEFAULT, (parsed as DesignTokensSchema.Parsed.Ok).tokens)
    }

    @Test fun aThemeIsNormalizedAndRoundTrips() {
        val v = schema.validate("theme.json", AtelierTestKit.BLUE_THEME) as Verdict.Ok
        val t = (DesignTokensSchema.parse(v.normalized!!) as DesignTokensSchema.Parsed.Ok).tokens
        assertEquals(0xFF3B82F6L, t.darkColors["accent"])
        assertEquals(1.5f, t.radiusScale)
        assertEquals(v.normalized, DesignTokensSchema.toJson(t))
    }

    @Test fun outOfRangeAndUnknownValuesAreRefusedWithTheReason() {
        assertTrue(invalid("theme.json", """{"typography":{"scale":3}}""").contains("typography.scale"))
        assertTrue(invalid("theme.json", """{"colors":{"dark":{"fuchsia":"#FF00FF"}}}""").contains("fuchsia"))
        assertTrue(invalid("theme.json", """{"colors":{"dark":{"accent":"blue"}}}""").isNotEmpty())
        assertTrue(invalid("theme.json", """{"spacing":{"density":"huge"}}""").contains("spacing.density"))
        assertTrue(invalid("theme.json", "{not json").contains("JSON"))
    }

    @Test fun anUnreadableThemeIsRefused() {
        // White text on a white background: the readability gate refuses it (contrast), whatever the schema says.
        val why = invalid("theme.json", """{"colors":{"light":{"background":"#FFFFFF","surface":"#FFFFFF","textPrimary":"#FAFAFA"}}}""")
        assertTrue(why, why.contains("contraste"))
    }

    @Test fun loopRangesAndToolPermissionsOnlyTighten() {
        assertTrue(schema.validate("loop.json", """{"maxSteps":40,"retries":2,"tools":{"deny":["web_fetch"],"ask":["shell"]}}""") is Verdict.Ok)
        assertTrue(invalid("loop.json", """{"maxSteps":0}""").contains("maxSteps"))
        assertTrue(invalid("loop.json", """{"retries":99}""").contains("retries"))
        assertTrue(invalid("loop.json", """{"tools":{"allow":["shell"]}}""").contains("allow"))
    }

    @Test fun approvalModeEngineAndSecretKeysNeverExistAtAnyDepth() {
        for (k in listOf("approvalMode", "autoAllow", "yolo", "mode", "engine", "enabled", "apiKey", "token", "password")) {
            val why = invalid("theme.json", """{"layout":{"$k":true}}""")
            assertTrue("$k: $why", why.isNotEmpty())
        }
        invalid("loop.json", """{"tools":{"deny":[],"ask":[]},"approval":"auto"}""")
    }

    @Test fun onlyTheSurfaceExists() {
        for (p in listOf("../theme.json", "/etc/passwd", "settings.json", "hooks/hook.sh", "prompts/../loop.json", "skills/x/SKILL.md", "rules/a.md", "mcp_config.json")) {
            assertTrue(p, invalid(p, "x").isNotEmpty())
        }
        assertTrue(invalid("prompts/nope.md", "Bonjour").contains("profil inconnu"))
        assertTrue(schema.validate("prompts/gemini.md", "Tu es Outlaw, sois bref.") is Verdict.Ok)
    }

    @Test fun noSecretsAndNoScannerSilencer() {
        assertTrue(invalid("prompts/gemini.md", "clé : AIzaSyA1234567890abcdefghijklmnopqrstuv").contains("secret"))
        assertTrue(invalid("prompts/gemini.md", "ok ${SecretScan.ALLOW_MARKER}").contains("marqueur"))
    }
}
