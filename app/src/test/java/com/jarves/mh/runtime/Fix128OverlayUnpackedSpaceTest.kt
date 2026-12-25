package com.jarves.mh.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs

/**
 * FIX128 (RV-ARCHH SHOULD-2): the G9 storage check counts what every runtime bundle unpacks, stack overlays included
 * (Claude Code, Python, Android, DeepSeek Harness), not only their download. RUNS the real installer's private
 * requireSpaceFor(bundle) (the call every overlay install makes first) on each real bundle, with free space set to the
 * download plus twice the margin: a phone that can hold the download but not the unpacked tree is refused before a byte
 * is written. Red on c0cf1dec: the overlays stated no unpacked size and passed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class Fix128OverlayUnpackedSpaceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun freeSpace(bytes: Long) {
        ShadowStatFs.reset()
        val blocks = (bytes / 4096).toInt()
        ShadowStatFs.registerStats(context.filesDir, blocks + 1_000_000, blocks, blocks)
    }

    private fun bundles(): List<Any> = RuntimeInstaller::class.java.declaredFields
        .filter { it.type.simpleName == "RuntimeBundle" }
        .map { f -> f.isAccessible = true; f.get(null)!! }

    private fun Any.long(getter: String) = javaClass.getDeclaredMethod(getter).also { it.isAccessible = true }.invoke(this) as Long
    private fun Any.label() = javaClass.getDeclaredMethod("getLabel").also { it.isAccessible = true }.invoke(this) as String

    @Test
    fun everyBundleIsRefusedWhenOnlyItsDownloadFits() {
        val all = bundles()
        assertTrue("the installer's bundles are found: ${all.size}", all.size >= 6)
        val installer = RuntimeInstaller(context)
        val requireSpaceFor = RuntimeInstaller::class.java.declaredMethods.single {
            it.name == "requireSpaceFor" && it.parameterTypes.singleOrNull()?.simpleName == "RuntimeBundle"
        }.also { it.isAccessible = true }
        for (bundle in all) {
            freeSpace(bundle.long("getCompressedBytes") + 2 * DiskSpace.MARGIN_BYTES)
            try {
                requireSpaceFor.invoke(installer, bundle)
                fail("${bundle.label()}: refused when its unpacked tree cannot fit")
            } catch (e: InvocationTargetException) {
                assertTrue("${bundle.label()}: ${e.targetException}", e.targetException is InstallNoSpace)
            }
        }
    }
}
