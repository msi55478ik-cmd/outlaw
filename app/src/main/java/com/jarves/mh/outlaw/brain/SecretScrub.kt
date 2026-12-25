package com.jarves.mh.outlaw.brain

import com.jarves.mh.outlaw.connect.KeyDetector
import com.jarves.mh.outlaw.vault.VaultMask

/**
 * What goes into a Vécu case never keeps a secret: every key the app recognises ([KeyDetector]) and every generic
 * secret shape (Bearer/Basic tokens, JWTs, password=/token=/api_key= values, user:pass@ in URLs, long hex or base64
 * runs) becomes « ‹secret› ». Applied when a case is saved AND when one is read back, so an older file cannot leak.
 */
object SecretScrub {
    private val generic = listOf(
        Regex("(?i)\\b(bearer|basic|token)\\s+[A-Za-z0-9._~+/=-]{8,}"),
        Regex("\\beyJ[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]{6,}"),
        Regex("(?i)\\b([A-Za-z0-9_]*(?:pass(?:word|wd)?|secret|token|api[_-]?key|apikey|auth|cred(?:ential)?s?|private[_-]?key|mdp))\\b(\\s*[:=]\\s*|\\s+)[\"']?[^\\s\"',;]{4,}"),
        Regex("(?i)(\\b[a-z][a-z0-9+.-]*://)[^\\s/:@]+:[^\\s/@]+@"),
        Regex("\\b[A-Fa-f0-9]{32,}\\b"),
        Regex("(?<![A-Za-z0-9+/])[A-Za-z0-9+/_-]{40,}={0,2}"),
    )
    // Critic S3: a PEM block (header to footer, or to the end when cut), an env line whose NAME says key/secret/token/pass
    // (AWS_SECRET_ACCESS_KEY=…, MY_KEY=…), and webhook URLs (the path is the credential).
    private val pem = Regex("-----BEGIN [A-Z0-9 ]*-----.*?(?:-----END [A-Z0-9 ]*-----|$)", RegexOption.DOT_MATCHES_ALL)
    private val envName = Regex("\\b([A-Z][A-Z0-9_]*(?:KEY|SECRET|TOKEN|PASS|PASSWD|PWD)[A-Z0-9_]*)\\s*=\\s*[\"']?[^\\s\"',;]+")
    private val webhook = Regex("(?i)https?://(?:hooks\\.slack\\.com/(?:services|workflows)|discord(?:app)?\\.com/api/webhooks|[^\\s/]+(?:/[^\\s/]+)*/webhooks?)/[^\\s]+")

    fun scrub(text: String): String {
        var t = pem.replace(text, VaultMask.MASK)
        t = webhook.replace(t, VaultMask.MASK)
        t = envName.replace(t) { it.groupValues[1] + "=" + VaultMask.MASK }
        t = KeyDetector.redact(t)
        t = generic[0].replace(t) { it.groupValues[1] + " " + VaultMask.MASK }
        t = generic[1].replace(t, VaultMask.MASK)
        t = generic[2].replace(t) { it.groupValues[1] + it.groupValues[2] + VaultMask.MASK }
        t = generic[3].replace(t) { it.groupValues[1] + VaultMask.MASK + "@" }
        t = generic[4].replace(t, VaultMask.MASK)
        t = generic[5].replace(t, VaultMask.MASK)
        return t
    }
}
