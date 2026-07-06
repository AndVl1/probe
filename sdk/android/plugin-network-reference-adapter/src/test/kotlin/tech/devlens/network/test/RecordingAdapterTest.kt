package tech.devlens.network.test

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tech.devlens.ProbeHost
import tech.devlens.QueryRequest
import tech.devlens.network.NetworkPlugin

/**
 * Exercises [RecordingAdapter] against a real [NetworkPlugin] with mock rules
 * configured via the plugin's public query API.
 *
 * Proves the neutral SPI (`MockEngine.resolve` + `NetworkPlugin.record`) drives
 * a third-party adapter end-to-end at runtime, not just at compile time.
 *
 * Uses ONLY public API: [NetworkPlugin.mockEngine], [NetworkPlugin.record]
 * (via the adapter), [NetworkPlugin.onQuery] (to seed rules), [NetworkPlugin.dump]
 * (to assert buffer state), [NetworkPlugin.onAttach]/[NetworkPlugin.onDetach].
 */
class RecordingAdapterTest {

    private lateinit var plugin: NetworkPlugin
    private lateinit var adapter: RecordingAdapter

    @Before
    fun setUp() {
        plugin = NetworkPlugin()
        // onQuery early-returns when no host is attached, so wire a capturing
        // host that discards the query acks — the tests only inspect the buffer.
        plugin.onAttach(CapturingHost)
        adapter = RecordingAdapter(plugin)
    }

    @After
    fun tearDown() {
        plugin.onDetach()
    }

    @Test
    fun `respond mock rule records mocked transaction with response fields`() {
        plugin.onQuery(
            QueryRequest(
                requestId = "q-1",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "url" to "/api/test",
                    "status" to 200,
                    "reason" to "OK",
                    "body" to """{"ok":true}"""
                )
            )
        )

        val tx = adapter.execute("GET", "https://example.com/api/test")

        assertNotNull(tx)
        val recorded = tx!!
        assertTrue("respond-mock transaction must be flagged mocked", recorded.mocked)
        assertEquals("GET", recorded.method)
        assertEquals("https://example.com/api/test", recorded.url)
        assertEquals(200, recorded.responseCode)
        assertEquals("OK", recorded.responseMessage)
        assertEquals("""{"ok":true}""", recorded.responseBody)

        val buffered = plugin.dump()
        assertEquals("adapter must have recorded exactly one transaction", 1, buffered.size)
        assertTrue(buffered.first().mocked)
    }

    @Test
    fun `fail mock rule records mocked transaction with error`() {
        plugin.onQuery(
            QueryRequest(
                requestId = "q-2",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "url" to "/api/fail",
                    "error" to "connection refused"
                )
            )
        )

        val tx = adapter.execute("POST", "https://example.com/api/fail")

        assertNotNull(tx)
        val recorded = tx!!
        assertTrue("fail-mock transaction must be flagged mocked", recorded.mocked)
        assertEquals("connection refused", recorded.error)
        assertNull("fail-mock has no HTTP response", recorded.responseCode)

        assertEquals(1, plugin.dump().size)
    }

    @Test
    fun `pass records nothing when no rule matches`() {
        val tx = adapter.execute("GET", "https://example.com/no-rule")

        assertNull("Pass decision records nothing", tx)
        assertEquals("buffer stays empty on Pass", 0, plugin.dump().size)
    }

    @Test
    fun `respond mock headers are collapsed onto the recorded transaction`() {
        plugin.onQuery(
            QueryRequest(
                requestId = "q-3",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "url" to "/api/headers",
                    "status" to 204,
                    "headers" to mapOf("X-Mock" to "yes", "Content-Type" to "application/json")
                )
            )
        )

        val tx = adapter.execute("GET", "https://example.com/api/headers")

        assertNotNull(tx)
        val recorded = tx!!
        assertEquals(204, recorded.responseCode)
        assertEquals("yes", recorded.responseHeaders["X-Mock"])
        assertEquals("application/json", recorded.responseHeaders["Content-Type"])
    }

    /**
     * Multimap request headers round-trip (edge case from QA pass).
     *
     * `MockRequest.headers` is a multimap (`Map<String, List<String>>`) per the
     * SPI contract; `HttpTransaction.requestHeaders` is the collapsed
     * `Map<String, String>` shape used by the wire payload. A request carrying
     * multiple values for the same header name must round-trip through the
     * reference adapter and surface on the recorded transaction as a
     * comma-joined single string — matching the OkHttp adapter's
     * `flattenHeaders` join policy (so CLI-side rendering stays consistent
     * across transports).
     */
    @Test
    fun `multimap request headers are collapsed onto the recorded transaction`() {
        plugin.onQuery(
            QueryRequest(
                requestId = "q-multimap",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "url" to "/api/multi",
                    "status" to 200,
                    "body" to "ok"
                )
            )
        )

        val tx = adapter.execute(
            method = "GET",
            url = "https://example.com/api/multi",
            headers = mapOf(
                "Accept" to listOf("application/json", "application/xml"),
                "X-Trace" to listOf("abc")
            )
        )

        assertNotNull(tx)
        val recorded = tx!!
        assertEquals(
            "multiple Accept values must be collapsed to comma-joined string",
            "application/json, application/xml",
            recorded.requestHeaders["Accept"]
        )
        assertEquals(
            "single-value header is unchanged through collapse",
            "abc",
            recorded.requestHeaders["X-Trace"]
        )
    }

    /** Minimal ProbeHost: discards sends; only satisfies onQuery's host guard. */
    private object CapturingHost : ProbeHost {
        override val isConnected: Boolean = true
        override fun send(pluginId: String, payload: Map<String, Any?>) {
            // Discard — assertions inspect plugin.dump(), not CLI delivery.
        }
    }
}
