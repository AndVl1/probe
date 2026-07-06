package tech.devlens.network

/**
 * Default [MockEngine] backed by a [MockRuleStore].
 *
 * [resolve] delegates method/URL matching to [MockRuleStore.match] (longest-url
 * precedence, last-added tie-break — see [matchRules]). On a hit it maps the
 * stored [MockRule] to the corresponding [MockDecision]:
 *
 *  - [MockRule.error] != null → [MockDecision.Fail]
 *  - otherwise → [MockDecision.Respond], defaulting [status] to `200`.
 *
 * `MockRule.headers` is a single-value `Map<String,String>`; it is lifted to
 * the multimap shape [MockDecision.Respond.headers] expects by wrapping each
 * value in a single-element list. The response body is encoded as UTF-8 bytes.
 *
 * Pure JVM — no Android or HTTP-client dependencies. Resolution is lock-free
 * (the store snapshots atomically), so it is safe to call on a dispatcher /
 * request thread.
 */
class RuleStoreBackedMockEngine(
    private val store: MockRuleStore
) : MockEngine {

    override fun resolve(request: MockRequest): MockDecision {
        val hit = store.match(request.method, request.url) ?: return MockDecision.Pass
        return if (hit.error != null) {
            MockDecision.Fail(hit.error)
        } else {
            MockDecision.Respond(
                status = hit.status ?: 200,
                reason = hit.reason,
                headers = hit.headers.mapValues { listOf(it.value) },
                body = hit.body?.toByteArray(Charsets.UTF_8)
            )
        }
    }
}
