package com.jarves.mh.ui.myagents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentLogin
import com.jarves.mh.outlaw.vault.LoginBridge
import com.jarves.mh.outlaw.vault.SiteLoginStore
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.agents.MascotMood
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.launch

/** 0.2.0 U2: the person's saved logins (null outside the app: the card then offers typing only). */
val LocalSiteLogins = staticCompositionLocalOf<(() -> SiteLoginStore)?> { null }

/** 0.2.0 U5: a one-time code for a site found in the connected mail (null = no mail connected). */
val LocalOtpLookup = staticCompositionLocalOf<(suspend (String) -> String?)?> { null }

/** 0.2.0 U1: where the sheet's values go (the agent's open page by default; tests put a fake here). */
val LocalLoginFill = staticCompositionLocalOf<(suspend (String, String, CharArray) -> Boolean)?> { null }

const val LOGIN_CARD_TAG = "v020-login-card"
const val LOGIN_USER_TAG = "v020-login-user"
const val LOGIN_PASSWORD_TAG = "v020-login-password"
const val LOGIN_SUBMIT_TAG = "v020-login-submit"
const val LOGIN_SAVED_TAG = "v020-login-saved"
const val LOGIN_SAVE_ASK_TAG = "v020-login-save-ask"
const val LOGIN_OTP_TAG = "v020-login-otp"

/**
 * 0.2.0 U1/U2/U5: « Se connecter à github.com ». The person types in a native sheet; the values go straight to the page
 * (never to the agent, never to the chat). A saved login is offered as a row the person taps — a confirmation every time.
 * After a typed sign-in: « Enregistrer dans le Coffre ? ». A code found in the mail is shown (copy), never typed alone.
 * The agent hears « Je me suis connecté à … » only.
 */
@Composable
fun AgentLoginCard(login: AgentLogin, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    val agent = LocalChatAgent.current
    val logins = LocalSiteLogins.current
    val otpLookup = LocalOtpLookup.current
    val fill = LocalLoginFill.current ?: LoginBridge.fill
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val saved = remember(login.site, logins) { runCatching { logins?.invoke()?.find(login.site) }.getOrNull() }
    var sheet by rememberSaveable(login.key) { mutableStateOf(false) }
    var state by rememberSaveable(login.key) { mutableStateOf(0) } // 0 ask, 1 signed in (typed), 2 signed in (saved/done), 3 failed
    var otp by remember { mutableStateOf<String?>(null) }
    var user by rememberSaveable(login.key) { mutableStateOf(saved?.user.orEmpty()) }
    // The password lives only in this sheet's memory (never saved state, never the chat).
    var password by remember { mutableStateOf("") }
    LaunchedEffect(login.site, otpLookup) { otp = runCatching { otpLookup?.invoke(login.site) }.getOrNull() }

    fun done(typed: Boolean) {
        state = if (typed) 1 else 2
        handler?.onAnswer?.invoke(com.jarves.mh.ui.myagents.LoginWords.signedIn(login.site))
    }
    fun submit(u: String, pw: CharArray, typed: Boolean) {
        val f = fill ?: run { state = 3; pw.fill('\u0000'); return }
        scope.launch {
            val ok = runCatching { f(login.site, u, pw) }.getOrDefault(false)
            if (ok) done(typed) else state = 3
        }
    }

    CardShell(modifier, LOGIN_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardHead(agent, if (state == 1 || state == 2) MascotMood.DONE else MascotMood.NEEDS_YOU, OutlawIcons.Shield, IosTileColors.indigo(c.isDark))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.v020_login_title, login.site), style = IosType.headline, color = c.textPrimary, modifier = Modifier.weight(1f))
        }
        if (login.why.isNotBlank()) Text(login.why, style = IosType.callout.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary)
        Text(stringResource(R.string.v020_login_private), style = IosType.footnote, color = c.textSecondary)
        otp?.let { code ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag(LOGIN_OTP_TAG)) {
                Text(stringResource(R.string.v020_login_otp, code), style = IosType.callout, color = c.textPrimary, modifier = Modifier.weight(1f))
                TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text(stringResource(R.string.v020_login_copy), color = c.accent) }
            }
        }
        when (state) {
            0, 3 -> {
                if (state == 3) Text(stringResource(R.string.v020_login_failed), style = IosType.footnote, color = c.danger)
                if (saved != null) CardCapsule(stringResource(R.string.v020_login_use_saved, saved.user), filled = true, modifier = Modifier.fillMaxWidth().testTag(LOGIN_SAVED_TAG)) {
                    // A confirmation every time: this tap is the person's yes for this one use.
                    val pw = runCatching { logins?.invoke()?.password(login.site) }.getOrNull()
                    if (pw != null) submit(saved.user, pw, typed = false) else state = 3
                }
                CardCapsule(stringResource(R.string.v020_login_open), filled = saved == null, modifier = Modifier.fillMaxWidth()) { sheet = true }
            }
            1 -> {
                Text(stringResource(R.string.v020_login_done, login.site), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
                if (logins != null && password.isNotEmpty()) Row(Modifier.fillMaxWidth().testTag(LOGIN_SAVE_ASK_TAG), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.v020_login_save_q), style = IosType.callout, color = c.textPrimary, modifier = Modifier.weight(1f))
                    TextButton(onClick = { password = ""; state = 2 }) { Text(stringResource(R.string.v020_login_no), color = c.textSecondary) }
                    TextButton(onClick = {
                        val pw = password.toCharArray(); password = ""
                        runCatching { logins.invoke().save(login.site, user, pw) }
                        pw.fill('\u0000'); state = 2
                    }) { Text(stringResource(R.string.v020_login_yes), color = c.accent) }
                }
            }
            else -> Text(stringResource(R.string.v020_login_done, login.site), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
        }
    }
    if (sheet) com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { sheet = false }) {
        LoginSheetContent(login.site, user, { user = it }, password, { password = it }) {
            sheet = false; submit(user.trim(), password.toCharArray(), typed = true)
        }
    }
}

