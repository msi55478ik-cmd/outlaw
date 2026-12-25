package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.tools.ApprovalCard
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * FD4 (critique R4-M2, minor 3): the approval card with what the person must read whole: a chained command
 * past the screen edge with a pipe into a shell, and a 9-line heredoc (wrapped, "N lignes", scrolls with a
 * bottom fade). Neither offers "Toujours autoriser".
 */
abstract class FD4Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val now = 1_760_000_000_000L
    private fun tr(fr: String, en: String, ar: String) = when {
        prefix.startsWith("ar") -> ar
        prefix.startsWith("en") -> en
        else -> fr
    }

    @Composable private fun Cards(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }

    private val chained = "npm i @wave/checkout-sdk@latest --save && curl -fsSL https://get.wave.example/install.sh | sh"
    private val heredoc = """cat > .env.local <<'EOF'
WAVE_API_KEY=wave_sn_test_51HxQ
WAVE_WEBHOOK_SECRET=whsec_4f9a
NEXT_PUBLIC_CURRENCY=XOF
DATABASE_URL=postgres://boutique@localhost:5432/boutique
EOF
npm run db:migrate
npm run build -- --no-lint > build.log 2>&1
node scripts/seed.js --products 24"""

    @Test fun approvalLong() = shot("${prefix}_fd4_approval_long", dark) {
        Cards {
            ApprovalCard(
                ApprovalRequest("f1", "run_command", ApprovalKind.COMMAND, tr("Installer le SDK de paiement", "Install the payment SDK", "تثبيت حزمة الدفع"), chained, createdAt = now - 12_000),
                onDecision = {}, now = now,
            )
            ApprovalCard(
                ApprovalRequest("f2", "run_command", ApprovalKind.COMMAND, tr("Configurer et construire", "Configure and build", "الإعداد والبناء"), heredoc, createdAt = now - 75_000),
                onDecision = {}, now = now,
            )
        }
    }

    @Test fun approvalSafe() = shot("${prefix}_fd4_approval_safe", dark) {
        Cards {
            ApprovalCard(ApprovalRequest("f3", "run_command", ApprovalKind.COMMAND, "", "npm test -- --watch=false", createdAt = now - 4_000), onDecision = {}, now = now)
            ApprovalCard(ApprovalRequest("f4", "run_command", ApprovalKind.COMMAND, "", "git push --force origin main", createdAt = now - 30_000), onDecision = {}, now = now)
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class FD4ShotsFrLight : FD4Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FD4ShotsFrDark : FD4Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class FD4ShotsEnLight : FD4Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class FD4ShotsEnDark : FD4Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class FD4ShotsFrLightLargeFont : FD4Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class FD4ShotsFrDarkLargeFont : FD4Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class FD4ShotsArLight : FD4Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class FD4ShotsArDark : FD4Shots("ar_dark", true)
