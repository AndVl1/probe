package tech.devlens.network

import tech.devlens.Platform
import tech.devlens.ProbeHost
import tech.devlens.ProbePlugin
import tech.devlens.QueryRequest
import tech.devlens.QueryResult
import tech.devlens.toPayload
import java.util.ArrayDeque
import java.util.UUID

/**
 * Probe plugin — transport-agnostic capture of HTTP traffic and mock-rule
 * management.
 *
 * Unlike the legacy `tech.devlens.network.legacy.NetworkPlugin` (which bundled
 * an OkHttp interceptor), this neutral plugin holds no HTTP-client dependency.
 * A transport-specific facade (e.g. the OkHttp interceptor shipped in
 * `:plugin-network-legacy` / future `:plugin-network-okhttp`) is responsible
 * for capturing real requests/responses and feeding them to [record]; it also
 * consults [mockEngine] to short-circuit matched requests without touching the
 * network.
 *
 * ## Setup (OkHttp example, facade wired in Phase 4)
 * ```kotlin
 * val network = NetworkPlugin()
 *
 * Probe.install(
 *     Probe.Builder(this).plugin(network).build()
 * )
 * ```
 *
 * ## Privacy mode
 * Pass [SanitizeRule]s via [NetworkConfig.sanitizers] to mask sensitive data
 * before streaming to the CLI. The in-memory buffer always retains the
 * original (unmasked) data.
 * ```kotlin
 * val network = NetworkPlugin(
 *     NetworkConfig(sanitizers = listOf(SanitizeRule.BEARER_TOKEN, SanitizeRule.EMAIL))
 * )
 * ```
 *
 * ## Dump recent transactions (without CLI)
 * ```kotlin
 * val recent: List<HttpTransaction> = network.dump(limit = 50)
 * ```
 *
 * @param config capture buffer size, max body size, and sanitizer rules.
 * @param mockEngine optional custom [MockEngine] overriding the default
 *   [RuleStoreBackedMockEngine]. Production code should leave this `null` so
 *   the plugin wires its rule store into the engine and the CLI-driven
 *   `setMock` / `listMocks` / `removeMock` / `clearMocks` queries take
 *   effect. The parameter exists as a TEST SEAM so cross-transport contract
 *   tests (`OkHttpAdapterContract.multimapResponseHeadersFromMockDecision…`)
 *   can inject a decision that the rule wire shape (single-value
 *   `Map<String, String>` headers) cannot express — e.g. a [MockDecision.Respond]
 *   carrying a real multimap with multiple values for the same name
 *   (`Set-Cookie` x N).
 */
