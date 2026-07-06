package tech.devlens.network.okhttp

import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import tech.devlens.network.HttpReasonPhrase
import tech.devlens.network.HttpTransaction
import tech.devlens.network.MockDecision
import tech.devlens.network.MockRequest
import tech.devlens.network.NetworkPlugin
import java.io.IOException
import java.util.UUID

/**
 * OkHttp [Interceptor] adapter that captures real HTTP traffic into the neutral
 * [NetworkPlugin] and consults its [tech.devlens.network.MockEngine] to
 * short-circuit matched requests.
 *
 * ## What this adapter is
 * The neutral `:plugin-network` defines the SPI ([MockRequest], `MockDecision`,
 * `MockEngine`) and the recording buffer; it has no HTTP-client dependency.
 * This class is the OkHttp-specific facade that:
 *  1. Builds a [MockRequest] from each outgoing `okhttp3.Request`.
 *  2. Asks `plugin.mockEngine().resolve(...)` for a [MockDecision].
 *  3. On [MockDecision.Pass] proceeds with the real call and records the
 *     captured [HttpTransaction] (`mocked = false`).
 *  4. On [MockDecision.Respond] synthesises an `okhttp3.Response` from the
 *     decision WITHOUT calling `chain.proceed(...)`, records a transaction
 *     (`mocked = true`), and returns the synthetic response.
 *  5. On [MockDecision.Fail] records a transaction (`mocked = true`,
 *     `error = decision.message`) and throws [IOException] so the caller
 *     observes the failure exactly as if the real call had failed.
 *
 * ## API compatibility
 * Production code targets the OkHttp API surface common to 4.12 and 5.x:
 *  - Uses `toMediaTypeOrNull()` (present in both). NEVER `toMediaType()`.
 *  - Uses `Headers.toMultimap()` (present in both).
 *  - Uses `Response.Builder()` + `Protocol.HTTP_1_1` (unchanged).
 *  - No `mockwebserver3` imports — those are test-only.
 *
 * The 4.12 / 5.x matrix is exercised by the `testOkhttp4` / `testOkhttp5`
 * source sets (see module build.gradle.kts).
 *
 * @param plugin       The neutral plugin. Captured transactions flow into its
 *                     buffer; mock rules are resolved from its engine.
 * @param maxBodySize  Max request/response body size to capture (clamped per
 *                     OkHttp's `peekBody` contract). Default 1MB.
 *
 * ## Synthetic responses (mock path)
 * `Response.Builder.headers(...)` REPLACES the entire header set — it does
 * NOT merge with anything. The synthetic Response built from a
 * [MockDecision.Respond] therefore contains ONLY the rule headers; OkHttp
 * does not auto-add `Content-Length`, `Content-Type`, or `Date`. If your
 * client depends on those, supply them in the rule's `headers` map.
 */
