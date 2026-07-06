package tech.devlens.network.okhttp.okhttp4

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import tech.devlens.network.NetworkPlugin
import tech.devlens.network.okhttp.OkHttpAdapterContract
import tech.devlens.network.okhttp.okHttpInterceptor
import java.util.concurrent.TimeUnit

/**
 * OkHttp 4.12 concrete variant of [OkHttpAdapterContract].
 *
 * This fixture module pins OkHttp + mockwebserver to 4.12.0. Uses 4.x API
 * (the old `okhttp3.mockwebserver` package) freely — test-only.
 *
 * Compatibility note: 4.x has no `okhttp3.OkHttp.VERSION` constant equivalent
 * to 5.x's, so we skip the version sanity-check test here (the variant's
 * compile-time resolution of `okhttp3.mockwebserver.MockWebServer` from the
 * old package already proves we're on 4.x).
 */
class OkHttp4ContractTest : OkHttpAdapterContract() {

    private lateinit var server: MockWebServer

    override fun startServer(): String {
        server = MockWebServer()
        server.start()
        return server.url("/").toString().trimEnd('/')
    }

    override fun tearDownServer() {
        if (::server.isInitialized) server.shutdown()
    }

    override fun enqueueResponse(status: Int, body: String, headers: List<Pair<String, String>>) {
        val response = MockResponse()
            .setResponseCode(status)
            .setBody(body)
        headers.forEach { (k, v) -> response.addHeader(k, v) }
        server.enqueue(response)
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
        val headerMap = flattenHeaders(response.headers)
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
            .post(body.toRequestBody(contentType.toMediaTypeOrNull()))
            .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
            .build()
        val response = (client as OkHttpClient).newCall(request).execute()
        val respBody = response.body?.string()
        val headerMap = flattenHeaders(response.headers)
        return RawResponse(response.code, respBody, headerMap).also { response.close() }
    }

    override fun RawResponse.useSilently(): RawResponse = this

    // 4.x Headers has no `toMultimap()` extension; flatten via the index iterator.
    private fun flattenHeaders(headers: okhttp3.Headers): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (i in 0 until headers.size) {
            val name = headers.name(i)
            out.getOrPut(name) { mutableListOf() }.add(headers.value(i))
        }
        return out
    }
}
