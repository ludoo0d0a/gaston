package fr.geoking.gaston.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GastonApiCredentialsTest {

    @Test
    fun normalize_trimsSurroundingWhitespace() {
        assertEquals("abc-key", GastonApiCredentials.normalize("  abc-key\n"))
        assertEquals("abc-key", GastonApiCredentials.normalize("\tabc-key  "))
    }

    @Test
    fun isWellFormed_acceptsVisibleAsciiOnly() {
        assertTrue(GastonApiCredentials.isWellFormed("plain-secret_01.OK"))
        assertTrue(GastonApiCredentials.isWellFormed("A1!@#\$%^&*()_+-="))
        assertFalse(GastonApiCredentials.isWellFormed(""))
        assertFalse(GastonApiCredentials.isWellFormed("has space"))
        assertFalse(GastonApiCredentials.isWellFormed("has\nnewline"))
        assertFalse(GastonApiCredentials.isWellFormed("has\rb"))
        assertFalse(GastonApiCredentials.isWellFormed("bullet•mask"))
        // Double-quote is visible ASCII (0x22) — allowed by the format check.
        assertTrue(GastonApiCredentials.isWellFormed("quoted\"key"))
        // Space after trim would already be gone; internal space is malformed.
        assertFalse(GastonApiCredentials.isWellFormed("a b"))
    }

    @Test
    fun resolve_trimsThenValidates() {
        assertEquals("ok-key", GastonApiCredentials.resolve("  ok-key  "))
        assertNull(GastonApiCredentials.resolve("  "))
        assertNull(GastonApiCredentials.resolve("bad key"))
        assertNull(GastonApiCredentials.resolve("•masked•"))
    }

    @Test
    fun sanitizeMessage_stripsKeyAndHeaderValueHints() {
        val key = "super-secret-play-key"
        val raw = "Header value 'Bearer $key' contains illegal characters"
        val clean = GastonApiCredentials.sanitizeMessage(raw, key)
        assertFalse(clean.contains(key))
        assertTrue(clean.contains("illegal") || clean.contains("header") || clean.contains("[redacted]"))
    }

    @Test
    fun sanitizeMessage_handlesNull() {
        assertEquals("unknown_error", GastonApiCredentials.sanitizeMessage(null, "k"))
    }
}
