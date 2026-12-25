package com.jarves.mh.runtime.mausbot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ENG-M3 (RV-ENGM SHOULD-1/5/7): off means off, the screen's exit stops the server, enterprise/ never extracted. */
class MausBotGatesTest {
    @Test fun nothingInstallsOrOpensWhileOff() {
        assertFalse(MausBotGates.canInstall(enabled = false))
        assertFalse(MausBotGates.canOpen(enabled = false, installed = true))
        assertFalse(MausBotGates.canOpen(enabled = true, installed = false))
        assertTrue(MausBotGates.canInstall(enabled = true))
        assertTrue(MausBotGates.canOpen(enabled = true, installed = true))
    }

    @Test fun turningTheSwitchOffStopsTheServer() {
        assertTrue(MausBotGates.stopOnToggle(enabled = false))
        assertFalse(MausBotGates.stopOnToggle(enabled = true))
    }

    @Test fun leavingTheScreenStopsTheServer_butAConfigurationChangeDoesNot() {
        assertTrue(MausBotGates.stopOnLeave(isChangingConfigurations = false))
        assertFalse(MausBotGates.stopOnLeave(isChangingConfigurations = true))
    }

    @Test fun theUnusedEnterpriseTreeIsNeverExtracted() {
        assertNull(MausBotArchive.relativePath("package/enterprise/LICENSE"))
        assertNull(MausBotArchive.relativePath("package/enterprise/server/x.js"))
        assertNull(MausBotArchive.relativePath("package/enterprise/"))
        assertTrue(MausBotArchive.relativePath("package/dist-server/enterprise/x.js") == "dist-server/enterprise/x.js")
    }

    @Test fun nodesLicenceTravelsWithTheBinary() {
        assertTrue(MausBotPins.NODE_LICENSE_ENTRY.startsWith(MausBotPins.NODE_ARCHIVE_ENTRY.removeSuffix("bin/node")))
        assertTrue(MausBotPins.NODE_LICENSE_ENTRY.endsWith("/LICENSE"))
    }
}
