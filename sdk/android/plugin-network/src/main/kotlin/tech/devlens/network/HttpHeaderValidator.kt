package tech.devlens.network

/**
 * Validates HTTP header names/values per a RFC 7230 superset of the rejection
 * rules the legacy OkHttp path enforced via `okhttp3.Headers.Builder.add`.
 *
 * Rejects (throws [IllegalArgumentException]) when either [name] or [value]
 * contains a CR (`\r` / U+000D), LF (`\n` / U+000A), or NUL (U+0000)
 * character — the three octets that let a CLI caller smuggle headers into a
 * synthesised response. This is the transport-agnostic replacement for the
 * OkHttp-specific check the old [NetworkPlugin.readHeaders] relied on; the
 * failure surface is intentionally narrow so legitimate header values
 * (including spaces, which are legal in values) pass untouched.
 *
 * NUL is matched as `0.toChar()` rather than a literal char escape so the
 * rejection is visible in code review and survives any text normalisation.
 */
internal object HttpHeaderValidator {
    fun validate(name: String, value: String) {
        require(!name.contains('\r')) { "Header name contains CR: $name" }
        require(!name.contains('\n')) { "Header name contains LF: $name" }
        require(!name.contains(0.toChar())) { "Header name contains NUL: $name" }
        require(!value.contains('\r')) { "Header value contains CR" }
        require(!value.contains('\n')) { "Header value contains LF" }
        require(!value.contains(0.toChar())) { "Header value contains NUL" }
    }
}
