package tech.devlens.network.okhttp

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import tech.devlens.network.NetworkPlugin
import tech.devlens.network.SanitizeRule
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared OkHttp adapter contract — exercised under both OkHttp 4.12 and 5.x via
 * the concrete subclasses [OkHttp4ContractTest] / [OkHttp5ContractTest].
 *
 * This base class wires up an OkHttp client through [NetworkPlugin.okHttpInterceptor]
 * and asserts the cross-version invariants:
 *  - GET/POST capture (method, url, body, size, status, response body/headers)
 *  - mock short-circuit does NOT hit the network
 *  - mock headers appear on the synthetic response
 *  - error mocks throw [IOException] and fill the transaction's `error` field
 *  - `mocked` flag flips correctly on mock vs. real traffic
 *  - sanitizers apply to mocked response bodies before forwarding to the host
 *  - concurrent rule mutations + parallel requests do not race or crash
 *
 * Subclasses provide the version-specific [MockWebServer] wrapper + helpers via
 * the abstract hooks below. Each subclass lives in its own source set
 * (`src/testOkhttp4` / `src/testOkhttp5`) and pins its own OkHttp + MockWebServer
 * artifacts; this base lives in plain `src/test` and uses NO MockWebServer type
 * directly so it compiles under either version.
 */
abstract class OkHttpAdapterContract {

    protected lateinit var networkPlugin: NetworkPlugin

    @Before
    open fun setUp() {
        networkPlugin = NetworkPlugin()
        // Attach a no-op host up-front so `onQuery` (setMock) is processed instead of
        // dropped — NetworkPlugin.onQuery returns early while `host == null`. Tests
        // that assert on forwarded payloads re-attach a capturing host AFTER seeding
        // rules via onQuery (see `mockedFlagTrueOnMock` / `sanitizersApplyToMockBodies`).
        networkPlugin.onAttach(NoOpProbeHost)
    }

    @After
    open fun tearDown() {
        tearDownServer()
    }

    // ── Version-specific hooks ─────────────────────────────────────────────────

    /** Starts the variant MockWebServer and returns its base URL (e.g. http://localhost:12345). */
    protected abstract fun startServer(): String

    /** Stops the variant MockWebServer. */
    protected abstract fun tearDownServer()

    /**
     * Enqueues a canned response on the variant MockWebServer.
     *
     * @param status HTTP status code.
     * @param body Response body string.
     * @param headers Response headers (name → single value).
     */
    protected abstract fun enqueueResponse(status: Int, body: String, headers: List<Pair<String, String>>)

    /** Returns the number of HTTP requests received by the variant MockWebServer. */
    protected abstract fun serverRequestCount(): Int

    /** Builds an OkHttpClient that includes the adapter interceptor. */
    protected abstract fun buildClient(): Any

    /**
     * Executes a synchronous GET with optional headers; returns (status, body, headerValuesByName).
     * Implemented per-variant so the request / response types come from the variant's okhttp.
     */
    protected abstract fun executeGet(
        client: Any,
        url: String,
        headers: List<Pair<String, String>> = emptyList()
    ): RawResponse

    /**
     * Executes a synchronous POST; returns (status, body, headerValuesByName).
     */
    protected abstract fun executePost(
        client: Any,
        url: String,
        body: String,
        contentType: String,
        headers: List<Pair<String, String>> = emptyList()
    ): RawResponse

    /** Lightweight response shape so this base class doesn't import okhttp types. */
    protected data class RawResponse(
        val status: Int,
        val body: String?,
        val headers: Map<String, List<String>>
    ) {
        fun header(name: String): String? = headers[name]?.firstOrNull()
    }

    // ── Contract tests ─────────────────────────────────────────────────────────

    @Test
    fun captureGet() {
        val baseUrl = startServer()
        enqueueResponse(status = 200, body = """{"id":1}""", headers = emptyList())

        executeGet(buildClient(), "$baseUrl/api/items").useSilently()

        val tx = networkPlugin.dump(1).single()
        assertEquals("GET", tx.method)
        assertTrue(tx.url.contains("/api/items"))
        assertEquals(200, tx.responseCode)
        assertEquals("""{"id":1}""", tx.responseBody)
        assertNull(tx.error)
        assertNotNull(tx.id)
        assertNotNull(tx.timestamp)
    }

