package tech.devlens.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract tests for the public `MockDecision` SPI shape.
 *
 * The neutral SPI defines [MockDecision.Respond.headers] as a multimap
 * (`Map<String, List<String>>`) so multiple values for the same header name
 * survive a round trip through any adapter (OkHttp, Ktor, …). The data class
 * overrides `equals`/`hashCode` to use content equality on the binary `body`
 * array; this suite pins both invariants so a future refactor that silently
 * collapses the multimap or reverts to reference-equality on `body` is caught.
 *
 * Also covers the [MockRequest] content-equality contract (used by engines that
 * key caches on the incoming request).
 */
class MockDecisionContractTest {

    // ── Respond.headers multimap round-trip ─────────────────────────────────────

    @Test
    fun `Respond headers preserve multiple values for the same header name`() {
        val decision = MockDecision.Respond(
            status = 200,
            reason = null,
            headers = mapOf(
                "Set-Cookie" to listOf("session=abc; Path=/", "tracking=xyz; Path=/"),
                "X-Trace" to listOf("one")
            ),
            body = null
        )

        assertEquals(
            "multimap must keep both Set-Cookie values in insertion order",
            listOf("session=abc; Path=/", "tracking=xyz; Path=/"),
            decision.headers["Set-Cookie"]
        )
        assertEquals(listOf("one"), decision.headers["X-Trace"])
    }

    @Test
    fun `Respond headers preserve empty multimap`() {
        val decision = MockDecision.Respond(
            status = 204,
            reason = "No Content",
            headers = emptyMap(),
            body = null
        )

        assertTrue("empty multimap must round-trip empty", decision.headers.isEmpty())
    }

    @Test
    fun `Respond headers preserve an empty value list for a header name`() {
        // Edge case: an adapter that asks for `decision.headers["X"]` and gets an
        // empty list must not crash; the SPI must round-trip the empty list intact
        // rather than dropping the key (which would change downstream branching).
        val decision = MockDecision.Respond(
            status = 200,
            reason = null,
            headers = mapOf("X-Empty" to emptyList()),
            body = null
        )

        assertEquals(emptyList<String>(), decision.headers["X-Empty"])
    }

    // ── Respond body content equality ───────────────────────────────────────────

    @Test
    fun `Respond equals returns true for same body bytes`() {
        val a = MockDecision.Respond(
            status = 200,
            reason = "OK",
            headers = mapOf("X" to listOf("1")),
            body = "payload".toByteArray(Charsets.UTF_8)
        )
        val b = MockDecision.Respond(
            status = 200,
            reason = "OK",
            headers = mapOf("X" to listOf("1")),
            body = "payload".toByteArray(Charsets.UTF_8)
        )

        // Default data-class equality would fall back to reference equality on the
        // arrays; the override must use content equality (MockEngine.kt:80-96).
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test
    fun `Respond equals returns false when body bytes differ`() {
        val a = MockDecision.Respond(
            status = 200,
            reason = null,
            headers = emptyMap(),
            body = byteArrayOf(1, 2, 3)
        )
        val b = MockDecision.Respond(
            status = 200,
            reason = null,
            headers = emptyMap(),
            body = byteArrayOf(1, 2, 4)
        )

        assertNotEquals(a, b)
    }

    @Test
    fun `Respond with null body equals another Respond with null body`() {
        val a = MockDecision.Respond(200, null, emptyMap(), null)
        val b = MockDecision.Respond(200, null, emptyMap(), null)

        assertEquals(a, b)
        assertNull(a.body)
    }

    @Test
    fun `Respond distinguishes on multimap header values`() {
        val a = MockDecision.Respond(
            status = 200,
            reason = null,
            headers = mapOf("X" to listOf("a", "b")),
            body = null
        )
        val b = MockDecision.Respond(
            status = 200,
            reason = null,
            headers = mapOf("X" to listOf("a", "c")), // different second value
            body = null
        )

        assertNotEquals("different multimap values must produce unequal decisions", a, b)
    }

    // ── MockRequest content equality ────────────────────────────────────────────

    @Test
    fun `MockRequest equals returns true for same body bytes`() {
        val a = MockRequest(
            method = "POST",
            url = "https://example.com/api",
            headers = mapOf("Content-Type" to listOf("application/json")),
            body = """{"k":1}""".toByteArray(Charsets.UTF_8)
        )
        val b = MockRequest(
            method = "POST",
            url = "https://example.com/api",
            headers = mapOf("Content-Type" to listOf("application/json")),
            body = """{"k":1}""".toByteArray(Charsets.UTF_8)
        )

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test
    fun `MockRequest equals returns false when urls differ`() {
        val a = MockRequest("GET", "https://a/")
        val b = MockRequest("GET", "https://b/")

        assertFalse(a == b)
    }

    @Test
    fun `MockRequest with null body does not crash equals against one with bytes`() {
        val a = MockRequest("GET", "https://x/", body = null)
        val b = MockRequest("GET", "https://x/", body = ByteArray(0))

        assertNotEquals(a, b)
    }

    // ── MockDecision sealed shape ───────────────────────────────────────────────

    @Test
    fun `Pass is a singleton object on the MockDecision hierarchy`() {
        val a: MockDecision = MockDecision.Pass
        val b: MockDecision = MockDecision.Pass

        assertEquals(a, b)
        assertEquals(MockDecision.Pass.hashCode(), a.hashCode())
    }

    @Test
    fun `Fail carries its message`() {
        val fail: MockDecision = MockDecision.Fail(message = "boom")

        assertTrue("Fail branch must carry the message", fail is MockDecision.Fail)
        assertEquals("boom", (fail as MockDecision.Fail).message)
    }
}
