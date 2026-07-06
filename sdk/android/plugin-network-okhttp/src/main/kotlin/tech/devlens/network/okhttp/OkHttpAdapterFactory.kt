@file:JvmName("OkHttpAdapterFactory")

package tech.devlens.network.okhttp

import okhttp3.Interceptor
import tech.devlens.network.NetworkPlugin

/**
 * Returns an OkHttp [Interceptor] that captures traffic from this [NetworkPlugin]
 * into the neutral buffer and short-circuits requests matching the plugin's
 * mock rules.
 *
 * Reads naturally at call sites:
 * ```kotlin
 * val network = NetworkPlugin()
 * val client = OkHttpClient.Builder()
 *     .addInterceptor(network.okHttpInterceptor())
 *     .build()
 * ```
 *
 * The interceptor delegates all mock resolution to the plugin's neutral
 * [tech.devlens.network.MockEngine]; this factory is a thin constructor so OkHttp
 * users don't need to know about [OkHttpNetworkInterceptor] by name.
 *
 * ## Body-size cap source (H4)
 * The default `maxBodySize` reads from this plugin's [NetworkPlugin.maxBodySize]
 * (i.e. the `NetworkConfig` you passed to the constructor), so a single config
 * drives both the plugin and the adapter. Pass an explicit `maxBodySize` only
 * when you want the adapter to use a different cap from the plugin — usually
 * you don't.
 *
 * @param maxBodySize Max request/response body size to capture. Defaults to
 *   [NetworkPlugin.maxBodySize] so the plugin and adapter stay in sync.
 */
fun NetworkPlugin.okHttpInterceptor(maxBodySize: Long = this.maxBodySize): Interceptor =
    OkHttpNetworkInterceptor(plugin = this, maxBodySize = maxBodySize)
