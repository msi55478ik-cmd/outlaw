package com.jarves.mh.outlaw.vault

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * OUTLAW 0.2.0 lot L1 + E2 « Carte » — TEST MODE ONLY (Guest: no real money, no real card). The Coffre takes one card,
 * and only a published test number (Stripe's list, Luhn-checked); any other number is refused with « Mode test ».
 * An agent's purchase is a card in its chat (exact amount, « •••• 4242 »); only the person's « Payer » records it, after
 * the per-purchase cap and the agent's monthly budget allow it. Nothing here talks to any payment service: a test
 * purchase is a receipt in the agent's Activité, nothing more.
 */
object TestCards {
    /** Stripe's published test numbers (docs.stripe.com/testing). Nothing else is ever accepted. */
    val NUMBERS: Map<String, String> = mapOf(
        "4242424242424242" to "Visa", "4000056655665556" to "Visa", "4000002500003155" to "Visa",
        "4000000000000002" to "Visa", "4000000000009995" to "Visa",
        "5555555555554444" to "Mastercard", "2223003122003222" to "Mastercard", "5200828282828210" to "Mastercard", "5105105105105100" to "Mastercard",
        "378282246310005" to "American Express", "371449635398431" to "American Express",
        "6011111111111117" to "Discover", "3056930009020004" to "Diners Club", "36227206271667" to "Diners Club",
        "3566002020360505" to "JCB", "6200000000000005" to "UnionPay",
    )

    sealed interface Check {
        data class Ok(val brand: String, val last4: String) : Check
        /** Not a card number at all (wrong length or Luhn). */
        data object Invalid : Check
        /** A plausible card number that is not a test number: refused, never stored. */
        data object NotTest : Check
    }

    fun digits(text: String): String = text.filter { it.isDigit() }

    fun luhn(d: String): Boolean {
        if (d.length !in 12..19) return false
        var sum = 0
        d.reversed().forEachIndexed { i, ch -> var n = ch - '0'; if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9 }; sum += n }
        return sum % 10 == 0
    }

    fun check(text: String): Check {
        val d = digits(text)
        if (text.any { !it.isDigit() && it != ' ' && it != '-' }) return Check.Invalid
        if (!luhn(d)) return Check.Invalid
        val brand = NUMBERS[d] ?: return Check.NotTest
        return Check.Ok(brand, d.takeLast(4))
    }
}

data class TestCardInfo(val brand: String, val last4: String)

data class PayRequest(val agentId: String, val title: String, val merchant: String, val amountCents: Long, val currency: String = "EUR")

data class Receipt(val agentId: String, val title: String, val merchant: String, val amountCents: Long, val currency: String, val at: Long)

sealed interface PayOutcome {
    data class Paid(val receipt: Receipt, val card: TestCardInfo) : PayOutcome
    data object NoCard : PayOutcome
    data class OverCap(val capCents: Long) : PayOutcome
    data class OverBudget(val budgetCents: Long, val spentCents: Long) : PayOutcome
    /** 0.2.0 AE2: the month's ceiling for all agents together (Réglages › Dépenses du mois). */
    data class OverMonth(val capCents: Long, val spentCents: Long) : PayOutcome
}

/**
 * The card (its number in the [vault]), the caps and the receipts ([file], small JSON). [pay] is the only way a
 * receipt is written, and only the purchase card's « Payer » calls it.
 */