class OkHttpNetworkInterceptor(
    private val plugin: NetworkPlugin,
    private val maxBodySize: Long = plugin.maxBodySize
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val startTime = System.currentTimeMillis()

        val requestHeaders = request.headers.toMultimap()
        val requestBodyBytes = readBodyBytes(request)
        val requestSizeBytes = requestBodyBytes?.size?.toLong() ?: 0L
        val requestBody = requestBodyBytes?.toUtf8IfWithin(maxBodySize)

        // Build a transport-neutral MockRequest and consult the plugin's engine.
        val mockRequest = MockRequest(
            method = request.method,
            url = request.url.toString(),
            headers = requestHeaders,
            body = requestBodyBytes
        )
        val decision = plugin.mockEngine().resolve(mockRequest)

        return when (decision) {
            is MockDecision.Fail -> {
                val durationMs = System.currentTimeMillis() - startTime
                plugin.record(
                    HttpTransaction(
                        id = UUID.randomUUID().toString(),
                        timestamp = startTime,
                        method = request.method,
                        url = request.url.toString(),
                        requestHeaders = flattenHeaders(requestHeaders),
                        requestBody = requestBody,
                        requestSizeBytes = requestSizeBytes,
                        responseCode = null,
                        responseMessage = null,
                        responseHeaders = emptyMap(),
                        responseBody = null,
                        responseSizeBytes = null,
                        durationMs = durationMs,
                        error = decision.message,
                        mocked = true
                    )
                )
                throw IOException(decision.message)
            }

            is MockDecision.Respond -> {
                val durationMs = System.currentTimeMillis() - startTime
                val mediaType = mediaTypeFrom(decision.headers)
                val body = decision.body?.toResponseBody(mediaType)
                val flatHeaders = flattenHeaders(decision.headers)
                val headers = Headers.Builder().apply {
                    decision.headers.forEach { (name, values) ->
                        values.forEach { v -> add(name, v) }
                    }
                }.build()
                val reason = decision.reason ?: HttpReasonPhrase.forStatus(decision.status)

                val builder = Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(decision.status)
                    .message(reason)
                    .headers(headers)
                    .sentRequestAtMillis(startTime)
                    .receivedResponseAtMillis(startTime + durationMs)

                // OkHttp 4.x Response.Builder.body() is non-nullable; 5.x is nullable.
                // Always supply a body so the synthetic response is well-formed across both.
                builder.body(body ?: ByteArray(0).toResponseBody(mediaType))

                val response = builder.build()

                plugin.record(
                    HttpTransaction(
                        id = UUID.randomUUID().toString(),
                        timestamp = startTime,
                        method = request.method,
                        url = request.url.toString(),
                        requestHeaders = flattenHeaders(requestHeaders),
                        requestBody = requestBody,
                        requestSizeBytes = requestSizeBytes,
                        responseCode = decision.status,
                        responseMessage = reason,
                        responseHeaders = flatHeaders,
                        responseBody = decision.body?.toUtf8String(),
                        responseSizeBytes = decision.body?.size?.toLong() ?: 0L,
                        durationMs = durationMs,
                        error = null,
                        mocked = true
                    )
                )
                response
            }

            MockDecision.Pass -> {
                // H2: catch IOException separately and re-throw as-is so downstream
                // `catch (e: SocketTimeoutException)` / `ConnectException` etc. keep
                // matching the original type + stack. A genuinely unexpected non-IO
                // Exception is wrapped as IOException(message, cause) so the original
                // is preserved as the cause. The error message is recorded on the
                // side before re-throwing.
                val response: Response = try {
                    chain.proceed(request)
                } catch (e: IOException) {
                    recordFailure(
                        request = request,
                        requestHeaders = requestHeaders,
                        requestBody = requestBody,
                        requestSizeBytes = requestSizeBytes,
                        startTime = startTime,
                        errorMessage = e.message ?: e.javaClass.simpleName
                    )
                    throw e
                } catch (e: Exception) {
                    val message = e.message ?: e.javaClass.simpleName
                    recordFailure(
                        request = request,
                        requestHeaders = requestHeaders,
                        requestBody = requestBody,
                        requestSizeBytes = requestSizeBytes,
                        startTime = startTime,
                        errorMessage = message
                    )
                    throw IOException(message, e)
                }

                val durationMs = System.currentTimeMillis() - startTime
                val responseHeaders = flattenHeaders(response.headers.toMultimap())
                val peeked = response.peekBody(maxBodySize)
                // H1: capture the BYTE count (UTF-8), NOT the UTF-16 char count of
                // the decoded string — those diverge for any non-ASCII payload. The
                // mock branch already recorded bytes correctly; this aligns the
                // real-response path with it. Read raw bytes once and decode for the
                // recorded body string so we don't peek twice.
                val rawBytes = peeked.bytes()
                val responseBody = rawBytes.decodeToString()
                val responseSizeBytes = rawBytes.size.toLong()

                plugin.record(
                    HttpTransaction(
                        id = UUID.randomUUID().toString(),
                        timestamp = startTime,
                        method = request.method,
                        url = request.url.toString(),
                        requestHeaders = flattenHeaders(requestHeaders),
                        requestBody = requestBody,
                        requestSizeBytes = requestSizeBytes,
                        responseCode = response.code,
                        responseMessage = response.message,
                        responseHeaders = responseHeaders,
                        responseBody = responseBody,
                        responseSizeBytes = responseSizeBytes,
                        durationMs = durationMs,
                        error = null,
                        mocked = false
                    )
                )

                response
            }
        }
    }

    /**
     * Records a failed (no-response) transaction on the Pass branch. Used by
     * both IOException and unexpected-Exception catch arms so the recording
     * shape stays identical across error types; only the re-throw differs.
     */
    private fun recordFailure(
        request: Request,
        requestHeaders: Map<String, List<String>>,
        requestBody: String?,
        requestSizeBytes: Long,
        startTime: Long,
        errorMessage: String
    ) {
        val durationMs = System.currentTimeMillis() - startTime
        plugin.record(
            HttpTransaction(
                id = UUID.randomUUID().toString(),
                timestamp = startTime,
                method = request.method,
                url = request.url.toString(),
                requestHeaders = flattenHeaders(requestHeaders),
                requestBody = requestBody,
                requestSizeBytes = requestSizeBytes,
                responseCode = null,
                responseMessage = null,
                responseHeaders = emptyMap(),
                responseBody = null,
                responseSizeBytes = null,
                durationMs = durationMs,
                error = errorMessage,
                mocked = false
            )
        )
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Reads the request body bytes once via an [okio.Buffer] (the request body
     * is one-shot; we drain it into a buffer we can re-read). Returns `null`
     * when the request has no body, OR when the body is itself one-shot
     * (`RequestBody.isOneShot()`) — draining a one-shot body here would leave
     * nothing for the real network call to send, silently breaking streaming
     * uploads (chunked, multipart, file streams). For one-shot bodies we
     * sacrifice capture rather than break the upload.
     */
    private fun readBodyBytes(request: Request): ByteArray? {
        val body = request.body ?: return null
        if (body.isOneShot()) {
            // Streaming uploads can only be written once; capture would drain
            // the body before OkHttp sends it on the wire. Skip capture.
            return null
        }
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readByteArray()
    }

    /**
     * Decodes [bytes] as UTF-8 when within [maxBodySize]; otherwise returns a
     * truncation marker that preserves the untruncated byte count. Mirrors the
     * legacy interceptor's behaviour so test fixtures that assert on the
     * truncation message keep working.
     */
    private fun ByteArray.toUtf8IfWithin(maxBodySize: Long): String =
        if (size.toLong() <= maxBodySize) String(this, Charsets.UTF_8)
        else "[body too large: $size bytes]"

    /** UTF-8 decode helper for mock bodies (no truncation — mocks are config). */
    private fun ByteArray.toUtf8String(): String = String(this, Charsets.UTF_8)

    /**
     * Derives an `okhttp3.MediaType` from a `Content-Type` header in [headers],
     * if any. Uses `toMediaTypeOrNull()` (OkHttp 4.12 and 5.x compatible) —
     * never `toMediaType()`, which is 5.x-only.
     */
    private fun mediaTypeFrom(headers: Map<String, List<String>>): okhttp3.MediaType? =
        headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.toMediaTypeOrNull()

    /**
     * Delegates to [tech.devlens.network.HttpHeaders.flatten] so this adapter
     * shares the same collapse policy as every other transport facade
     * (`:plugin-network-reference-adapter`, future Ktor / Fetch adapters).
     * Kept as a private adapter-level alias so call sites read naturally
     * without the FQN.
     */
    private fun flattenHeaders(headers: Map<String, List<String>>): Map<String, String> =
        tech.devlens.network.HttpHeaders.flatten(headers)
}