class NetworkPlugin @JvmOverloads constructor(
    config: NetworkConfig = NetworkConfig(),
    private val mockEngineOverride: MockEngine? = null
) : ProbePlugin {

    private val bufferSize: Int = config.bufferSize
    private val sanitizers: List<SanitizeRule> = config.sanitizers.toList()

    /**
     * H4: the max request/response body size to capture, surfaced read-only
     * from the constructor config. Transport facades (e.g.
     * `NetworkPlugin.okHttpInterceptor()`) read this so a single
     * `NetworkConfig(maxBodySize = ...)` source-of-truth drives both the
     * plugin and its adapter(s) — without it, callers had to repeat the cap
     * in two places and the two could silently disagree.
     */
    val maxBodySize: Long = config.maxBodySize

    override val id = "network"
    override val displayName = "Network"
    override val supportedPlatforms = setOf(Platform.ANDROID, Platform.IOS, Platform.FLUTTER)

    // H3: read from the OkHttp dispatcher thread (record()), the WS receive
    // thread (onQuery()), and written from the transport lifecycle thread
    // (onAttach/onDetach). @Volatile guarantees the writer thread's publish
    // is visible to all reader threads without paying for full synchronization
    // on every read (the field is a single reference, not compound state).
    @Volatile private var host: ProbeHost? = null
    private val buffer = ArrayDeque<HttpTransaction>()
    private val bufferLock = Any()

    /**
     * In-memory mock-rule store. Lives on the plugin instance (retained by the
     * Probe singleton across WS reconnects); see [MockRuleStore].
     */
    private val ruleStore = MockRuleStore()

    /** Neutral mock-resolution engine wrapping [ruleStore]. Exposed via [mockEngine]. */
    private val engine: MockEngine = mockEngineOverride ?: RuleStoreBackedMockEngine(ruleStore)

    override fun onAttach(host: ProbeHost) {
        this.host = host
    }

    override fun onDetach() {
        host = null
        // NOTE: ruleStore is intentionally NOT cleared here. A WebSocket
        // transport reconnect triggers onDetach → onAttach on this same plugin
        // instance, and mock rules must survive it (architecture.json
        // `persistence`). Only an app process restart drops them.
    }

    /**
     * Handles inbound mock-management queries dispatched by the CLI over the
     * existing query/response path. Discriminator = [QueryRequest.method]:
     * `setMock` / `listMocks` / `removeMock` / `clearMocks`.
     *
     * All operations are in-memory atomic updates, so this runs **inline on the
     * transport thread** — no executor, no blocking (satisfies the `onQuery`
     * non-blocking invariant; mock rules are config, never touch the 500-event
     * send queue). Replies via [ProbeHost.send] under this plugin's id using
     * [QueryResult.toPayload]. Template: `DatabasePlugin.onQuery`.
     */
    override fun onQuery(request: QueryRequest) {
        val h = host ?: return
        val payload = try {
            QueryResult.Success(request.requestId, dispatch(request)).toPayload()
        } catch (t: MockError) {
            QueryResult.Error(request.requestId, t.code, t.message ?: t.code).toPayload()
        } catch (t: Throwable) {
            QueryResult.Error(request.requestId, ERROR_VALIDATION, t.message ?: t.toString()).toPayload()
        }
        h.send(id, payload)
    }

    /** The transport-agnostic [MockEngine] backed by this plugin's [ruleStore]. */
    fun mockEngine(): MockEngine = engine

    /**
     * Returns the last [limit] captured transactions from the in-memory ring buffer.
     * Thread-safe. Works even when not connected to CLI.
     *
     * **Privacy note:** returns unmasked data regardless of [NetworkConfig.sanitizers].
     * Do not pass the result to logging frameworks or crash reporters without your own masking.
     */
    fun dump(limit: Int = 100): List<HttpTransaction> {
        return synchronized(bufferLock) {
            val fromIndex = maxOf(0, buffer.size - limit)
            buffer.toList().subList(fromIndex, buffer.size)
        }
    }

    /** Clears the in-memory transaction buffer. */
    fun clearBuffer() = synchronized(bufferLock) { buffer.clear() }

    /**
     * Records a captured [transaction] into the ring buffer (original retained)
     * and streams a (optionally sanitised) payload to the CLI.
     *
     * Called by the transport-specific facade (e.g. OkHttp interceptor) on the
     * thread it captured the transaction from; `synchronized` keeps the
     * `ArrayDeque` safe under concurrent recorders.
     */
    fun record(transaction: HttpTransaction) {
        synchronized(bufferLock) {
            buffer.addLast(transaction) // original retained in buffer
            if (buffer.size > bufferSize) buffer.removeFirst()
        }
        val payload = if (sanitizers.isEmpty()) transaction else transaction.sanitized(sanitizers)
        host?.send(id, payload.toPayload()) // masked (or original if no rules) to CLI
    }

    // ── mock-rule query dispatch ──────────────────────────────────────────────

    private fun dispatch(request: QueryRequest): Map<String, Any?> =
        when (request.method) {
            "setMock" -> setMock(request.params)
            "listMocks" -> listMocks()
            "removeMock" -> removeMock(request.params)
            "clearMocks" -> clearMocks()
            else -> throw MockError(
                code = ERROR_UNKNOWN_METHOD,
                message = "Unknown method: ${request.method}"
            )
        }

    private fun setMock(params: Map<String, Any?>): Map<String, Any?> {
        val rule = parseRule(params) // validates invariant
        ruleStore.set(rule)
        return mapOf(
            "id" to rule.id,
            "action" to "set",
            "activeCount" to ruleStore.list().size
        )
    }

    private fun listMocks(): Map<String, Any?> {
        val rules = ruleStore.list()
        return mapOf(
            "rules" to rules.map { it.toWireMap() },
            "count" to rules.size
        )
    }

    private fun removeMock(params: Map<String, Any?>): Map<String, Any?> {
        val id = (params["id"] as? String)?.takeIf { it.isNotEmpty() }
            ?: throw MockError(ERROR_VALIDATION, "Missing or empty required param 'id'")
        val removed = ruleStore.remove(id)
        return mapOf(
            "id" to id,
            "removed" to removed,
            "activeCount" to ruleStore.list().size
        )
    }

    private fun clearMocks(): Map<String, Any?> {
        val cleared = ruleStore.clear()
        return mapOf(
            "cleared" to cleared,
            "activeCount" to ruleStore.list().size
        )
    }

    /**
     * Parses a [MockRule] from the `setMock` query params. The params map holds
     * the rule fields directly (see architecture.json `wire_contract.setMock`):
     * `method` (String|null), `url` (required), and EITHER `status`(+optional
     * `reason`/`headers`/`body`) OR `error`. Parsed defensively because Gson
     * deserializes JSON numbers as `Double` and objects as `LinkedTreeMap`.
     *
     * @throws MockError on any missing/invalid field or invariant violation.
     */
    private fun parseRule(params: Map<String, Any?>): MockRule {
        val url = (params["url"] as? String)?.takeIf { it.isNotEmpty() }
            ?: throw MockError(ERROR_VALIDATION, "Missing or empty required param 'url'")
        val method = (params["method"] as? String)?.takeIf { it.isNotEmpty() }
        val status = (params["status"] as? Number)?.toInt()
        val reason = params["reason"] as? String
        val body = params["body"] as? String
        val error = params["error"] as? String
        val headers = readHeaders(params)

        // Invariant: exactly one of status / error is non-null.
        if ((status != null) == (error != null)) {
            throw MockError(
                ERROR_VALIDATION,
                if (status != null)
                    "Mock rule must set exactly one of 'status' or 'error' (both set)"
                else
                    "Mock rule must set exactly one of 'status' or 'error' (neither set)"
            )
        }
        return MockRule(
            id = "rule-" + UUID.randomUUID(),
            method = method,
            url = url,
            status = status,
            reason = reason,
            headers = headers,
            body = body,
            error = error
        )
    }

    /**
     * Reads the optional `headers` object into a String→String map, tolerating
     * Gson types.
     *
     * Names/values are validated via [HttpHeaders.Validator] so a malformed header
     * (e.g. one carrying CR/LF/NUL, which a CLI caller can inject) is rejected
     * here with a clean [MockError] — fail fast at `setMock`, before the rule is
     * stored. Without this, the bad header would surface later inside the
     * transport facade when it builds the synthetic response. This replaces the
     * legacy path that leaned on `okhttp3.Headers.Builder.add` for the same
     * check; [HttpHeaders.Validator] is the transport-agnostic equivalent.
     */
    @Suppress("UNCHECKED_CAST")
    private fun readHeaders(params: Map<String, Any?>): Map<String, String> {
        val raw = params["headers"] as? Map<String, Any?> ?: return emptyMap()
        val out = LinkedHashMap<String, String>(raw.size)
        raw.forEach { (k, v) ->
            val key = k as? String ?: return@forEach
            out[key] = v?.toString() ?: ""
        }
        if (out.isNotEmpty()) {
            try {
                out.forEach { (k, v) -> HttpHeaders.Validator.validate(k, v) }
            } catch (e: IllegalArgumentException) {
                throw MockError(ERROR_VALIDATION, "Invalid response header: ${e.message}")
            }
        }
        return out
    }

    /** Internal typed error so [onQuery] can map to the right contract code. */
    private class MockError(val code: String, message: String) : RuntimeException(message)
}

// File-private wire-stable error codes (see architecture.json wire_contract).
// `const val` keeps these off the class's public API surface (inlined at use).
private const val ERROR_UNKNOWN_METHOD = "unknown_method"
private const val ERROR_VALIDATION = "validation_error"
