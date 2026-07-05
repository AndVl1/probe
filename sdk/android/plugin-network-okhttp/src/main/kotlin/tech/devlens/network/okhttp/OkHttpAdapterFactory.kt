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
 * @param maxBodySize Max request/response body size to capture. Default 1MB.
 */
fun NetworkPlugin.okHttpInterceptor(maxBodySize: Long = 1024 * 1024L): Interceptor =
    OkHttpNetworkInterceptor(plugin = this, maxBodySize = maxBodySize)
