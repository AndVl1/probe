package tech.devlens.network.test

import tech.devlens.network.HttpTransaction
import tech.devlens.network.MockDecision
import tech.devlens.network.MockRequest
import tech.devlens.network.NetworkPlugin
import java.util.UUID

/**
 * A minimal third-party adapter over the neutral [NetworkPlugin] SPI.
 *
 * This is a fixture proving the public SPI (`MockRequest` / `MockDecision` /
 * `MockEngine` / [NetworkPlugin.record]) is usable from outside the
 * `:plugin-network` module WITHOUT `internal` access and WITHOUT any
 * HTTP-client dependency.
 *
 * The adapter owns no HTTP client: for each request it asks the plugin's
 * [tech.devlens.network.MockEngine] for a decision, and on a mock hit it
 * records a synthetic [HttpTransaction] (with `mocked = true`) back into the
 * plugin's buffer. On [MockDecision.Pass] a real adapter would proceed with the
 * live network call and record the genuine response (`mocked = false`); this
 * fixture has no network, so it records nothing and returns `null`.
 *
 * @param plugin the neutral NetworkPlugin whose mock engine and buffer this
 *   adapter drives.
 */
class RecordingAdapter(private val plugin: NetworkPlugin) {

    /**
     * Resolves [method]/[url]/[headers]/[body] through the plugin's mock engine
     * and records the outcome.
     *
     * @return the synthetic [HttpTransaction] recorded for a mock hit
     *   ([MockDecision.Respond] / [MockDecision.Fail]), or `null` on
     *   [MockDecision.Pass] (no rule matched; nothing recorded).
     */
    fun execute(
        method: String,
        url: String,
        headers: Map<String, List<String>> = emptyMap(),
        body: ByteArray? = null
    ): HttpTransaction? {
        val request = MockRequest(method = method, url = url, headers = headers, body = body)
        return when (val decision = plugin.mockEngine().resolve(request)) {
            is MockDecision.Pass -> null
            is MockDecision.Respond -> recordMockedResponse(request, decision).also(plugin::record)
            is MockDecision.Fail -> recordMockedFailure(request, decision).also(plugin::record)
        }
    }

    private fun recordMockedResponse(
        request: MockRequest,
        decision: MockDecision.Respond
    ): HttpTransaction = HttpTransaction(
        id = UUID.randomUUID().toString(),
        timestamp = System.currentTimeMillis(),
        method = request.method,
        url = request.url,
        requestHeaders = request.headers.collapse(),
        requestBody = request.body?.decodeToString(),
        requestSizeBytes = request.body?.size?.toLong() ?: 0L,
        responseCode = decision.status,
        responseMessage = decision.reason,
        responseHeaders = decision.headers.collapse(),
        responseBody = decision.body?.decodeToString(),
        responseSizeBytes = decision.body?.size?.toLong(),
        durationMs = 0L,
        error = null,
        mocked = true
    )

    private fun recordMockedFailure(
        request: MockRequest,
        decision: MockDecision.Fail
    ): HttpTransaction = HttpTransaction(
        id = UUID.randomUUID().toString(),
        timestamp = System.currentTimeMillis(),
        method = request.method,
        url = request.url,
        requestHeaders = request.headers.collapse(),
        requestBody = request.body?.decodeToString(),
        requestSizeBytes = request.body?.size?.toLong() ?: 0L,
        responseCode = null,
        responseMessage = null,
        responseHeaders = emptyMap(),
        responseBody = null,
        responseSizeBytes = null,
        durationMs = 0L,
        error = decision.message,
        mocked = true
    )

    private fun Map<String, List<String>>.collapse(): Map<String, String> =
        mapValues { (_, values) -> values.joinToString(", ") }
}