    @Test
    fun capturePostBody() {
        val baseUrl = startServer()
        enqueueResponse(status = 201, body = "{}", headers = emptyList())
        val bodyContent = """{"name":"probe"}"""

        executePost(
            client = buildClient(),
            url = "$baseUrl/items",
            body = bodyContent,
            contentType = "application/json"
        ).useSilently()

        val tx = networkPlugin.dump(1).single()
        assertEquals("POST", tx.method)
        assertEquals(bodyContent, tx.requestBody)
        assertEquals(
            bodyContent.toByteArray(Charsets.UTF_8).size.toLong(),
            tx.requestSizeBytes
        )
        assertEquals(201, tx.responseCode)
    }

    @Test
    fun mockShortCircuitsNetwork() {
        val baseUrl = startServer()
        // Queue ZERO responses — a regression that wrongly calls chain.proceed()
        // against an empty MockWebServer queue would otherwise hang the suite.
        networkPlugin.onQuery(
            tech.devlens.QueryRequest(
                requestId = "q1",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "method" to "GET",
                    "url" to "/skip",
                    "status" to 200,
                    "body" to """{"mocked":true}"""
                )
            )
        )

        val response = executeGet(buildClient(), "$baseUrl/skip")

        assertEquals(200, response.status)
        assertEquals("""{"mocked":true}""", response.body)
        assertEquals(
            "Real network must NOT be hit on a mock match",
            0,
            serverRequestCount()
        )

