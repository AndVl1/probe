package tech.devlens

import android.util.Log
import tech.devlens.transport.ProbeTransport

private const val TAG = "Probe"

/**
 * Probe — plugin-based mobile app inspector.
 *
 * Connects to the Probe CLI tool running on your development machine and
 * forwards data from registered plugins in real-time.
 *
 * The transport (the physical SDK ↔ CLI connection) is supplied explicitly via
 * [Builder.transport]. The reference implementation, `WebSocketTransport`, lives
 * in the separate `tech.devlens:transport-okhttp` artifact — add it as a
 * dependency and pass an instance to [Builder.transport].
 *
 * ## Setup (Application.onCreate)
 * ```kotlin
 * val networkPlugin = NetworkPlugin()
 *
 * Probe.install(
 *     Probe.Builder(this)
 *         // tech.devlens:transport-okhttp must be on the classpath.
 *         // Use adb reverse tcp:8484 tcp:8484 for a physical device.
 *         .transport(WebSocketTransport(
 *             serverUrl = "ws://localhost:8484",
 *             appPackage = packageName,
 *         ))
 *         .plugin(networkPlugin)
 *         // .plugin(DatabasePlugin(db))
 *         // .plugin(PreferencesPlugin())
 *         // .plugin(LayoutPlugin())
 *         .build()
 * )
 * ```
 *
 * ## Platforms
 * - Android: `WebSocketTransport` (in `:transport-okhttp`) over `adb reverse` or LAN
 * - iOS: see `sdk/ios/` (Swift Package)
 * - Flutter: see `sdk/flutter/` (Dart package)
 * - AuroraOS: see `sdk/aurora/`
 */
class Probe private constructor(
    private val transport: ProbeTransport,
    private val plugins: List<ProbePlugin>
) : ProbeHost {

    override val isConnected: Boolean get() = transport.isConnected

    override fun send(pluginId: String, payload: Map<String, Any?>) {
        transport.send(pluginId, payload)
    }

    /** Plugins keyed by [ProbePlugin.id] for inbound query routing. */
    private val pluginsById: Map<String, ProbePlugin> by lazy {
        plugins.associateBy { it.id }
    }

    private fun start() {
        // Wire the inbound (CLI → SDK) query path through the transport SPI.
        // ProbeTransport.setInboundQueryHandler has a no-op default, so transports
        // without an inbound path are unaffected.
        transport.setInboundQueryHandler(::handleInbound)
        transport.connect()
        plugins.forEach { it.onAttach(this) }
    }

    private fun stop() {
        plugins.forEach { it.onDetach() }
        transport.setInboundQueryHandler(null)
        transport.disconnect()
    }

    /**
     * Routes an inbound [QueryRequest] (delivered on the transport thread) to the
     * matching plugin's [ProbePlugin.onQuery]. Unknown plugins get an
     * `unknown_plugin` error response so the CLI's pending request never hangs.
     */
    private fun handleInbound(request: QueryRequest) {
        val plugin = pluginsById[request.plugin]
        if (plugin != null) {
            plugin.onQuery(request) // plugin self-dispatches async + responds via send()
        } else {
            Log.w(TAG, "Query for unknown plugin '${request.plugin}'")
            send(
                request.plugin,
                QueryResult.Error(
                    requestId = request.requestId,
                    code = "unknown_plugin",
                    message = "No plugin registered for id '${request.plugin}'"
                ).toPayload()
            )
        }
    }

    // ── Builder ─────────────────────────────────────────────────────────────

    class Builder(private val appContext: android.content.Context) {
        private var transport: ProbeTransport? = null
        private val plugins: MutableList<ProbePlugin> = mutableListOf()

        /**
         * Transport implementation to use. Required — there is no default.
         *
         * The reference WebSocket implementation (`WebSocketTransport`) ships in
         * the separate `tech.devlens:transport-okhttp` artifact. Add it to your
         * dependencies and pass an instance here:
         * ```kotlin
         * .transport(WebSocketTransport(serverUrl = "ws://localhost:8484", appPackage = packageName))
         * ```
         * Custom transports implement [ProbeTransport].
         */
        fun transport(transport: ProbeTransport) = apply { this.transport = transport }

        /** Register a plugin. Plugins receive events in registration order. */
        fun plugin(plugin: ProbePlugin) = apply { plugins.add(plugin) }

        fun build(): Probe {
            val resolvedTransport = transport ?: error(
                "Probe.Builder.transport(...) is required. Add tech.devlens:transport-okhttp " +
                    "and pass WebSocketTransport via .transport(...)."
            )
            return Probe(resolvedTransport, plugins.toList())
        }
    }

    // ── Companion (global singleton) ─────────────────────────────────────────

    companion object {
        /**
         * Minimum CLI (Rust server) version this SDK is known to work against.
         * Sent as a top-level `minCliVersion` field in the `hello` handshake so
         * the CLI can warn / reject when an older server is paired with a newer
         * SDK that relies on protocol features it doesn't yet speak. Bump only
         * on a protocol-breaking SDK release.
         */
        const val MIN_CLI_VERSION: String = "0.3.0"

        @Volatile
        private var instance: Probe? = null

        /** Install Probe as a global singleton and start all plugins. */
        fun install(probe: Probe) {
            instance?.stop()
            instance = probe
            probe.start()
        }

        /** Returns the active [ProbeHost], or null if not installed. */
        fun host(): ProbeHost? = instance

        /** Stop all plugins and disconnect. */
        fun uninstall() {
            instance?.stop()
            instance = null
        }
    }
}
