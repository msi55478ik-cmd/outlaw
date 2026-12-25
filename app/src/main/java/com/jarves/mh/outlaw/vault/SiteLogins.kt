package com.jarves.mh.outlaw.vault

import org.json.JSONObject

/**
 * OUTLAW 0.2.0 lot U: signing in to a site WITHOUT the agent ever seeing the password.
 *
 * - The agent writes an ```outlaw-login``` block; the person types in a native sheet (or picks a saved login — a
 *   confirmation every time); [LoginBridge] hands the values straight to the browser page. The tool output, the chat and
 *   the transcript only ever get « connecté » or « pas connecté ».
 * - [SiteLoginStore]: logins in the Coffre (namespace « logins », one slot per site, the user name as the label).
 * - [OtpFinder]: a one-time code in a recent mail, SHOWN on the card (copy), never typed or sent by itself.
 */
data class SiteLogin(val site: String, val user: String)

class SiteLoginStore(private val vault: SecretVault) {
    fun all(): List<SiteLogin> = vault.list().filter { it.handle.namespace == NAMESPACE }.map { SiteLogin(it.handle.slot, it.label) }.sortedBy { it.site }

    fun find(site: String): SiteLogin? = all().firstOrNull { it.site == siteOf(site) }

    /** Stores the password (the array is wiped by the caller); the user name is the entry's label. */
    fun save(site: String, user: String, password: CharArray): SiteLogin {
        val s = siteOf(site)
        vault.store(NAMESPACE, s, user.trim(), password, service = s)
        return SiteLogin(s, user.trim())
    }

    /** The saved password — only for [LoginBridge] after the person's tap; the caller wipes it. */
    fun password(site: String): CharArray? = vault.list().firstOrNull { it.handle.namespace == NAMESPACE && it.handle.slot == siteOf(site) }?.let { vault.resolve(it.handle) }

    fun remove(site: String) { vault.list().filter { it.handle.namespace == NAMESPACE && it.handle.slot == siteOf(site) }.forEach { vault.remove(it.handle) } }

    companion object {
        const val NAMESPACE = "logins"

        /** « https://www.GitHub.com/login » → « github.com » (host without www., lower case). */
        fun siteOf(raw: String): String {
            val t = raw.trim().lowercase()
            val host = runCatching { java.net.URI(if ("://" in t) t else "https://$t").host }.getOrNull() ?: t
            return host.removePrefix("www.").trim('/').take(120)
        }
    }
}

/** The page side: fills the sign-in form of the page open in the agent's browser (set by the app's dev tools). */
object LoginBridge {
    /** (site, user, password) → whether a form was found and submitted. Null when no browser page is open. */
    @Volatile var fill: (suspend (String, String, CharArray) -> Boolean)? = null

    /**
     * 0.2.0 gauntlet R1 (code MUST 1): a saved password goes only to its own site — the open page must be https and its
     * host the saved site or one of its subdomains (github.com, www.github.com, gist.github.com — never evil.com nor
     * github.com.evil.com nor a local server).
     */
    fun siteMatches(url: String?, site: String): Boolean {
        val s = SiteLoginStore.siteOf(site).ifEmpty { return false }
        val uri = runCatching { java.net.URI(url ?: return false) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        return host == s || host.endsWith(".$s")
    }

    /**
     * The script that fills the visible password field and the text / e-mail field before it, fires the page's input
     * events and submits. The values are JSON-quoted (no injection); the script is never logged nor shown. It checks the
     * page's own host first (the page may have moved since the app's check) and fills nothing elsewhere.
     */
    fun fillScript(site: String, user: String, password: CharArray): String {
        val h = JSONObject.quote(SiteLoginStore.siteOf(site))
        val u = JSONObject.quote(user)
        val p = JSONObject.quote(String(password))
        return "(function(){var h=$h,o=location.hostname.toLowerCase();" +
            "if(location.protocol!=='https:'||!h||!(o===h||o.slice(-h.length-1)==='.'+h))return 'wrong-site';" +
            "var vis=function(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0};" +
            "var pw=[].slice.call(document.querySelectorAll('input[type=password]')).filter(vis)[0];if(!pw)return 'no-form';" +
            "var ins=[].slice.call(document.querySelectorAll('input')).filter(vis);var i=ins.indexOf(pw);var us=null;" +
            "for(var k=i-1;k>=0;k--){var t=(ins[k].type||'text').toLowerCase();if(t==='text'||t==='email'||t==='tel'){us=ins[k];break}}" +
            "var set=function(e,v){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');d.set.call(e,v);" +
            "e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}))};" +
            "if(us)set(us,$u);set(pw,$p);var f=pw.form;" +
            "if(f){if(f.requestSubmit)f.requestSubmit();else f.submit()}else{var b=document.querySelector('button[type=submit],input[type=submit]');if(b)b.click()}" +
            "return 'ok'})()"
    }
}

/** 0.2.0 U5: a one-time code in a mail (4 to 8 digits next to « code », « vérification », « OTP »…). */
object OtpFinder {
    private val NEAR = Regex("(?i)(code|v[ée]rification|verification|otp|one[- ]time|usage unique|confirm|connexion|sign[- ]?in|login|passcode)")
    private val DIGITS = Regex("(?<![\\d-])(\\d{4,8})(?![\\d-])")

    /** The code in [text] when a code word is near it, else null. Dates / years alone never count. */
    fun find(text: String): String? {
        if (!NEAR.containsMatchIn(text)) return null
        return DIGITS.findAll(text).map { it.groupValues[1] }.firstOrNull { d ->
            !(d.length == 4 && d.toInt() in 1900..2100)
        }
    }

    /** Whether a mail is about [site] (its name in the sender or the subject). */
    fun isFor(site: String, from: String, subject: String): Boolean {
        val name = SiteLoginStore.siteOf(site).substringBeforeLast('.').substringAfterLast('.')
        return name.length >= 3 && (from.contains(name, true) || subject.contains(name, true))
    }
}
