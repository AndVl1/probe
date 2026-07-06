package tech.devlens.transport

import tech.devlens.QueryRequest

/**
 * Transport layer — responsible for the physical connection between the SDK and CLI.
 *
 * ## Reference implementation
 * - `WebSocketTransport` — lives in the separate `tech.devlens:transport-okhttp`
 *   artifact (OkHttp-based, connects over WebSocket `ws://`). It is no longer
 *   bundled with `:core`; consumers add the `transport-okhttp` dependency and
 *   pass a `WebSocketTransport` instance to `Probe.Builder.transport(...)`.
 *
 * ## Custom transports
 * Implement this interface to add alternative delivery mechanisms:
 * ```kotlin
 * class FileTransport(val file: File) : ProbeTransport {
 *     override fun connect() { /* open file */ }
 *     override fun send(pluginId: String, payload: Map<String, Any?>) { /* append */ }
 *     override fun disconnect() { /* close */ }
 *     override val isConnected = true
 * }
 * ```
 */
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
     * Installs a handler for inbound queries from the CLI. The handler is invoked
     * on the transport's receive thread — implementations/callers must not block
     * it (see [tech.devlens.ProbePlugin.onQuery]). Pass `null` to clear.
     *
     * Default implementation is a no-op: transports without an inbound path (or
     * custom transports that do not support queries) are unaffected.
     */
    fun setInboundQueryHandler(handler: ((QueryRequest) -> Unit)?) {}
}
