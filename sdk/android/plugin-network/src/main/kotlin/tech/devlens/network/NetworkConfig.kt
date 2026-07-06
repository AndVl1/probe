package tech.devlens.network

/**
 * Configuration for [NetworkPlugin].
 *
 * @property maxBodySize  Max request/response body size to capture. Default 1MB.
 * @property bufferSize   In-memory ring buffer size (number of transactions). Default 1000.
 * @property sanitizers   Rules applied to mask sensitive fields before sending to CLI. Default none.
 */
data class NetworkConfig(
    val maxBodySize: Long = 1024 * 1024L,
    val bufferSize: Int = 1000,
    val sanitizers: List<SanitizeRule> = emptyList()
)
