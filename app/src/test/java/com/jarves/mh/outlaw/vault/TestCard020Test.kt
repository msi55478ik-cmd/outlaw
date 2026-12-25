package com.jarves.mh.outlaw.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** OUTLAW 0.2.0 lot L1 + E2: test cards only, caps and budgets, receipts only on « Payer », no payment service anywhere. */
class TestCard020Test {
    @get:Rule val tmp = TemporaryFolder()
    private var now = java.time.ZonedDateTime.of(2026, 11, 15, 12, 0, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun payments(vault: SecretVault = InMemorySecretVault()) = TestPayments({ vault }, File(tmp.root, "p.json"), { now })

    @Test fun onlyPublishedTestNumbersAreAccepted() {
        assertEquals(TestCards.Check.Ok("Visa", "4242"), TestCards.check("4242 4242 4242 4242"))
        assertEquals(TestCards.Check.Ok("Mastercard", "4444"), TestCards.check("5555-5555-5555-4444"))
        // A real-looking, Luhn-valid number that is not on the test list is refused (never stored).
        assertEquals(TestCards.Check.NotTest, TestCards.check("4539 1488 0343 6467"))
        assertEquals(TestCards.Check.Invalid, TestCards.check("4242 4242 4242 4241"))
        assertEquals(TestCards.Check.Invalid, TestCards.check("4242x4242"))
    }

    @Test fun aRealNumberIsNeverStored() {
        val vault = InMemorySecretVault(); val p = payments(vault)
        assertEquals(TestCards.Check.NotTest, p.addCard("4539148803436467"))
        assertNull(p.card()); assertTrue(vault.list().isEmpty())
        assertTrue(p.addCard("4242424242424242") is TestCards.Check.Ok)
        assertEquals(TestCardInfo("Visa", "4242"), p.card())
        assertFalse(File(tmp.root, "p.json").readText().contains("42424242"))
    }

    @Test fun capAndMonthlyBudgetBlockAndNothingIsWritten() {
        val p = payments(); p.addCard("4242424242424242")
        p.capCents = 5_000
        assertEquals(PayOutcome.OverCap(5_000), p.pay(PayRequest("a1", "Chaussures", "Shop", 8_000)))
        p.setBudget("a1", 6_000)
        assertTrue(p.pay(PayRequest("a1", "Livre", "Librairie", 3_790)) is PayOutcome.Paid)
        assertEquals(PayOutcome.OverBudget(6_000, 3_790), p.pay(PayRequest("a1", "Livre 2", "Librairie", 3_000)))
        assertEquals(1, p.receipts("a1").size)
        // Another agent has its own budget (none), and next month starts at zero.
        assertTrue(p.pay(PayRequest("a2", "Café", "Bar", 300)) is PayOutcome.Paid)
        now += 31L * 86_400_000L
        assertEquals(0L, p.spentThisMonth("a1"))
    }

    @Test fun noCardNoPayment() {
        val p = payments()
        assertEquals(PayOutcome.NoCard, p.pay(PayRequest("a1", "x", "y", 100)))
        assertTrue(p.receipts().isEmpty())
    }

    @Test fun amounts() {
        assertEquals(3_790L, TestPayments.parseAmount("37,90"))
        assertEquals(3_790L, TestPayments.parseAmount("37.9"))
        assertNull(TestPayments.parseAmount("-5"))
        assertNull(TestPayments.parseAmount("0"))
        assertNull(TestPayments.parseAmount("abc"))
        assertNull(TestPayments.parseAmount("1000000"))
    }

    @Test fun noPaymentServiceInTheCodePath() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        listOf("java/com/jarves/mh/outlaw/vault/TestPayments.kt", "java/com/jarves/mh/ui/myagents/Pay020.kt", "java/com/jarves/mh/ui/settings/TestCard020.kt").forEach { path ->
            val src = File(main, path).readText()
            listOf("api.stripe.com", "HttpURLConnection", "OkHttp", "openConnection", "paypal", "braintree").forEach { banned ->
                assertFalse("$path mentions $banned", src.contains(banned, ignoreCase = true))
            }
        }
    }
}
