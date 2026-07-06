package tech.devlens.network.okhttp

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import tech.devlens.network.NetworkPlugin
import java.util.concurrent.TimeUnit

/**
 * OkHttp 5.x concrete variant of [OkHttpAdapterContract].
 *
 * This is the default `src/test` (the version catalog pins OkHttp to 5.4.0 via
 * `libs.mockwebserver` = `mockwebserver3-junit4:5.4.0`). The 4.12 variant runs
 * in the sibling fixture module `:plugin-network-okhttp-okhttp4-tests` and
 * exercises the same contract against pinned 4.x artifacts.
 *
 * Test-only — uses 5.x API (`toMediaType()`, `mockwebserver3` package) freely.
 */
class OkHttp5ContractTest : OkHttpAdapterContract() {

    private lateinit var server: MockWebServer

    override fun startServer(): String {
        server = MockWebServer()
        server.start()
        return server.url("/").toString().trimEnd('/')
    }

    override fun tearDownServer() {
        if (::server.isInitialized) server.close()
    }

    override fun enqueueResponse(status: Int, body: String, headers: List<Pair<String, String>>) {
        val builder = MockResponse.Builder().code(status).body(body)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        server.enqueue(builder.build())
    }

    override fun serverRequestCount(): Int = server.requestCount

    override fun buildClient(plugin: NetworkPlugin): Any =
        OkHttpClient.Builder()
            .addInterceptor(plugin.okHttpInterceptor())
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

    override fun executeGet(
        client: Any,
        url: String,
        headers: List<Pair<String, String>>
    ): RawResponse {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        val response = (client as OkHttpClient).newCall(builder.build()).execute()
        val body = response.body?.string()
        val headerMap = response.headers.toMultimap()
        return RawResponse(response.code, body, headerMap).also { response.close() }
    }

    override fun executePost(
        client: Any,
        url: String,
        body: String,
        contentType: String,
        headers: List<Pair<String, String>>
    ): RawResponse {
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(contentType.toMediaType()))
            .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
            .build()
        val response = (client as OkHttpClient).newCall(request).execute()
        val respBody = response.body?.string()
        val headerMap = response.headers.toMultimap()
        return RawResponse(response.code, respBody, headerMap).also { response.close() }
    }

    override fun RawResponse.useSilently(): RawResponse {
        // Body was already read into RawResponse.body in executeGet/executePost; nothing to close.
        assertNotNull("response should have been captured", this)
        return this
    }

    // Sanity check — keep the variant identifier visible in test reports.
    // M2: assert the major version with a range check rather than a hard-coded
    // patch version. The fixture module pins OkHttp via the version catalog
    // (currently 5.4.0); hard-coding "5.4.0" makes this test brittle to a
    // patch bump (5.4.1, 5.5.0) without adding any real coverage — the
    // variant's compile-time resolution of `mockwebserver3.*` already proves
    // the 5.x line is on the classpath.
    @org.junit.Test
    fun okhttpVersionIs5x() {
        assertTrue(
            "expected OkHttp 5.x on the 5.x variant classpath, got ${okhttp3.OkHttp.VERSION}",
            okhttp3.OkHttp.VERSION.startsWith("5.")
        )
    }
}
