package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.codec.AnthropicCodec
import com.jarves.mh.outlaw.provider.codec.CachedPrefix
import com.jarves.mh.outlaw.provider.codec.GeminiCodec
import com.jarves.mh.outlaw.provider.codec.HttpErrors
import com.jarves.mh.outlaw.provider.codec.ImageSource
import com.jarves.mh.outlaw.provider.codec.OpenAiChatCodec
import com.jarves.mh.outlaw.provider.codec.OpenAiResponsesCodec
import com.jarves.mh.outlaw.provider.codec.ToolNaming
import com.jarves.mh.outlaw.provider.codec.WireCodec
import com.jarves.mh.outlaw.provider.sse.SseReader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * The native engine's HTTPS [ModelProvider] (H2, NATIVE_HARNESS §7.1). One instance per [ProviderConfig]; it picks the
 * codec for the request's dialect (the profile's, else the provider's native one), fetches the key for this one request
 * and wipes it, sends ONE request, streams SSE through the codec, and ends with exactly one Finished or Failed.
 *
 * Contract points: never throws for HTTP/network failures; no retries inside (ModelRouter retries only before any
 * content was emitted, the loop retries a step that dropped mid-answer); cancelling the collector closes the connection.
 * 4G: gzip answers, small connect timeout, byte counts to the [UsageMeter], explicit Gemini cachedContents for long runs.
 */