/** The native sign-in form (drawable alone for tests): user name, masked password, « Se connecter ». */
@Composable
fun LoginSheetContent(site: String, user: String, onUser: (String) -> Unit, password: String, onPassword: (String) -> Unit, onSubmit: () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.v020_login_title, site), style = IosType.title3, color = c.textPrimary)
        OutlinedTextField(
            value = user, onValueChange = { onUser(it.take(200)) }, singleLine = true,
            label = { Text(stringResource(R.string.v020_login_user)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().testTag(LOGIN_USER_TAG),
        )
        OutlinedTextField(
            value = password, onValueChange = { onPassword(it.take(200)) }, singleLine = true,
            label = { Text(stringResource(R.string.v020_login_password)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().testTag(LOGIN_PASSWORD_TAG),
        )
        val ready = user.isNotBlank() && password.isNotEmpty()
        CardCapsule(stringResource(R.string.v020_login_submit), filled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(LOGIN_SUBMIT_TAG)) {
            if (ready) onSubmit()
        }
    }
}

/** What the agent hears after a sign-in: the site, never a user name or a password. */
object LoginWords {
    fun signedIn(site: String): String = "Je me suis connecté à $site. Tu peux continuer."
}

/** 0.2.0 U5: the newest mails of the connected mailbox (last 10), read only, for a code about [site]. */
object OtpLookup {
    suspend fun recent(context: android.content.Context, site: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val env = com.jarves.mh.outlaw.connect.ConnectorEnv.forApp(context)
            val account = env.mailAccount(null) ?: return@runCatching null
            env.mail.list(account, unreadOnly = false, max = 10).asReversed()
                .filter { com.jarves.mh.outlaw.vault.OtpFinder.isFor(site, it.from, it.subject) }
                .firstNotNullOfOrNull { m ->
                    com.jarves.mh.outlaw.vault.OtpFinder.find(m.subject) ?: env.mail.read(account, m.uid)?.body?.let { com.jarves.mh.outlaw.vault.OtpFinder.find(it.take(4_000)) }
                }
        }.getOrNull()
    }
}
