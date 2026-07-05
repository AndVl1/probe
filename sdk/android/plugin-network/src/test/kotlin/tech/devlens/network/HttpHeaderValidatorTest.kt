package tech.devlens.network

import org.junit.Assert.fail
import org.junit.Test

/**
 * Unit tests for [HttpHeaderValidator].
 *
 * The validator rejects CR / LF / NUL in both header names and values — the
 * three octets that enable response-splitting / header-injection when a mocked
 * rule is later materialised by a transport facade. Legitimate values (including
 * spaces, which are legal inside a header value) must pass untouched.
 */
class HttpHeaderValidatorTest {

    private val nul = 0.toChar()

    // ── Rejects CR / LF / NUL in name ────────────────────────────────────────────

    @Test
    fun `rejects name containing CR`() {
        try {
            HttpHeaderValidator.validate("X\r-Inject", "ok")
            fail("expected IllegalArgumentException for CR in name")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects name containing LF`() {
        try {
            HttpHeaderValidator.validate("X\n-Inject", "ok")
            fail("expected IllegalArgumentException for LF in name")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects name containing NUL`() {
        try {
            HttpHeaderValidator.validate("X${nul}-Inject", "ok")
            fail("expected IllegalArgumentException for NUL in name")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    // ── Rejects CR / LF / NUL in value ───────────────────────────────────────────

    @Test
    fun `rejects value containing CR`() {
        try {
            HttpHeaderValidator.validate("X-Ok", "value-with\r-cr")
            fail("expected IllegalArgumentException for CR in value")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects value containing LF`() {
        try {
            HttpHeaderValidator.validate("X-Ok", "value-with\n-lf")
            fail("expected IllegalArgumentException for LF in value")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `rejects value containing NUL`() {
        try {
            HttpHeaderValidator.validate("X-Ok", "value-with${nul}-nul")
            fail("expected IllegalArgumentException for NUL in value")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    // ── Accepts valid names/values ───────────────────────────────────────────────

    @Test
    fun `accepts a simple valid name and value`() {
        HttpHeaderValidator.validate("Content-Type", "application/json")
    }

    @Test
    fun `accepts value containing a space`() {
        HttpHeaderValidator.validate("Authorization", "Bearer abc def")
    }

    @Test
    fun `accepts name with hyphen and value with equals`() {
        HttpHeaderValidator.validate("X-Trace-Id", "id=42;session=7")
    }

    @Test
    fun `accepts empty value`() {
        HttpHeaderValidator.validate("X-Empty", "")
    }
}
