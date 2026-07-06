package tech.devlens.network

/**
 * Transport-agnostic SPI for resolving whether an outbound HTTP request should
 * be short-circuited by a mock rule.
 *
 * Concrete engines (e.g. [RuleStoreBackedMockEngine]) are fed a [MockRequest]
 * captured by the transport-specific facade (OkHttp interceptor, Ktor plugin,
 * …) and answer with a [MockDecision]. The facade is responsible for
 * materialising the decision into whatever native response/error type the HTTP
 * client expects — this interface never touches a client API.
 *
 * Transport plugins obtain the engine from [NetworkPlugin.mockEngine]; they do
 * NOT implement this interface themselves.
 */
interface MockEngine {
    /** Returns the [MockDecision] for [request]; never `null`. */
    fun resolve(request: MockRequest): MockDecision
}

/**
 * A neutral description of an outbound HTTP request, captured by the transport
 * facade and handed to [MockEngine.resolve].
 *
 * [headers] is a multimap (`Map<String, List<String>>`) — RFC 7230 allows
 * repeated header names. [body] is a raw [ByteArray] so binary payloads survive
 * a round trip untouched.
 *
 * `equals` / `hashCode` use content equality for [body] (data-class generated
 * equality would fall back to reference equality for the array).
 */
data class MockRequest(
    val method: String,
    val url: String,
    val headers: Map<String, List<String>> = emptyMap(),
    val body: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MockRequest) return false
        return method == other.method &&
            url == other.url &&
            headers == other.headers &&
            (body contentEquals other.body)
    }

    override fun hashCode(): Int {
        var result = method.hashCode()
        result = 31 * result + url.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + (body?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * The outcome of evaluating a [MockRequest] against the rule store.
 *
 *  - [Pass]: no rule matched; the facade must perform the real network call.
 *  - [Respond]: a rule matched and supplies a synthetic response — the facade
 *    builds the native response WITHOUT hitting the network.
 *  - [Fail]: a rule matched and requests that the call fail with [message];
 *    the facade throws/returns the transport's native IO error.
 */
sealed interface MockDecision {
    /** No mock rule matched — proceed with the real request. */
    data object Pass : MockDecision

    /**
     * Respond with the given synthetic fields. [headers] is a multimap
     * (`Map<String, List<String>>`); [body] is a raw [ByteArray] (binary-safe).
     *
     * `equals` / `hashCode` use content equality for [body].
     */
    data class Respond(
        val status: Int,
        val reason: String?,
        val headers: Map<String, List<String>>,
        val body: ByteArray?
    ) : MockDecision {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Respond) return false
            return status == other.status &&
                reason == other.reason &&
                headers == other.headers &&
                (body contentEquals other.body)
        }

        override fun hashCode(): Int {
            var result = status
            result = 31 * result + (reason?.hashCode() ?: 0)
            result = 31 * result + headers.hashCode()
            result = 31 * result + (body?.contentHashCode() ?: 0)
            return result
        }
    }

    /** Fail the call with [message] (the facade surfaces it as an IO error). */
    data class Fail(val message: String) : MockDecision
}
