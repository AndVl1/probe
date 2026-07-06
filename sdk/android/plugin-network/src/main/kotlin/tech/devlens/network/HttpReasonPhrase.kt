package tech.devlens.network

/**
 * Minimal HTTP reason-phrase table for the codes tests exercise; `OK` fallback.
 *
 * Used when a [MockRule] supplies no [MockRule.reason] — the engine/plugin
 * fills in a conventional phrase so the synthesised response reads naturally.
 * Superset of the table the legacy OkHttp interceptor carried internally; kept
 * transport-agnostic so any facade (e.g. the `:plugin-network-okhttp`
 * adapter) can reuse it without re-declaring its own phrase table.
 */
object HttpReasonPhrase {
    fun forStatus(code: Int): String = when (code) {
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        301 -> "Moved Permanently"
        302 -> "Found"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        418 -> "I'm a teapot"
        500 -> "Internal Server Error"
        501 -> "Not Implemented"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        504 -> "Gateway Timeout"
        else -> "OK"
    }
}