class HttpModelProvider(
    override val config: ProviderConfig,
    /** The secret for [ProviderConfig.keyAlias]; the array is wiped after the header is built. */
    private val secret: suspend (String) -> CharArray?,
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val net: NetConfig = NetConfig(),
    /** Neutral → wire tool names for a profile id ("claude@1"), from the profile registry. */
    private val toolNamesFor: (String?) -> Map<String, String> = { emptyMap() },
    private val meter: UsageMeter = UsageMeter.NONE,
    private val costs: CostTable = CostTable(),
    private val images: ImageSource = ImageSource.files(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    openRouterProviders: List<String> = emptyList(),
) : ModelProvider {
    private val geminiCaches = ConcurrentHashMap<String, Pair<String, CachedPrefix>>() // cacheKey → (prefix hash, handle)
    /** RV-H2 MUST 4: cacheKey → time until which a failed cachedContents create is not tried again (implicit cache meanwhile). */
    private val geminiCacheFailedUntil = ConcurrentHashMap<String, Long>()
    /**
     * RV-126 #6: model id → the thinking shape the API took after a thinking 400 ("adaptive", or "off" for none), so the
     * next steps send that shape at once instead of paying two requests per step. Lives as long as this provider.
     */
    private val claudeThinkingShape = ConcurrentHashMap<String, String>()
    private val codecs: Map<ToolDialect, WireCodec> = mapOf(
        ToolDialect.ANTHROPIC_MESSAGES to AnthropicCodec(images),
        ToolDialect.OPENAI_RESPONSES to OpenAiResponsesCodec(images),
        ToolDialect.GEMINI_FUNCTIONS to GeminiCodec(images) { key -> geminiCaches[key]?.second?.takeIf { it.expiresAtMillis > clock() + 30_000 } },
        ToolDialect.OPENAI_CHAT_COMPAT to OpenAiChatCodec(config.id, images, openRouterProviders),
    )

    fun codecFor(request: ModelRequest): WireCodec = codecs.getValue(request.shape.dialect ?: ToolDialect.nativeFor(config.id))

    override fun stream(request: ModelRequest): Flow<ModelEvent> = channelFlow {
        val started = clock()
        val codec = codecFor(request)
        val naming = ToolNaming(toolNamesFor(request.shape.profileId))
        val key = secret(config.keyAlias)
        if (key == null || key.isEmpty()) {
            send(ModelEvent.Failed(ProviderError(ProviderErrorKind.AUTH, "aucune clé enregistrée pour ${config.id.stableId} (Clés & moteurs)")))
            return@channelFlow
        }
        val keyText = String(key)
        key.fill('\u0000')
        var response: HttpResponse? = null
        // Cancellation of the collector closes the connection, which unblocks the read below.
        val closer = launch { try { awaitCancellation() } finally { response?.close() } }
        var sent = 0L
        var received = 0L
        var usage: ModelEvent.Usage? = null
        var failure: String? = null
        var ended = false
        try {
            if (codec is GeminiCodec && request.shape.cache == CacheStrategy.EXPLICIT_HANDLE) {
                withContext(io) { ensureGeminiCache(codec, request, keyText, naming) }
            }
            var call = when (if (codec is AnthropicCodec) claudeThinkingShape[config.model] else null) {
                SHAPE_ADAPTIVE -> (codec as AnthropicCodec).buildCallAdaptive(request, config, keyText, naming)
                SHAPE_OFF -> (codec as AnthropicCodec).buildCallWithoutThinking(request, config, keyText, naming)
                else -> codec.buildCall(request, config, keyText, naming)
            }
            lateinit var r: HttpResponse
            lateinit var counted: CountingInputStream
            var thinkingRetried = false
            while (true) {
                val gzipBody = config.id in net.gzipRequestProviders && (call.body?.length ?: 0) >= net.gzipMinBytes
                val opened = withContext(io) { transport.open(call, net, gzipBody) }
                r = opened
                response = opened
                sent += opened.bytesSent
                counted = CountingInputStream(opened.body)
                // LT-1: a Claude model that refuses the thinking shape (400 naming `thinking`) gets the same step once
                // more without thinking, instead of failing every step of « Max ».
                // RV-126 #6: an id with no readable version (an alias such as `claude-opus-latest`) got the `enabled`
                // shape; its thinking 400 is retried once in the adaptive shape, not without thinking, so « Max » keeps
                // thinking. Whatever shape works is remembered for this model; a second thinking 400 on the retry
                // remembers « off » for the next steps. Still at most one retry per call. FIX128: only when the 400
                // refuses the shape itself; a size 400 (budget_tokens vs max_tokens) retries this step, remembers nothing.
                if (opened.status == 400 && codec is AnthropicCodec && call.body?.contains("\"thinking\"") == true) {
                    val text = withContext(io) { readCapped(counted, net.maxErrorBodyBytes) }
                    val rejected = AnthropicCodec.isThinkingRejection(opened.status, text)
                    val shapeRefused = AnthropicCodec.isThinkingShapeRejection(opened.status, text)
                    if (rejected && !thinkingRetried) {
                        received += counted.count
                        opened.close()
                        thinkingRetried = true
                        val adaptive = AnthropicCodec.thinkingShape(call.body) == "enabled" && !AnthropicCodec.knowsClaudeVersion(config.model)
                        // FIX128 (RV-ARCHH SHOULD-3): only a refusal of the shape itself is remembered for the model.
                        if (shapeRefused) claudeThinkingShape[config.model] = if (adaptive) SHAPE_ADAPTIVE else SHAPE_OFF
                        call = if (adaptive) codec.buildCallAdaptive(request, config, keyText, naming) else codec.buildCallWithoutThinking(request, config, keyText, naming)
                        continue
                    }
                    if (shapeRefused) claudeThinkingShape[config.model] = SHAPE_OFF
                    received += counted.count
                    val err = codec.errorFor(opened.status, text, opened.header("retry-after"))
                    failure = err.kind.name
                    send(ModelEvent.Failed(err.copy(message = err.message.replace(keyText, "…"))))
                    return@channelFlow
                }
                break
            }
            if (r.status !in 200..299) {
                val text = withContext(io) { readCapped(counted, net.maxErrorBodyBytes) }
                received += counted.count
                val err = codec.errorFor(r.status, text, r.header("retry-after"))
                failure = err.kind.name
                send(ModelEvent.Failed(err.copy(message = err.message.replace(keyText, "…"))))
                return@channelFlow
            }
            val reader = SseReader(counted)
            val decoder = codec.decoder(request, naming)
            withContext(io) {
                while (true) {
                    val ev = reader.next() ?: break
                    for (e in decoder.onEvent(ev)) {
                        if (e is ModelEvent.Usage) usage = e
                        if (e is ModelEvent.Failed) failure = e.error.kind.name
                        if (e is ModelEvent.Failed || e is ModelEvent.Finished) ended = true
                        send(e)
                    }
                    if (decoder.finished) break
                }
                for (e in decoder.onEnd(reader.endedMidEvent)) {
                    if (e is ModelEvent.Usage) usage = e
                    if (e is ModelEvent.Failed) failure = e.error.kind.name
                    if (e is ModelEvent.Failed || e is ModelEvent.Finished) ended = true
                    send(e)
                }
            }
            received += counted.count
        } catch (e: IOException) {
            if (closer.isCancelled) throw e
            failure = ProviderErrorKind.NETWORK.name
            val msg = if (e is InterruptedIOException) "pas de réponse du réseau (délai dépassé)" else "réseau indisponible: ${e.javaClass.simpleName}"
            if (!ended) send(ModelEvent.Failed(ProviderError(ProviderErrorKind.NETWORK, msg)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // RV-H2 MUST 6: never throws — a malformed base URL or proxy (IllegalArgumentException from URI/URL), a bad
            // JSON body… becomes one typed Failed, its text cleaned of the key and of URL queries.
            failure = ProviderErrorKind.BAD_REQUEST.name
            val what = e.message?.let { HttpErrors.clean(it).replace(keyText, "…") }?.take(200)
            val msg = "requête impossible (${e.javaClass.simpleName}${what?.let { ": $it" } ?: ""}) — vérifie l’adresse du serveur dans Clés & moteurs"
            if (!ended) send(ModelEvent.Failed(ProviderError(ProviderErrorKind.BAD_REQUEST, msg)))
        } finally {
            closer.cancel()
            response?.close()
            val u = usage
            runCatching {
                meter.record(
                    UsageSample(
                        provider = config.id,
                        model = config.model,
                        profileId = request.shape.profileId,
                        inputTokens = u?.inputTokens ?: 0,
                        outputTokens = u?.outputTokens ?: 0,
                        cachedInputTokens = u?.cachedInputTokens ?: 0,
                        cacheWriteTokens = u?.cacheWriteTokens ?: 0,
                        reasoningTokens = u?.reasoningTokens ?: 0,
                        bytesSent = sent,
                        bytesReceived = received,
                        millis = clock() - started,
                        costMicros = u?.let { costs.costMicros(config.model, it.inputTokens, it.outputTokens, it.cachedInputTokens, it.cacheWriteTokens) },
                        failure = failure,
                        atMillis = started,
                    ),
                )
            }
        }
    }

    /**
     * Gemini explicit cache (HA 39 « envoyer seulement le delta »): when the stable prefix (system + tools + all but the
     * newest message) is big enough, create a `cachedContents` once and reuse it while its content hash matches; any
     * failure silently falls back to implicit caching (the request is still complete).
     */
    private fun ensureGeminiCache(codec: GeminiCodec, request: ModelRequest, key: String, naming: ToolNaming) {
        val cacheKey = request.shape.cacheKey ?: return
        val covered = request.shape.cacheablePrefixMessages.coerceAtMost(request.messages.size - 1)
        if (covered < 1) return
        val existing = geminiCaches[cacheKey]
        if (existing != null && existing.second.expiresAtMillis > clock() + 30_000 &&
            existing.second.messagesCovered <= request.messages.size - 1 &&
            existing.first == prefixHash(request, existing.second.messagesCovered)
        ) return
        val size = request.system.length + request.tools.sumOf { it.parametersSchema.length + it.description.length } +
            request.messages.take(covered).sumOf(::approxChars)
        if (size < net.geminiCacheMinChars) {
            geminiCaches.remove(cacheKey)
            return
        }
        // RV-H2 MUST 4: a create that failed (free tier: explicit caching not offered) is not re-sent every step —
        // the prefix would go up twice per step on 4G. Until the back-off ends the request uses the implicit cache.
        if ((geminiCacheFailedUntil[cacheKey] ?: 0L) > clock()) return
        val call = codec.cacheCreateCall(request, config, key, naming, covered, net.geminiCacheTtlSeconds)
        var status = 0
        val created = runCatching {
            transport.open(call, net, false).use { r ->
                status = r.status
                if (r.status !in 200..299) return@use null
                JSONObject(readCapped(r.body, 64 * 1024)).optString("name").takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
        if (created == null) {
            geminiCaches.remove(cacheKey)
            // 4xx (not offered for this key, bad request): not before an hour; 429 (transient), network/5xx: one cache TTL.
            val backOff = if (status in 400..499 && status != 429) maxOf(CACHE_FAIL_4XX_MILLIS, net.geminiCacheTtlSeconds * 1000L) else net.geminiCacheTtlSeconds * 1000L
            geminiCacheFailedUntil[cacheKey] = clock() + backOff
        } else {
            geminiCacheFailedUntil.remove(cacheKey)
            geminiCaches[cacheKey] = prefixHash(request, covered) to CachedPrefix(created, covered, clock() + net.geminiCacheTtlSeconds * 1000L)
        }
    }

    private fun approxChars(m: ModelMessage): Int = when (m) {
        is ModelMessage.User -> m.text.length + m.imagePaths.size * 1_000
        is ModelMessage.Assistant -> m.text.length + m.toolCalls.sumOf { it.argumentsJson.length + it.name.length }
        is ModelMessage.ToolReply -> m.content.length
    }

    private fun prefixHash(request: ModelRequest, covered: Int): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(request.system.toByteArray())
        request.tools.forEach { md.update(it.name.toByteArray()); md.update(it.parametersSchema.toByteArray()) }
        request.messages.take(covered).forEach { md.update(it.toString().toByteArray()) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Test hook: the live Gemini cache handle for a key. */
    fun geminiCacheFor(cacheKey: String): CachedPrefix? = geminiCaches[cacheKey]?.second

    companion object {
        private const val SHAPE_ADAPTIVE = "adaptive"
        private const val SHAPE_OFF = "off"
        const val CACHE_FAIL_4XX_MILLIS = 60 * 60 * 1000L

        fun readCapped(input: java.io.InputStream, cap: Int): String {
            val buf = ByteArray(cap)
            var n = 0
            while (n < cap) {
                val r = input.read(buf, n, cap - n)
                if (r < 0) break
                n += r
            }
            return String(buf, 0, n, Charsets.UTF_8)
        }
    }
}
