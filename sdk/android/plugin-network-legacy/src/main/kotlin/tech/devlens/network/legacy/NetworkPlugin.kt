@file:Suppress("DEPRECATION")

package tech.devlens.network.legacy

import okhttp3.Interceptor
import tech.devlens.Platform
import tech.devlens.ProbeHost
import tech.devlens.ProbePlugin
import tech.devlens.QueryRequest
import tech.devlens.network.NetworkConfig
import tech.devlens.network.okhttp.okHttpInterceptor

/**
 * Probe plugin facade — captures OkHttp network traffic.
 *
 * This class is a **deprecated source/binary-compat facade** preserved so legacy
 * consumers of the pre-0.4 `tech.devlens:plugin-network` artifact keep compiling
 * after the OkHttp decoupling. It delegates all behaviour to the neutral
 * [tech.devlens.network.NetworkPlugin] (transport-agnostic SPI from
 * `:plugin-network`) and the OkHttp adapter from `:plugin-network-okhttp`.
 *
 * ## Migrate to the neutral SPI
 * New code should depend on `tech.devlens:plugin-network` +
 * `tech.devlens:plugin-network-okhttp` directly and drop this facade:
 * ```kotlin
 * val network = tech.devlens.network.NetworkPlugin(
 *     tech.devlens.network.NetworkConfig(maxBodySize, bufferSize, sanitizers)
 * )
 * ```
 * This facade will be removed before 1.0.
 *
 * ## Setup (legacy, deprecated)
 * ```kotlin
 * val network = NetworkPlugin()
 *
 * Probe.install(
 *     Probe.Builder(this).plugin(network).build()
 * )
 *
 * val client = OkHttpClient.Builder()
 *     .addInterceptor(network.interceptor())  // add LAST for accurate capture
 *     .build()
 * ```
 *
 * @param maxBodySize Max request/response body size to capture. Default 1MB.
 * @param bufferSize  In-memory ring buffer size (number of transactions). Default 1000.
 * @param sanitizers  Rules applied to mask sensitive fields before sending to CLI. Default none.
 */
@Deprecated(
    "Use tech.devlens:plugin-network + tech.devlens:plugin-network-okhttp. This facade will be removed before 1.0.",
    ReplaceWith(
        "NetworkPlugin(NetworkConfig(maxBodySize, bufferSize, sanitizers))",
        "tech.devlens.network.NetworkPlugin",
        "tech.devlens.network.NetworkConfig"
    ),
    level = DeprecationLevel.WARNING
)
class NetworkPlugin @JvmOverloads constructor(
    maxBodySize: Long = 1024 * 1024L,
    bufferSize: Int = 1000,
    sanitizers: List<SanitizeRule> = emptyList()
) : ProbePlugin {

    private val delegate: tech.devlens.network.NetworkPlugin = tech.devlens.network.NetworkPlugin(
        NetworkConfig(maxBodySize = maxBodySize, bufferSize = bufferSize, sanitizers = sanitizers)
    )

    override val id: String get() = delegate.id
    override val displayName: String get() = delegate.displayName
    override val supportedPlatforms: Set<Platform> get() = delegate.supportedPlatforms

    override fun onAttach(host: ProbeHost) = delegate.onAttach(host)
    override fun onDetach() = delegate.onDetach()
    override fun onQuery(request: QueryRequest) = delegate.onQuery(request)

    /**
     * Returns an OkHttp [Interceptor] that captures requests through this plugin.
     *
     * @deprecated Use [tech.devlens.network.okhttp.okHttpInterceptor] (the extension
     *   on the neutral [tech.devlens.network.NetworkPlugin]) from
     *   `:plugin-network-okhttp`.
     */
    @Deprecated(
        "Use NetworkPlugin.okHttpInterceptor() from :plugin-network-okhttp",
        ReplaceWith(
            "delegate.okHttpInterceptor()",
            "tech.devlens.network.okhttp.okHttpInterceptor"
        ),
        level = DeprecationLevel.WARNING
    )
    fun interceptor(): Interceptor = delegate.okHttpInterceptor()

    /**
     * Returns the last [last] captured transactions from the in-memory ring buffer.
     * Thread-safe. Works even when not connected to CLI.
     *
     * **Privacy note:** returns unmasked data regardless of [sanitizers] configuration.
     * Do not pass the result to logging frameworks or crash reporters without your own masking.
     */
    fun dump(last: Int = 100): List<HttpTransaction> = delegate.dump(last)

    /** Clears the in-memory transaction buffer. */
    fun clearBuffer() = delegate.clearBuffer()
}
