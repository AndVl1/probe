# Custom transport adapter (non-OkHttp HTTP clients)

How to wire DevLens network capture into an HTTP client that is **not** OkHttp
(Ktor, Knet, Cronet, `HttpURLConnection`, a custom native client, …).

> If you're using OkHttp, stop here — `tech.devlens:plugin-network-okhttp` already
> does all of this. See the [Integration guide](./integration-guide.md).

## Why this doc exists

DevLens 0.5 split the network plugin into three pieces:

| Module | What it is |
|---|---|
| `tech.devlens:plugin-network` | **Neutral.** Defines the SPI (`MockRequest`, `MockDecision`, `MockEngine`), the recording buffer, the mock-rule store, the wire protocol. No HTTP-client dependency. |
| `tech.devlens:plugin-network-okhttp` | The OkHttp adapter — an `Interceptor` that calls into the neutral SPI. Reference implementation. |
| `tech.devlens:plugin-network-legacy` | Deprecated source-compat facade over the pre-0.4 bundled plugin. Don't use for new integrations. |

This doc covers how to write **your own** `:plugin-network-okhttp` equivalent
for the HTTP client you happen to ship.

## The contract (three steps)

Every captured outbound call goes through this pipeline:

```
your client's outgoing call
        │
        ▼
┌─────────────────────────────────────────────────────┐
│ 1. Build a MockRequest(method, url, headers, body)  │  ← neutral type
└─────────────────────────────────────────────────────┘
        │
        ▼
┌─────────────────────────────────────────────────────┐
│ 2. plugin.mockEngine().resolve(mockRequest)         │  ← returns MockDecision
└─────────────────────────────────────────────────────┘
        │
        ├── Pass    → do the real network call,
        │             record HttpTransaction(mocked = false)
        │
        ├── Respond → synthesise the native response from decision fields,
        │             record HttpTransaction(mocked = true)
        │
        └── Fail    → throw/return your client's native IO error,
                      record HttpTransaction(mocked = true, error = decision.message)
```

That's the whole adapter contract.

## What `:plugin-network` gives you

These are the public types you build on (all in package `tech.devlens.network`):

| Type | Role |
|---|---|
| `NetworkPlugin` | Holds the recording buffer + the mock engine + the rule store. You construct one per `Probe` instance. `record(...)` pushes a captured transaction; `mockEngine()` returns the SPI you consult before each call. |
| `MockRequest` | Neutral description of an outbound request: `method`, `url`, `headers: Map<String, List<String>>` (multimap — RFC 7230 allows repeats), `body: ByteArray?` (raw, binary-safe). |
| `MockDecision` | Sealed interface. Three variants: `Pass` (no rule matched), `Respond(status, reason, headers, body)` (synthesise this response), `Fail(message)` (fail with this error). |
| `MockEngine` | `fun resolve(request: MockRequest): MockDecision`. You don't implement this — you obtain the engine from `plugin.mockEngine()`. |
| `HttpTransaction` | The captured-event type you `plugin.record(...))` after each call. |
| `HttpReasonPhrase` | Helper: `HttpReasonPhrase.forStatus(code)` returns the standard reason phrase for a status code (handy when synthesising responses). |

## What you implement

A single class — call it `<YourClient>Adapter` — that:

1. Sits in your HTTP client's request pipeline (an interceptor, a plugin, a wrapper — whatever the client calls it).
2. For each outgoing request:
   - Builds a `MockRequest` from the client's native request type.
   - Asks `plugin.mockEngine().resolve(mockRequest)`.
   - Materialises the decision into the client's native response/error type.
   - Records an `HttpTransaction` (regardless of branch — capture is the point).
3. Exposes a constructor or factory taking the `NetworkPlugin`.

You **do not**:
- Implement `MockEngine` yourself — the plugin already owns it.
- Touch any `internal` API.
- Depend on OkHttp.

## Minimal pseudo-Ktor example

