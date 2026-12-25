package com.jarves.mh.outlaw.godot

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.android.apksig.KeyConfig
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Signs the APK Godot exports UNSIGNED (measured 2026-10-26: with `package/signed=false` Godot needs no Java and no
 * Android SDK, and the APK comes out zip-aligned). Signing happens in the app, so the phone's Linux needs neither.
 */
interface GameApkSigner {
    /** Signs [unsigned] into [out] (v2 + v3); returns the signer certificate's SHA-256. */
    suspend fun sign(unsigned: File, out: File): Result<String>
}

/** apksig (Apache-2.0, Google's own signer) with a key from [key]. */
class ApksigGameSigner(private val key: () -> Pair<PrivateKey, X509Certificate>) : GameApkSigner {
    override suspend fun sign(unsigned: File, out: File): Result<String> = withContext(Dispatchers.IO) {
        val tmp = File(out.path + ".part")
        runCatching {
            val (pk, cert) = key()
            val cfg = ApkSigner.SignerConfig.Builder("outlaw", KeyConfig.Jca(pk), listOf(cert)).build()
            tmp.delete()
            ApkSigner.Builder(listOf(cfg))
                .setInputApk(unsigned)
                .setOutputApk(tmp)
                .setMinSdkVersion(MIN_SDK)
                .setV1SigningEnabled(false)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .build()
                .sign()
            val v = ApkVerifier.Builder(tmp).setMinCheckedPlatformVersion(MIN_SDK).build().verify()
            if (!v.isVerified) { tmp.delete(); error("verify") }
            // One atomic step (R2 NIT): the old APK stays whole until the new one replaces it.
            java.nio.file.Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
        }.onFailure { tmp.delete() }
    }

    companion object {
        /** Godot 4.7's Android template (aapt2: minSdkVersion 24). */
        const val MIN_SDK = 24
    }
}

/**
 * The games' signing key: RSA 2048 in the Android Keystore (it never leaves it), self-signed, made once per install.
 * Same key for every game, so an updated game installs over the previous one. Non vérifié sur téléphone.
 */
object AndroidKeystoreGameKey {
    private const val ALIAS = "outlaw_games_v1"

    fun get(): Pair<PrivateKey, X509Certificate> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val g = KeyPairGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            g.initialize(
                android.security.keystore.KeyGenParameterSpec.Builder(ALIAS, android.security.keystore.KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(android.security.keystore.KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(javax.security.auth.x500.X500Principal("CN=Outlaw Games, O=Outlaw"))
                    .setCertificateNotAfter(java.util.Date(System.currentTimeMillis() + 30L * 365 * 24 * 3_600_000L))
                    .build(),
            )
            g.generateKeyPair()
        }
        val pk = ks.getKey(ALIAS, null) as PrivateKey
        val cert = ks.getCertificate(ALIAS) as X509Certificate
        return pk to cert
    }
}
