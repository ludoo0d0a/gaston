package fr.geoking.gaston.api

/**
 * Normalise / validate the mobile Worker key (`GASTON_API_KEY` ↔ `APP_API_KEY`).
 *
 * HTTP Authorization headers reject control chars, spaces, and non-ASCII. A key
 * copied with masked bullets or a trailing newline fails before any request is sent.
 * Never log or display the raw key.
 */
object GastonApiCredentials {
    /** Trim surrounding whitespace (spaces, tabs, CR/LF). */
    fun normalize(raw: String): String = raw.trim()

    /**
     * Visible ASCII only (0x21–0x7E): letters, digits, punctuation — no space/control/Unicode.
     * Empty after trim is not well-formed.
     */
    fun isWellFormed(key: String): Boolean {
        if (key.isEmpty()) return false
        return key.all { ch -> ch.code in 0x21..0x7E }
    }

    /** Trim then validate; null when blank or malformed. */
    fun resolve(raw: String): String? {
        val trimmed = normalize(raw)
        return trimmed.takeIf { isWellFormed(it) }
    }

    /**
     * Strip secret material from exception / HTTP messages before UI or logs.
     * Ktor/OkHttp illegal-header errors often embed the header value.
     */
    fun sanitizeMessage(raw: String?, apiKey: String? = null): String {
        var msg = raw?.takeIf { it.isNotBlank() } ?: return "unknown_error"
        val key = apiKey?.takeIf { it.isNotBlank() }
        if (key != null && msg.contains(key)) {
            msg = msg.replace(key, "[redacted]")
        }
        // Bearer tokens / quoted header values that may still leak fragments.
        msg = BEARER_VALUE.replace(msg, "Bearer [redacted]")
        msg = QUOTED_HEADER_VALUE.replace(msg, "'[redacted]'")
        return msg.take(300)
    }

    private val BEARER_VALUE =
        Regex("""Bearer\s+\S+""", RegexOption.IGNORE_CASE)
    private val QUOTED_HEADER_VALUE =
        Regex("""'Bearer\s+[^']*'""", RegexOption.IGNORE_CASE)
}
