# Custom Probe transport (non-OkHttp WebSocket)

How to deliver DevLens SDK events to the CLI over a transport that is **not**
OkHttp's WebSocket.

> If you're using OkHttp, stop here — `tech.devlens:transport-okhttp` ships a
> production WebSocket transport. See the [Integration guide](./integration-guide.md).

## Why this doc exists

DevLens 0.5 split the SDK core from the transport. `:core` defines the SPI
(`ProbeTransport`); `:transport-okhttp` is the reference implementation. The
two are wired together at app startup:

```kotlin
Probe.Builder(context)
    .transport(WebSocketTransport(serverUrl, appPackage))  // ← plug in here
    .plugin(NetworkPlugin())
    .build()
```

A custom transport replaces the line above with your own `ProbeTransport`. The
rest of the SDK is unaware.

## The `ProbeTransport` interface

Lives in `:core` (`tech.devlens.transport.ProbeTransport`):

```kotlin
interface ProbeTransport {
    /** Initiates connection. May reconnect automatically on failure. */
    fun connect()

    /**
     * Sends a plugin event. Must be non-blocking — implementations should
     * queue internally if the connection is not yet ready.
     */
    fun send(pluginId: String, payload: Map<String, Any?>)

    /** Closes the connection and releases resources. */
    fun disconnect()

    /** Whether the transport is currently connected. */
    val isConnected: Boolean

    /**
     * Installs a handler for inbound queries from the CLI. The handler is
     * invoked on the transport's receive thread — implementations/callers must
     * not block it. Pass `null` to clear.
     *
     * Default implementation is a no-op: transports without an inbound path
     * (or custom transports that do not support queries) are unaffected.
     */
    fun setInboundQueryHandler(handler: ((QueryRequest) -> Unit)?) {}
}
```

Five members. Two are non-trivial.

## When you'd write a custom transport

- You target a platform OkHttp's WebSocket doesn't run on (embedded, custom
  RTOS, a JDK without `okhttp3.OkHttpClient`).
- You already ship a different WebSocket client (Ktor's `DefaultClientWebSocketSession`,
  Scarlet, Tyrus, `Java-WebSocket`, a native engine) and don't want a second
  one on your classpath.
- You want to deliver over a non-WebSocket transport — Unix domain socket,
  `java.util.logging`, an in-process ring buffer, a file for offline analysis,
  an in-memory test sink. The SPI doesn't care.

## Reference implementation

`tech.devlens:transport-okhttp`'s `WebSocketTransport` (one file, ~250 lines
including extensive kdoc) is the working proof. It is the most readable place
to start — it shows the full real-world contract:

- **Threading model.** A dedicated sender thread drains a bounded
  `LinkedBlockingDeque<String>(500)` (drop-oldest when full). `send()` is
  non-blocking — appends to the deque and returns immediately.
- **Pre-connect buffering.** Messages enqueued before `onOpen` fire are held
  in the deque and drained in FIFO order once connected. A connect gate in the
  sender thread enforces this; a naive "poll and drop" loses plugins' attach-
  time emissions.
- **Auto-reconnect.** Failures schedule a reconnect via a
  `ScheduledThreadPoolExecutor` (never block the WebSocket library's threads).
  Default delay 3s, infinite retries.
- **`setInboundQueryHandler`.** Receives parsed `QueryRequest` frames from the
  CLI. Stored `@Volatile`; invoked on the WebSocket library's dispatch thread.
  Parse defensively so a malformed frame never crashes that thread.

Read it: `sdk/android/transport-okhttp/src/main/kotlin/tech/devlens/transport/okhttp/WebSocketTransport.kt`.

## `setInboundQueryHandler` contract

This is the only member with a non-obvious contract. Read it carefully.

- The handler receives a parsed `QueryRequest` (a CLI→SDK query frame). The SDK
  core uses it to route query/response traffic — for example, the network
  plugin's mock-rule management (`setMock`, `listMocks`, …) flows through this
  path.
- The handler runs **on your transport's receive thread**. Implementations and
  upstream callers must not block it (the architecture invariant is: plugins'
  `onQuery` self-dispatch async; they don't block the receive thread either).
- If your transport has no inbound path (e.g. a fire-and-forget file logger),
  leave the default no-op. The SDK degrades gracefully — `setInboundQueryHandler`
  won't be exercised, query/response features just won't work. Push events
  (`hello`, plugin `event` envelopes) are unaffected.
- The handler can be replaced or cleared (called with `null`) at any time. The
  SDK core calls it on `start()` and on `stop()`.

The reference impl shows defensive parsing: any throwable inside the parse
block is caught and logged — a malformed frame must never crash the receive
thread.

## Minimal custom transport — in-memory

A useful pattern for tests and local debugging:

```kotlin
class InMemoryTransport : ProbeTransport {
    private val sink = mutableListOf<String>()
    private var handler: ((QueryRequest) -> Unit)? = null
    @Volatile private var connected = false

    override val isConnected: Boolean get() = connected

    override fun connect() { connected = true }
    override fun disconnect() { connected = false }

    override fun send(pluginId: String, payload: Map<String, Any?>) {
        // Real transports JSON-serialise the envelope; for an in-memory sink
        // the raw payload map is fine.
        sink += "$pluginId → $payload"
    }

    override fun setInboundQueryHandler(handler: ((QueryRequest) -> Unit)?) {
        this.handler = handler
    }

    /** Test accessor: everything the SDK pushed since connect(). */
    fun emitted(): List<String> = sink.toList()

    /** Test helper: feed a parsed query frame back to the SDK. */
    fun simulateInbound(request: QueryRequest) {
        handler?.invoke(request)
    }
}
```

Usage:

```kotlin
val transport = InMemoryTransport()
Probe.install(
    Probe.Builder(context)
        .transport(transport)
        .plugin(NetworkPlugin())
        .build()
)
// ... exercise app ...
transport.emitted().forEach { println(it) }
```

## Injection via `Probe.Builder.transport(...)`

`Probe.Builder` requires `transport(...)` — there is no default. The build
fails with a clear error if you forget. This was deliberate in 0.5: the bundled
`WebSocketTransport` was extracted to its own artifact (`:transport-okhttp`)
so consumers who don't need it (custom transport, test sinks) don't pay the
OkHttp dependency cost.

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Probe.install(
                Probe.Builder(this)
                    .transport(MyCustomTransport(...))
                    .plugin(NetworkPlugin())
                    .build()
            )
        }
    }
}
```

## See also

- [Custom transport adapter](./custom-transport-adapter.md) — distinct concern:
  how to capture HTTP traffic into a `NetworkPlugin` from a non-OkHttp HTTP
  client (an interceptor adapter, not a WebSocket transport).
- [Integration guide](./integration-guide.md) — top-level setup.
- `sdk/android/core/src/main/kotlin/tech/devlens/transport/ProbeTransport.kt` —
  the SPI source.
- `sdk/android/transport-okhttp/src/main/kotlin/tech/devlens/transport/okhttp/WebSocketTransport.kt` —
  reference implementation.
