package tech.devlens.network

/**
 * HTTP header utilities shared by transport adapters (OkHttp, reference
 * adapter, future Ktor / Fetch facades) so they all flatten header multimaps
 * the same way before recording a [HttpTransaction].
 *
 * Centralising [flatten] here keeps the wire shape consistent across
 * transports: a CLI rendering of a captured request must not flicker between
 * "Accept: a, b" (OkHttp adapter) and "Accept: b" (a different adapter that
 * happened to keep only the last value). All adapters now call this single
 * helper.
 */
public object HttpHeaders {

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
    public object Validator {
        public fun validate(name: String, value: String) {
            require(!name.contains('\r')) { "Header name contains CR: $name" }
            require(!name.contains('\n')) { "Header name contains LF: $name" }
            require(!name.contains(0.toChar())) { "Header name contains NUL: $name" }
            require(!value.contains('\r')) { "Header value contains CR" }
            require(!value.contains('\n')) { "Header value contains LF" }
            require(!value.contains(0.toChar())) { "Header value contains NUL" }
        }
    }

    /**
     * Flattens a header multimap (`name → values`) into a single-value map by
     * joining repeated values with `", "` (RFC 7230 §3.2.2 lists this as the
     * canonical way to fold same-name headers into one line for headers whose
     * value grammar allows it).
     *
     * Single-value headers (the common case) round-trip unchanged. The join
     * preserves value order from the underlying multimap, so the recorded
     * representation is deterministic for the CLI renderer.
     *
     * This replaces the per-adapter `flattenHeaders` / `collapse` copies that
     * had drifted into both `:plugin-network-okhttp` (private extension) and
     * `:plugin-network-reference-adapter` (private extension on a Map) — both
     * now delegate here so future transports can't reinvent a third policy.
     */
    public fun flatten(headers: Map<String, List<String>>): Map<String, String> =
        headers.mapValues { (_, values) -> values.joinToString(", ") }
}
