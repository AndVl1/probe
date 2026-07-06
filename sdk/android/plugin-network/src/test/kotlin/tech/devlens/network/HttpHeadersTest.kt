package tech.devlens.network

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * Unit tests for [HttpHeaders] — the public, transport-agnostic header
 * helper used by every adapter (`:plugin-network-okhttp`,
 * `:plugin-network-reference-adapter`) so they flatten header multimaps the
 * same way before recording a [HttpTransaction].
 *
 * [HttpHeaders.Validator] rejects CR / LF / NUL in both header names and
 * values — the three octets that enable response-splitting / header-injection
 * when a mocked rule is later materialised by a transport facade. Legitimate
 * values (including spaces, which are legal inside a header value) must pass
 * untouched.
 *
 * [HttpHeaders.flatten] collapses a multimap (`name → values`) into a
 * single-value map by joining repeated values with `", "` — single-value
 * headers (the common case) round-trip unchanged.
 */
class HttpHeadersTest {

    private val nul = 0.toChar()

    // ── Validator: rejects CR / LF / NUL in name ───────────────────────────────

    @Test
    fun `rejects name containing CR`() {
        try {
            HttpHeaders.Validator.validate("X\r-Inject", "ok")
            fail("expected IllegalArgumentException for CR in name")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects name containing LF`() {
        try {
            HttpHeaders.Validator.validate("X\n-Inject", "ok")
            fail("expected IllegalArgumentException for LF in name")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects name containing NUL`() {
        try {
            HttpHeaders.Validator.validate("X${nul}-Inject", "ok")
            fail("expected IllegalArgumentException for NUL in name")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    // ── Validator: rejects CR / LF / NUL in value ──────────────────────────────

    @Test
    fun `rejects value containing CR`() {
        try {
            HttpHeaders.Validator.validate("X-Ok", "value-with\r-cr")
            fail("expected IllegalArgumentException for CR in value")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects value containing LF`() {
        try {
            HttpHeaders.Validator.validate("X-Ok", "value-with\n-lf")
            fail("expected IllegalArgumentException for LF in value")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects value containing NUL`() {
        try {
            HttpHeaders.Validator.validate("X-Ok", "value-with${nul}-nul")
            fail("expected IllegalArgumentException for NUL in value")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    // ── Validator: accepts valid names/values ──────────────────────────────────

    @Test
    fun `accepts a simple valid name and value`() {
        HttpHeaders.Validator.validate("Content-Type", "application/json")
    }

    @Test
    fun `accepts value containing a space`() {
        HttpHeaders.Validator.validate("Authorization", "Bearer abc def")
    }

    @Test
    fun `accepts name with hyphen and value with equals`() {
        HttpHeaders.Validator.validate("X-Trace-Id", "id=42;session=7")
    }

    @Test
    fun `accepts empty value`() {
        HttpHeaders.Validator.validate("X-Empty", "")
    }

    // ── flatten: multimap → single-value map ───────────────────────────────────

    @Test
    fun `flatten returns empty map for empty input`() {
        assertEquals(emptyMap<String, String>(), HttpHeaders.flatten(emptyMap()))
    }

    @Test
    fun `flatten leaves single-value headers unchanged`() {
        val flat = HttpHeaders.flatten(
            mapOf(
                "Content-Type" to listOf("application/json"),
                "X-Trace-Id" to listOf("abc")
            )
        )
        assertEquals("application/json", flat["Content-Type"])
        assertEquals("abc", flat["X-Trace-Id"])
    }

    @Test
    fun `flatten joins multiple values with comma-space preserving order`() {
        val flat = HttpHeaders.flatten(
            mapOf("Accept" to listOf("application/json", "application/xml", "text/plain"))
        )
        assertEquals("application/json, application/xml, text/plain", flat["Accept"])
    }

    @Test
    fun `flatten produces empty string for an empty value list`() {
        // Edge case: a header present in the multimap with zero values. Should
        // not happen in practice (OkHttp/Ktor filter these out) but flatten
        // must not throw.
        val flat = HttpHeaders.flatten(mapOf("X-Empty-List" to emptyList()))
        assertEquals("", flat["X-Empty-List"])
    }
}
