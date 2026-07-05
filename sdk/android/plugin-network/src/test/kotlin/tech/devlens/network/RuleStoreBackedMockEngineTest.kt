package tech.devlens.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [RuleStoreBackedMockEngine] — the default [MockEngine] that
 * delegates matching to [MockRuleStore] and maps a hit to a [MockDecision].
 *
 * Covers: Pass on no match, Respond shaping (status default, body bytes, reason
 * pass-through, multimap headers), Fail on error rule, and longest-url
 * precedence delegation to the store.
 */
class RuleStoreBackedMockEngineTest {

    private fun request(
        method: String = "GET",
        url: String = "https://example.com/api"
    ): MockRequest = MockRequest(method = method, url = url)

    private fun respondRule(
        url: String = "/api",
        method: String? = null,
        status: Int = 200,
        reason: String? = null,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        id: String = "rule-$url-$method-$status"
    ): MockRule = MockRule(
        id = id,
        method = method,
        url = url,
        status = status,
        reason = reason,
        headers = headers,
        body = body
    )

    private fun failRule(
        url: String = "/api",
        method: String? = null,
        error: String = "boom",
        id: String = "rule-fail-$url"
    ): MockRule = MockRule(
        id = id,
        method = method,
        url = url,
        status = null,
        error = error
    )

    // ── Pass when no rule ──────────────────────────────────────────────────────

    @Test
    fun `resolve returns Pass when store is empty`() {
        val engine = RuleStoreBackedMockEngine(MockRuleStore())

        val decision = engine.resolve(request())

        assertTrue("expected Pass on empty store", decision is MockDecision.Pass)
    }

    @Test
    fun `resolve returns Pass when no rule matches the url`() {
        val store = MockRuleStore().apply { set(respondRule(url = "/users")) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request(url = "https://example.com/orders/1"))

        assertTrue(decision is MockDecision.Pass)
    }

    @Test
    fun `resolve returns Pass when method does not match`() {
        val store = MockRuleStore().apply { set(respondRule(url = "/api", method = "POST")) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request(method = "GET", url = "https://example.com/api"))

        assertTrue(decision is MockDecision.Pass)
    }

    // ── Respond shaping ─────────────────────────────────────────────────────────

    @Test
    fun `resolve returns Respond with status from rule`() {
        val store = MockRuleStore().apply { set(respondRule(status = 201)) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertEquals(201, decision.status)
    }

    @Test
    fun `resolve defaults status to 200 when rule status is null`() {
        // Defensive: the parse invariant forbids status==null && error==null,
        // but the engine itself must not crash if handed such a rule directly.
        val store = MockRuleStore().apply {
            set(MockRule(id = "degenerate", method = null, url = "/api", status = null, error = null))
        }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertEquals(200, decision.status)
    }

    @Test
    fun `resolve passes reason null through to Respond`() {
        val store = MockRuleStore().apply { set(respondRule(status = 200, reason = null)) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertNull(decision.reason)
    }

    @Test
    fun `resolve passes non-null reason through to Respond`() {
        val store = MockRuleStore().apply { set(respondRule(status = 418, reason = "teapot")) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertEquals("teapot", decision.reason)
    }

    @Test
    fun `resolve encodes body as UTF-8 bytes`() {
        val store = MockRuleStore().apply { set(respondRule(body = "héllo")) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertArrayEquals("héllo".toByteArray(Charsets.UTF_8), decision.body)
    }

    @Test
    fun `resolve maps null body to null ByteArray`() {
        val store = MockRuleStore().apply { set(respondRule(body = null)) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertNull(decision.body)
    }

    // ── Multimap headers mapping ─────────────────────────────────────────────────

    @Test
    fun `resolve maps single-value headers to multimap with one-element list`() {
        val store = MockRuleStore().apply {
            set(respondRule(headers = mapOf("X-Trace" to "abc", "Content-Type" to "application/json")))
        }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertEquals(listOf("abc"), decision.headers["X-Trace"])
        assertEquals(listOf("application/json"), decision.headers["Content-Type"])
    }

    @Test
    fun `resolve maps empty headers to empty multimap`() {
        val store = MockRuleStore().apply { set(respondRule(headers = emptyMap())) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Respond

        assertTrue(decision.headers.isEmpty())
    }

    // ── Fail when error set ─────────────────────────────────────────────────────

    @Test
    fun `resolve returns Fail with message when rule has error`() {
        val store = MockRuleStore().apply { set(failRule(error = "network unreachable")) }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request()) as MockDecision.Fail

        assertEquals("network unreachable", decision.message)
    }

    // ── Longest-url precedence delegated to store ───────────────────────────────

    @Test
    fun `resolve delegates longest-url precedence to the store`() {
        val shortRule = respondRule(url = "/api", id = "short", status = 200)
        val longRule = respondRule(url = "/api/users", id = "long", status = 201)
        val store = MockRuleStore().apply {
            set(shortRule)
            set(longRule)
        }
        val engine = RuleStoreBackedMockEngine(store)

        val decision = engine.resolve(request(url = "https://example.com/api/users/1")) as MockDecision.Respond

        // The store's match() picks the longest-url rule; the engine must surface
        // that same selection (status 201 from `longRule`), not the first-added.
        assertEquals(201, decision.status)
    }
}