        val tx = networkPlugin.dump(1).single()
        assertTrue("matched transaction must be flagged mocked", tx.mocked)
        assertEquals(200, tx.responseCode)
        assertEquals("""{"mocked":true}""", tx.responseBody)
        assertNull("error mock path not taken", tx.error)
    }

    @Test
    fun errorMockThrowsIOException() {
        val baseUrl = startServer()
        networkPlugin.onQuery(
            tech.devlens.QueryRequest(
                requestId = "q2",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "method" to "GET",
                    "url" to "/boom",
                    "error" to "simulated network failure"
                )
            )
        )

        var threw = false
        try {
            executeGet(buildClient(), "$baseUrl/boom")
            fail("Expected IOException for error mock")
        } catch (e: IOException) {
            threw = true
            assertEquals("simulated network failure", e.message)
        }
        assertTrue("IOException must be thrown for an error mock", threw)
        assertEquals(0, serverRequestCount())

        val tx = networkPlugin.dump(1).single()
        assertEquals("simulated network failure", tx.error)
        assertNull("responseCode must be null on an error mock", tx.responseCode)
        assertTrue("error-mock transaction must be flagged mocked", tx.mocked)
    }

    @Test
    fun mockHeadersPresent() {
        val baseUrl = startServer()
        networkPlugin.onQuery(
            tech.devlens.QueryRequest(
                requestId = "q3",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "method" to "GET",
                    "url" to "/hdr",
                    "status" to 200,
                    "body" to "ok",
                    "headers" to mapOf(
                        "X-Mock-A" to "1",
                        "Content-Type" to "text/plain"
                    )
                )
            )
        )

        val response = executeGet(buildClient(), "$baseUrl/hdr")
        assertEquals("1", response.header("X-Mock-A"))
        assertEquals("text/plain", response.header("Content-Type"))
        assertEquals(0, serverRequestCount())
    }

    @Test
    fun mockedFlagTrueOnMock() {
        val baseUrl = startServer()
        val host = TransactionCapturingHost()
        // Swap the no-op host from setUp() for a capturing one BEFORE seeding rules,
        // so onQuery is processed (host != null) and forwarded events are recorded.
        networkPlugin.onAttach(host)

        // Matched → mocked == true
        networkPlugin.onQuery(
            tech.devlens.QueryRequest(
                requestId = "q4",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "method" to "GET",
                    "url" to "/m",
                    "status" to 200,
                    "body" to "mocked-body"
                )
            )
        )
        executeGet(buildClient(), "$baseUrl/m").useSilently()

        // Non-matching → proceeds, mocked == false
        enqueueResponse(status = 200, body = "real", headers = emptyList())
        executeGet(buildClient(), "$baseUrl/other").useSilently()

        assertEquals(
            "two transaction events forwarded (acks filtered)",
            2,
            host.events.size
        )
        assertEquals(true, host.events[0]["mocked"])
        assertEquals(false, host.events[1]["mocked"])
    }

    @Test
    fun sanitizersApplyToMockBodies() {
        val sensitive = "leak@example.com"
        val plugin = NetworkPlugin(
            tech.devlens.network.NetworkConfig(sanitizers = listOf(SanitizeRule.EMAIL))
        )
        val host = TransactionCapturingHost()
        plugin.onAttach(host) // attach BEFORE onQuery so setMock is processed
        plugin.onQuery(
            tech.devlens.QueryRequest(
                requestId = "q5",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "url" to "/san",
                    "status" to 200,
                    "body" to """{"e":"$sensitive"}"""
                )
            )
        )

        // Swap the contract's plugin reference so capture goes through the sanitizer-enabled plugin.
        val previousPlugin = networkPlugin
        networkPlugin = plugin
        try {
            val baseUrl = startServer()
            val response = executeGet(buildClient(), "$baseUrl/san")
            val rawBody = response.body
            // The caller still receives the unmasked body from the synthetic Response.
            assertNotNull(rawBody)
            assertTrue(rawBody!!.contains(sensitive))
            assertEquals(0, serverRequestCount())

            assertEquals(
                "one mocked transaction forwarded (ack filtered)",
                1,
                host.events.size
            )
            val payload = host.events[0]
            assertEquals(true, payload["mocked"])
            val forwardedBody = payload["responseBody"] as String
            assertFalse(
                "forwarded mock body must not contain raw email: $forwardedBody",
                forwardedBody.contains(sensitive)
            )
            assertTrue(
                "forwarded mock body must contain EMAIL mask placeholder: $forwardedBody",
                forwardedBody.contains("[EMAIL-")
            )

            // The in-memory buffer retains the original (unmasked) body.
            val buffered = plugin.dump(1).single()
            assertTrue(
                "buffer keeps original mock body",
                buffered.responseBody!!.contains(sensitive)
            )
        } finally {
            networkPlugin = previousPlugin
        }
    }

    @Test
    fun concurrentRules() {
        val baseUrl = startServer()
        networkPlugin.onQuery(
            tech.devlens.QueryRequest(
                requestId = "q6",
                plugin = "network",
                method = "setMock",
                params = mapOf(
                    "url" to "/concurrent",
                    "status" to 200,
                    "body" to "ok"
                )
            )
        )

        val count = 5
        val client = buildClient()
        val executor = Executors.newFixedThreadPool(count + 1)
        val requestLatch = CountDownLatch(count)
        val errors = AtomicInteger(0)

        // Writer thread: mutates rules concurrently with the readers.
        val writerDone = CountDownLatch(1)
        executor.submit {
            try {
                repeat(20) { i ->
                    networkPlugin.onQuery(
                        tech.devlens.QueryRequest(
                            requestId = "w-$i",
                            plugin = "network",
                            method = "setMock",
                            params = mapOf(
                                "url" to "/concurrent",
                                "status" to 200,
                                "body" to "ok-$i"
                            )
                        )
                    )
                }
            } catch (t: Throwable) {
                errors.incrementAndGet()
            } finally {
                writerDone.countDown()
            }
        }

        repeat(count) { i ->
            executor.submit {
                try {
                    executeGet(client, "$baseUrl/concurrent/$i").useSilently()
                } catch (e: Exception) {
                    errors.incrementAndGet()
                } finally {
                    requestLatch.countDown()
                }
            }
        }

        assertTrue("requests timed out", requestLatch.await(15, TimeUnit.SECONDS))
        assertTrue("writer timed out", writerDone.await(15, TimeUnit.SECONDS))
        executor.shutdown()

        assertEquals("no request/writer errors expected", 0, errors.get())
        assertEquals(
            "mocked requests never hit the server",
            0,
            serverRequestCount()
        )

        val transactions = networkPlugin.dump(count + 1)
        assertEquals(count, transactions.size)
        assertTrue(
            "all concurrent transactions flagged mocked",
            transactions.all { it.mocked }
        )
        // Every transaction must have a unique id (no corruption).
        assertEquals(count, transactions.map { it.id }.toSet().size)
    }

    // ── Test doubles ───────────────────────────────────────────────────────────

    private object NoOpProbeHost : tech.devlens.ProbeHost {
        override val isConnected: Boolean = true
        override fun send(pluginId: String, payload: Map<String, Any?>) { /* no-op */ }
    }

    private class TransactionCapturingHost : tech.devlens.ProbeHost {
        val events = Collections.synchronizedList(mutableListOf<Map<String, Any?>>())
        override val isConnected: Boolean = true
        override fun send(pluginId: String, payload: Map<String, Any?>) {
            if (pluginId == "network" && "op" !in payload) events.add(payload)
        }
    }

    /** Discards the response body / closes any underlying connection silently. */
    protected abstract fun RawResponse.useSilently(): RawResponse
}
