package com.jarves.mh.outlaw.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * OUTLAW 0.2.0 lot K2 « Créer pour moi »: a server made with the person's OWN cloud token (Hetzner). Hard gates:
 * the monthly price is read and shown on a card BEFORE anything is created; nothing is created without the person's
 * « Oui » on that card; there is no default token; cancelling leaves no call behind. The HTTP side is an interface
 * ([CloudServerApi]) so tests never reach the network.
 */
data class ServerOffer(val type: String, val cores: Int, val memoryGb: Int, val diskGb: Int, val monthlyCents: Long, val currency: String, val location: String)

data class CreatedServer(val ip: String, val user: String = "root") {
    val target: RemoteTarget get() = RemoteTarget(user, ip)
}

interface CloudServerApi {
    /** The offer the app proposes (smallest type with ≥ 4 GB of memory), or null when the token is refused. */
    suspend fun offer(token: String): ServerOffer?
    /** Creates the server with [publicKey] as its only login. Called ONLY after the person said Oui to [offer]. */
    suspend fun create(token: String, offer: ServerOffer, publicKey: String): CreatedServer?
}

sealed interface CreateServerState {
    data object Idle : CreateServerState
    data object Pricing : CreateServerState
    data class Priced(val offer: ServerOffer) : CreateServerState
    data object Creating : CreateServerState
    data class Created(val server: CreatedServer) : CreateServerState
    data object TokenRefused : CreateServerState
    data object Failed : CreateServerState
}

class CreateServerFlow(private val api: CloudServerApi) {
    private val _state = MutableStateFlow<CreateServerState>(CreateServerState.Idle)
    val state: StateFlow<CreateServerState> = _state.asStateFlow()
    private var token: String? = null

    /** Step 1: reads the price with the person's token. Nothing is created here. */
    suspend fun price(token: String) {
        val t = token.trim()
        if (t.isEmpty()) return
        this.token = t
        _state.value = CreateServerState.Pricing
        val offer = runCatching { api.offer(t) }.getOrNull()
        _state.value = if (offer == null) CreateServerState.TokenRefused else CreateServerState.Priced(offer)
    }

    /** Step 2, the person's Oui on the price card: creates exactly the offer that was shown. */
    suspend fun confirm(publicKey: String): CreatedServer? {
        val shown = _state.value as? CreateServerState.Priced ?: return null
        val t = token ?: return null
        _state.value = CreateServerState.Creating
        val made = runCatching { api.create(t, shown.offer, publicKey) }.getOrNull()
        // Gauntlet R2 (code S4): the cloud token is not kept once the create has answered, made or failed.
        token = null
        _state.value = if (made == null) CreateServerState.Failed else CreateServerState.Created(made)
        return made
    }

    /** Non / Annuler: forgets the token, no call. */
    fun cancel() { token = null; _state.value = CreateServerState.Idle }
}

/** « 4,59 € / mois » in the person's locale. */
fun ServerOffer.monthlyLabel(locale: java.util.Locale = java.util.Locale.getDefault()): String {
    val f = java.text.NumberFormat.getCurrencyInstance(locale)
    runCatching { f.currency = java.util.Currency.getInstance(currency) }
    return f.format(monthlyCents / 100.0)
}

/** The real Hetzner Cloud API (https://api.hetzner.cloud/v1), over a small [Http] seam the tests replace. */
class HetznerApi(private val http: Http = Http.Default) : CloudServerApi {
    fun interface Http {
        /** Returns (status, body); [body] null = GET. */
        suspend fun call(method: String, url: String, token: String, body: String?): Pair<Int, String>

        companion object {
            val Default = Http { method, url, token, body ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    c.requestMethod = method; c.connectTimeout = 15_000; c.readTimeout = 60_000
                    c.setRequestProperty("Authorization", "Bearer $token")
                    if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
                    val code = c.responseCode
                    val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    code to text
                }
            }
        }
    }

    override suspend fun offer(token: String): ServerOffer? {
        val (code, body) = http.call("GET", "$BASE/server_types?per_page=50", token, null)
        if (code != 200) return null
        return cheapest(body, LOCATION)
    }

    override suspend fun create(token: String, offer: ServerOffer, publicKey: String): CreatedServer? {
        val keyName = "outlaw-" + publicKey.hashCode().toUInt().toString(16)
        val (kc, kb) = http.call("POST", "$BASE/ssh_keys", token, org.json.JSONObject().put("name", keyName).put("public_key", publicKey.trim()).toString())
        val keyId = if (kc in 200..299) org.json.JSONObject(kb).getJSONObject("ssh_key").getLong("id") else return null
        val req = org.json.JSONObject().put("name", "outlaw-" + (System.currentTimeMillis() / 1000)).put("server_type", offer.type)
            .put("image", "ubuntu-24.04").put("location", offer.location).put("ssh_keys", org.json.JSONArray().put(keyId))
        val (sc, sb) = http.call("POST", "$BASE/servers", token, req.toString())
        if (sc !in 200..299) return null
        val ip = org.json.JSONObject(sb).getJSONObject("server").getJSONObject("public_net").getJSONObject("ipv4").getString("ip")
        return CreatedServer(ip)
    }

    companion object {
        const val BASE = "https://api.hetzner.cloud/v1"
        const val LOCATION = "nbg1"

        /** The smallest shared type with ≥ 4 GB in [location], by its gross monthly price there. */
        fun cheapest(json: String, location: String): ServerOffer? {
            val types = runCatching { org.json.JSONObject(json).getJSONArray("server_types") }.getOrNull() ?: return null
            var best: ServerOffer? = null
            for (i in 0 until types.length()) {
                val t = types.getJSONObject(i)
                if (t.optBoolean("deprecated", false) || t.optString("architecture", "x86") != "x86") continue
                val mem = t.optDouble("memory", 0.0)
                if (mem < 4.0) continue
                val prices = t.optJSONArray("prices") ?: continue
                for (j in 0 until prices.length()) {
                    val p = prices.getJSONObject(j)
                    if (p.optString("location") != location) continue
                    val gross = p.getJSONObject("price_monthly").optString("gross").toDoubleOrNull() ?: continue
                    val cents = Math.round(gross * 100)
                    if (best == null || cents < best.monthlyCents) best = ServerOffer(t.getString("name"), t.optInt("cores"), mem.toInt(), t.optInt("disk"), cents, "EUR", location)
                }
            }
            return best
        }
    }
}