```kotlin
package com.example.devlens.ktor

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpClientPlugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpSendPipeline
import io.ktor.client.statement.HttpReceivePipeline
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpProtocolVersion
import io.ktor.util.KtorDsl
import tech.devlens.network.HttpReasonPhrase
import tech.devlens.network.HttpTransaction
import tech.devlens.network.MockDecision
import tech.devlens.network.MockRequest
import tech.devlens.network.NetworkPlugin
import java.io.IOException
import java.util.UUID

class KtorNetworkPlugin(private val plugin: NetworkPlugin) {

    @KtorDsl
    class Config {
        var plugin: NetworkPlugin? = null
    }

    companion object Plugin : HttpClientPlugin<Config, KtorNetworkPlugin> {
        override val key = AttributeKey<KtorNetworkPlugin>("DevLensKtorNetworkPlugin")

        override fun prepare(block: Config.() -> Unit): KtorNetworkPlugin {
            val config = Config().apply(block)
            return KtorNetworkPlugin(
                config.plugin ?: error("DevLens: NetworkPlugin is required")
            )
        }

        override fun install(plugin: KtorNetworkPlugin, scope: HttpClient) {
            // Phase 1 — INTERCEPT before the request goes out.
            scope.sendPipeline.intercept(HttpSendPipeline.State) {
                val startTime = System.currentTimeMillis()
                val builder = context

                // Read the outgoing body once (it's a one-shot pipe).
                val requestBodyBytes = builder.body.toByteArray()

                val mockRequest = MockRequest(
                    method = builder.method.value,
                    url = builder.url.buildString(),
                    headers = builder.headers.build().toMultimap(),
                    body = requestBodyBytes
                )

                when (val decision = plugin.plugin.mockEngine().resolve(mockRequest)) {
                    is MockDecision.Pass -> {
                        // Proceed with the real call; capture happens in the
                        // receive pipeline below.
                        proceedWith(subject)
                    }
                    is MockDecision.Respond -> {
                        val durationMs = System.currentTimeMillis() - startTime
                        plugin.plugin.record(
                            HttpTransaction(
                                id = UUID.randomUUID().toString(),
                                timestamp = startTime,
                                method = builder.method.value,
                                url = builder.url.buildString(),
                                requestHeaders = builder.headers.build().flatten(),
                                requestBody = requestBodyBytes?.toString(Charsets.UTF_8),
                                requestSizeBytes = requestBodyBytes?.size?.toLong() ?: 0L,
                                responseCode = decision.status,
                                responseMessage = decision.reason
                                    ?: HttpReasonPhrase.forStatus(decision.status),
                                responseHeaders = decision.headers.flatten(),
                                responseBody = decision.body?.toString(Charsets.UTF_8),
                                responseSizeBytes = decision.body?.size?.toLong() ?: 0L,
                                durationMs = durationMs,
                                error = null,
                                mocked = true
                            )
                        )
                        // Synthesize a ktor HttpResponse from the decision
                        // (left as an exercise — every ktor version does this
                        //  slightly differently; see HttpResponseBuilder source.)
                        finishSyntheticResponse(buildSyntheticResponse(decision))
                    }
                    is MockDecision.Fail -> {
                        val durationMs = System.currentTimeMillis() - startTime
                        plugin.plugin.record(
                            HttpTransaction(
                                id = UUID.randomUUID().toString(),
                                timestamp = startTime,
                                method = builder.method.value,
                                url = builder.url.buildString(),
                                requestHeaders = builder.headers.build().flatten(),
                                requestBody = requestBodyBytes?.toString(Charsets.UTF_8),
                                requestSizeBytes = requestBodyBytes?.size?.toLong() ?: 0L,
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
                }
            }

            // Phase 2 — CAPTURE the real response (only reached on MockDecision.Pass).
            scope.receivePipeline.intercept(HttpReceivePipeline.After) {
                val response = subject.response as HttpResponse
                val startTime = response.request.attributes[StartTimeKey]
                val durationMs = System.currentTimeMillis() - startTime
                val rawBytes = response.readRawBytes()

                plugin.plugin.record(
                    HttpTransaction(
                        id = UUID.randomUUID().toString(),
                        timestamp = startTime,
                        method = response.request.method.value,
                        url = response.request.url.toString(),
                        requestHeaders = response.request.headers.flatten(),
                        requestBody = null,  // already drained in send pipeline
                        requestSizeBytes = 0L,
                        responseCode = response.status.value,
                        responseMessage = response.status.description,
                        responseHeaders = response.headers.flatten(),
                        responseBody = rawBytes?.toString(Charsets.UTF_8),
                        responseSizeBytes = rawBytes?.size?.toLong(),
                        durationMs = durationMs,
                        error = null,
                        mocked = false
                    )
                )
                proceedWith(it)
            }
        }

        private fun Headers.flatten(): Map<String, String> =
            entries().associate { it.key to it.value.joinToString(", ") }

        private fun Map<String, List<String>>.flatten(): Map<String, String> =
            mapValues { (_, v) -> v.joinToString(", ") }
    }
}

// Usage:
//
// val client = HttpClient {
//     install(KtorNetworkPlugin.Plugin) {
//         plugin = myDevLensNetworkPlugin
//     }
// }
```

(Real Ktor has more edge cases — multi-byte content, streaming bodies, response
peeking without consuming — but the SPI flow is exactly what's above.)

## Working proof

The `:plugin-network-reference-adapter` module in this repo (`sdk/android/
plugin-network-reference-adapter/`) is a 95-line adapter that records mocked
transactions into a `NetworkPlugin` from a synthetic client with no HTTP stack
at all. It's used by the contract test suite to prove the SPI is usable from
outside the `:plugin-network` module without `internal` access.

If you can read that file and your client's interceptor API is documented, you
have everything you need.

## What you DON'T get from a non-OkHttp adapter

- **Mock-rule management queries.** The CLI's `setMock` / `listMocks` / etc.
  flow over the existing query/response path on `NetworkPlugin.onQuery` — that
  works regardless of adapter. Mock rules fire via `MockEngine.resolve` and
  short-circuit in your adapter's pipeline.
- **Auto-config of sanitizers.** The neutral plugin accepts `SanitizeRule`s in
  its `NetworkConfig`; they apply during `record`. No adapter work needed.
- **Buffer access.** `plugin.dump(limit)` reads the buffer directly. Adapter-
  independent.

## See also

- [Custom probe transport](./custom-probe-transport.md) — for non-OkHttp
  WebSocket SDK↔CLI transports (a separate concern from the HTTP adapter above).
- [Integration guide](./integration-guide.md) — top-level Android setup.
- [OkHttp 4 vs 5](./okhttp-4-vs-5.md) — version compat (relevant if you target
  both OkHttp lines from your adapter; otherwise ignore).
