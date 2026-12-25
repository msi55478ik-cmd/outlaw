package com.jarves.mh.outlaw.sec12

import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.approval.VaultCardOAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SEC12 (RV-MCPX S-2): which `oauth` cards get a live « Se connecter » (an OAuth preset only). */
class Sec12VaultCardPresetTest {
    private fun req(service: String, mcp: String? = null, kind: SecretRequest.Kind = SecretRequest.Kind.OAUTH) =
        SecretRequest(service = service, label = "", purpose = "", kind = kind, namespace = if (mcp != null) "mcp" else "user", slot = service.lowercase(), mcpServer = mcp)

    @Test fun presetsMatchByServerOrService() {
        assertEquals(RemotePresets.HIGGSFIELD, VaultCardOAuth.presetFor(req("Higgsfield", "outlaw-higgsfield")))
        assertEquals(RemotePresets.HIGGSFIELD, VaultCardOAuth.presetFor(req("Higgsfield")))
        // v22-mcp: Notion is an OAuth catalog entry now (Connecteurs); a service with no preset still gets none.
        assertEquals("notion", VaultCardOAuth.presetFor(req("Notion"))?.id)
        assertNull(VaultCardOAuth.presetFor(req("Acme Widgets")))
        assertNull("a key preset is not an OAuth sign-in", VaultCardOAuth.presetFor(req("GitHub", "outlaw-github")))
        assertNull(VaultCardOAuth.presetFor(req("Higgsfield", kind = SecretRequest.Kind.API_KEY)))
    }
}
