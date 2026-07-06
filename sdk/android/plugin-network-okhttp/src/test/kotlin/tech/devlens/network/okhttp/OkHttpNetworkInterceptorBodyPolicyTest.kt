package tech.devlens.network.okhttp

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tech.devlens.network.NetworkPlugin
import java.util.concurrent.TimeUnit

/**
 * Edge-case coverage for [OkHttpNetworkInterceptor]'s body policy.
 *
 * The shared cross-version contract (`OkHttpAdapterContract`) covers the
 * happy-path capture + mock flow. This suite pins two body-related edge cases
 * that the contract deliberately leaves out (so the abstract base stays
 * MockWebServer-version-neutral):
 *
 *  1. **Body clamping at `maxBodySize`** — when the request body exceeds the
 *     configured cap, the recorded `requestBody` becomes the
 *     `"[body too large: N bytes]"` truncation marker. Without this test a
 *     regression that captures the full body (or, worse, crashes on a huge
 *     payload) would slip through.
 *
 *  2. **Empty-body Respond** — a mock rule with `body = null` (or omitted) must
 *     still produce a well-formed synthetic `okhttp3.Response` whose body is
 *     empty rather than `null`. OkHttp 4.x's `Response.Builder.body()` is
 *     non-nullable, so the adapter substitutes `ByteArray(0).toResponseBody`
 *     — this test pins that contract on the 5.x variant. The 4.12 cell of the
 *     matrix covers the same path against the 4.x artifact.
 *
 * Lives in the default `src/test` (OkHttp 5.x variant). Body policy code in
 * [OkHttpNetworkInterceptor] is version-agnostic — it is plain Kotlin string
 * logic — so a 5.x pass is sufficient evidence the logic itself works; the
 * matrix guarantees the same code path compiles and runs on 4.12.
 */
class OkHttpNetworkInterceptorBodyPolicyTest {

    private lateinit var server: MockWebServer
    private lateinit var plugin: NetworkPlugin

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        plugin = NetworkPlugin()
        // onQuery early-returns while no host is attached; wire a no-op host so
        // setMock rules are accepted.
        plugin.onAttach(NoOpHost)
    }

    @After
    fun tearDown() {
        server.close()
    }

    // ── Body clamping at maxBodySize ─────────────────────────────────────────────

    @Test
    fun `request body larger than maxBodySize is replaced by a truncation marker`() {
        val cap = 16L
        // Body bigger than the cap; includes a sentinel substring that would leak
        // into the captured `requestBody` if clamping regressed.
        val bigBody = "X".repeat(1024) + "-LEAK-SENTINEL"
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(OkHttpNetworkInterceptor(plugin, maxBodySize = cap))
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        server.enqueue(MockResponse.Builder().code(200).body("ok").build())

        val request = Request.Builder()
            .url(server.url("/upload"))
            .post(bigBody.toRequestBody("text/plain".toMediaType()))
            .build()
        client.newCall(request).execute().close()

        val tx = plugin.dump(1).single()
        val capturedBody = tx.requestBody
        assertNotNull("requestBody must be recorded (truncated)", capturedBody)
        assertEquals(
            "expected truncation marker for ${bigBody.length}-byte body under $cap cap",
            "[body too large: ${bigBody.length} bytes]",
            capturedBody
        )
        // The full byte count is preserved on the size field even when the body
        // text is clamped — adapters must NOT lie about payload size.
        assertEquals(bigBody.length.toLong(), tx.requestSizeBytes)
    }

    @Test
    fun `request body equal to maxBodySize is captured in full`() {
        // Boundary: exactly at the cap. The clamp uses `<=`, so a body of length
        // == cap must NOT be truncated.
        val cap = 32L
        val body = "Y".repeat(32)
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(OkHttpNetworkInterceptor(plugin, maxBodySize = cap))
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        server.enqueue(MockResponse.Builder().code(200).body("ok").build())

        val request = Request.Builder()
            .url(server.url("/upload"))
            .post(body.toRequestBody("text/plain".toMediaType()))
            .build()
        client.newCall(request).execute().close()

        val tx = plugin.dump(1).single()
        assertEquals(
            "body of length == maxBodySize must NOT be truncated",
            body,
            tx.requestBody
        )
    }

    // ── Empty-body Respond ───────────────────────────────────────────────────────

    @Test
    fun `respond mock with null body produces a synthetic response with empty non-null body`() {
        plugin.onQuery(
            tech.devlens.QueryRequest(
                requestId = "q-empty-body",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "method" to "GET",
                    "url" to "/empty",
                    "status" to 204
                    // body intentionally omitted → MockRule.body = null
                )
            )
        )

        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(plugin.okHttpInterceptor())
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        val request = Request.Builder().url(server.url("/empty")).build()
        val response = client.newCall(request).execute()
        try {
            assertEquals(204, response.code)
            // OkHttp 4.x Response.Builder.body() is non-nullable; the adapter
            // substitutes an empty ByteArray body when the rule omits one.
            assertNotNull("synthetic response must carry a non-null body", response.body)
            assertEquals("", response.body?.string())
            assertEquals(0, server.requestCount)
        } finally {
            response.close()
        }

        val tx = plugin.dump(1).single()
        assertTrue("respond-mock transaction must be flagged mocked", tx.mocked)
        assertEquals(204, tx.responseCode)
        // Recorded body string may be null or empty — both are acceptable; what
        // matters is no NPE surfaced while materialising the synthetic Response.
        assertNull("recorded responseBody is null for null-body mock", tx.responseBody)
    }

    private object NoOpHost : tech.devlens.ProbeHost {
        override val isConnected: Boolean = true
        override fun send(pluginId: String, payload: Map<String, Any?>) { /* no-op */ }
    }
}