class TestPayments(private val vaultOf: () -> SecretVault, private val file: File, private val clock: () -> Long = System::currentTimeMillis, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private val lock = Any()
    private val vault: SecretVault by lazy(vaultOf)

    constructor(vault: SecretVault, file: File, clock: () -> Long = System::currentTimeMillis) : this({ vault }, file, clock)

    private fun load(): JSONObject = runCatching { if (file.isFile) JSONObject(file.readText()) else JSONObject() }.getOrDefault(JSONObject())
    private fun save(o: JSONObject) = runCatching {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp"); tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    fun card(): TestCardInfo? = synchronized(lock) {
        val o = load().optJSONObject("card") ?: return null
        if (!vault.exists(SecretHandle.of(NS, SLOT))) return null
        TestCardInfo(o.optString("brand"), o.optString("last4"))
    }

    /** Stores a test card; anything that is not a test number is refused and nothing is stored. */
    fun addCard(number: String): TestCards.Check = synchronized(lock) {
        val c = TestCards.check(number)
        if (c is TestCards.Check.Ok) {
            vault.store(NS, SLOT, "Carte de test", TestCards.digits(number).toCharArray(), "test")
            save(load().put("card", JSONObject().put("brand", c.brand).put("last4", c.last4)))
        }
        c
    }

    fun removeCard() = synchronized(lock) { vault.remove(SecretHandle.of(NS, SLOT)); save(load().apply { remove("card") }) }

    /** The per-purchase cap (cents; 0 = none). */
    var capCents: Long
        get() = synchronized(lock) { load().optLong("cap", DEFAULT_CAP) }
        set(v) { synchronized(lock) { save(load().put("cap", v.coerceAtLeast(0))) } }

    /** 0.2.0 AE1: the month's ceiling for all agents together (cents; 0 = « Aucun »). */
    var monthCapCents: Long
        get() = synchronized(lock) { load().optLong("monthCap", 0L) }
        set(v) { synchronized(lock) { save(load().put("monthCap", v.coerceAtLeast(0))) } }

    /** 0.2.0 AE1: this month's test purchases, per agent id (the « Dépenses du mois » chart). */
    fun spentThisMonthByAgent(): Map<String, Long> {
        val now = Instant.ofEpochMilli(clock()).atZone(zone())
        return receipts().filter { Instant.ofEpochMilli(it.at).atZone(zone()).let { d -> d.year == now.year && d.month == now.month } }
            .groupBy { it.agentId }.mapValues { (_, l) -> l.sumOf { it.amountCents } }
    }

    /** Each agent's monthly budget (cents; 0 = none). */
    fun budgetCents(agentId: String): Long = synchronized(lock) { load().optJSONObject("budgets")?.optLong(agentId, 0L) ?: 0L }
    fun setBudget(agentId: String, cents: Long) = synchronized(lock) {
        val o = load(); val b = o.optJSONObject("budgets") ?: JSONObject()
        save(o.put("budgets", b.put(agentId, cents.coerceAtLeast(0))))
    }

    fun receipts(agentId: String? = null): List<Receipt> = synchronized(lock) {
        val a = load().optJSONArray("receipts") ?: JSONArray()
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Receipt(it.optString("agent"), it.optString("title"), it.optString("merchant"), it.optLong("amount"), it.optString("currency", "EUR"), it.optLong("at"))
        }.filter { agentId == null || it.agentId == agentId }.sortedByDescending { it.at }
    }

    fun spentThisMonth(agentId: String): Long {
        val now = Instant.ofEpochMilli(clock()).atZone(zone())
        return receipts(agentId).filter { Instant.ofEpochMilli(it.at).atZone(zone()).let { d -> d.year == now.year && d.month == now.month } }.sumOf { it.amountCents }
    }

    /** What « Payer » would do now, without writing anything. */
    fun decide(req: PayRequest): PayOutcome? {
        if (card() == null) return PayOutcome.NoCard
        val cap = capCents
        if (cap > 0 && req.amountCents > cap) return PayOutcome.OverCap(cap)
        val budget = budgetCents(req.agentId)
        val spent = spentThisMonth(req.agentId)
        if (budget > 0 && spent + req.amountCents > budget) return PayOutcome.OverBudget(budget, spent)
        val month = monthCapCents
        val all = spentThisMonthByAgent().values.sum()
        if (month > 0 && all + req.amountCents > month) return PayOutcome.OverMonth(month, all)
        return null
    }

    /** The person's « Payer »: a test receipt, once the cap and the budget allow it. No network, no real charge. */
    fun pay(req: PayRequest): PayOutcome = synchronized(lock) {
        decide(req)?.let { return it }
        val card = card() ?: return PayOutcome.NoCard
        val r = Receipt(req.agentId, req.title.take(140), req.merchant.take(80), req.amountCents, req.currency, clock())
        val o = load(); val a = o.optJSONArray("receipts") ?: JSONArray()
        a.put(JSONObject().put("agent", r.agentId).put("title", r.title).put("merchant", r.merchant).put("amount", r.amountCents).put("currency", r.currency).put("at", r.at))
        while (a.length() > MAX_RECEIPTS) a.remove(0)
        save(o.put("receipts", a))
        PayOutcome.Paid(r, card)
    }

    companion object {
        const val NS = "payment"
        const val SLOT = "test-card"
        const val DEFAULT_CAP = 5_000L
        const val MAX_RECEIPTS = 500

        @Volatile private var app: TestPayments? = null
        fun forApp(context: android.content.Context): TestPayments = app ?: synchronized(this) {
            app ?: TestPayments({ KeystoreSecretVault.forApp(context.applicationContext) }, File(context.applicationContext.filesDir, "outlaw/test-payments.json")).also { app = it }
        }

        /** « 37.90 » / « 37,90 » / 37.9 → 3790 cents; null for anything else (never a negative or a huge amount). */
        fun parseAmount(text: String?): Long? {
            val raw = text?.trim() ?: return null
            if (raw.contains('-')) return null
            val t = raw.replace(',', '.').replace(Regex("[^0-9.]"), "")
            val v = t.toBigDecimalOrNull() ?: return null
            if (v.signum() <= 0 || v > java.math.BigDecimal(100_000)) return null
            return v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
        }

        /** « 50 € » (no cents: chips and caps are whole amounts). */
        fun formatWhole(cents: Long, currency: String = "EUR", locale: java.util.Locale = java.util.Locale.getDefault()): String {
            val f = java.text.NumberFormat.getCurrencyInstance(locale)
            runCatching { f.currency = java.util.Currency.getInstance(currency) }
            f.maximumFractionDigits = 0; f.minimumFractionDigits = 0
            return f.format(cents / 100.0)
        }

        fun format(cents: Long, currency: String = "EUR", locale: java.util.Locale = java.util.Locale.getDefault()): String {
            val f = java.text.NumberFormat.getCurrencyInstance(locale)
            runCatching { f.currency = java.util.Currency.getInstance(currency) }
            return f.format(cents / 100.0)
        }
    }
}
