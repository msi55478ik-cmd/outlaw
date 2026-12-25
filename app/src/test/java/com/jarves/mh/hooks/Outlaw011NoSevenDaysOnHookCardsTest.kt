package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.ui.tools.ApprovalRisk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 final, item 13 (root's review of fr_light_d6_approval_edit at 8d521352: « Autoriser pendant 7 jours dans
 * ce projet » under the INTERNET card and under the file-edit card). Promise B covers the hook cards too: the network, a
 * push, a file edit that reached the person (in-project writes no longer ask, so it is outside the project or a secret)
 * are NEVER remembered — neither the broker (ApprovalProtocol.canRemember) nor the card (ApprovalRisk) offers it.
 * RED on 8d521352.
 */
class Outlaw011NoSevenDaysOnHookCardsTest {
    private fun req(kind: ApprovalKind, what: String) = ApprovalRequest("r", "tool", kind, "", what, createdAt = 0L)

    @Test fun theBrokerNeverRemembersTheNetworkAPushOrAFileEdit() {
        assertFalse(ApprovalProtocol.canRemember(req(ApprovalKind.NETWORK, "https://docs.wave.com/business/checkout")))
        assertFalse(ApprovalProtocol.canRemember(req(ApprovalKind.FILE_EDIT, "app/panier/page.tsx")))
        assertFalse(ApprovalProtocol.canRemember(req(ApprovalKind.COMMAND, "git push origin main")))
        assertFalse(ApprovalProtocol.canRemember(req(ApprovalKind.COMMAND, "git push")))
        assertTrue("an in-project test run may still be remembered", ApprovalProtocol.canRemember(req(ApprovalKind.COMMAND, "npm test")))
    }

    @Test fun theCardNeverDrawsSevenDaysForThem() {
        assertFalse(ApprovalRisk.canAlwaysAllow(ApprovalKind.NETWORK, "https://docs.wave.com/business/checkout"))
        assertFalse(ApprovalRisk.canAlwaysAllow(ApprovalKind.FILE_EDIT, "app/panier/page.tsx"))
        assertFalse(ApprovalRisk.canAlwaysAllow(ApprovalKind.COMMAND, "git push origin main"))
        assertTrue(ApprovalRisk.canAlwaysAllow(ApprovalKind.COMMAND, "npm test"))
    }
}
