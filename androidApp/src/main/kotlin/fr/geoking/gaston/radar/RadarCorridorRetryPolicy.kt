package fr.geoking.gaston.radar

import fr.geoking.gaston.road.RoadGeometryFailureKind
import fr.geoking.gaston.shared.location.haversineKm
import kotlin.math.max

/**
 * Session retry rules for [RadarCorridorStore] corridor loads.
 *
 * Transient failures back off progressively (and honour Retry-After). Permanent
 * auth/config failures stop automatic retries until a manual retry / clear / process restart.
 * Map movement within the last failure area does not bypass the spacing; moving to an
 * unloaded area resets transient backoff.
 */
class RadarCorridorRetryPolicy(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    enum class Kind {
        /** Network, timeout, 5xx, 429, or other recoverable errors. */
        Transient,
        /** 401/403 or missing API configuration — no auto-retry for the session. */
        Permanent,
    }

    sealed class Gate {
        data object Allowed : Gate()
        data object BlockedInFlight : Gate()
        data object BlockedPermanent : Gate()
        data object BlockedBackground : Gate()
        data class BlockedBackoff(val remainingMs: Long) : Gate()
    }

    @Volatile
    private var nextAllowedAtMs: Long = 0L

    @Volatile
    private var consecutiveFailures: Int = 0

    @Volatile
    private var permanentStop: Boolean = false

    @Volatile
    private var inFlight: Boolean = false

    @Volatile
    private var failureLat: Double = Double.NaN

    @Volatile
    private var failureLon: Double = Double.NaN

    @Volatile
    private var appInForeground: Boolean = true

    fun isPermanentStop(): Boolean = permanentStop

    fun isInFlight(): Boolean = inFlight

    fun isAppInForeground(): Boolean = appInForeground

    fun consecutiveFailures(): Int = consecutiveFailures

    fun nextAllowedAtMs(): Long = nextAllowedAtMs

    fun setAppInForeground(foreground: Boolean) {
        appInForeground = foreground
    }

    fun classify(detail: String?, failureKind: RoadGeometryFailureKind? = null): Kind {
        if (failureKind?.isPermanent == true) return Kind.Permanent
        val d = detail.orEmpty().lowercase()
        return when {
            d.contains("api_key_malformed") ||
                d.contains("malformed") ||
                (d.contains("illegal") && d.contains("header")) -> Kind.Permanent
            d.contains("unconfigured") ||
                d.contains("tiles_api_unconfigured") ||
                d.contains("road_geometry_source_missing") ||
                d.contains("radar_roads_api_unconfigured") -> Kind.Permanent
            d.contains("http 401") || d.contains("unauthorized") ||
                d.contains("http 403") || d.contains("forbidden") -> Kind.Permanent
            else -> Kind.Transient
        }
    }

    /**
     * Whether a fetch may start at [lat]/[lon] now.
     * Moving far from the last failure center resets transient spacing (unloaded area).
     */
    @Synchronized
    fun gate(lat: Double, lon: Double): Gate {
        if (permanentStop) return Gate.BlockedPermanent
        if (inFlight) return Gate.BlockedInFlight
        if (!appInForeground) return Gate.BlockedBackground
        if (isNewUnloadedArea(lat, lon)) {
            resetTransientLocked()
            return Gate.Allowed
        }
        val now = clockMs()
        if (now < nextAllowedAtMs) {
            return Gate.BlockedBackoff(nextAllowedAtMs - now)
        }
        return Gate.Allowed
    }

    /** Begin a fetch; returns false if another fetch is already in flight. */
    @Synchronized
    fun tryBeginFetch(): Boolean {
        if (inFlight) return false
        inFlight = true
        return true
    }

    @Synchronized
    fun endFetch() {
        inFlight = false
    }

    @Synchronized
    fun onSuccess() {
        consecutiveFailures = 0
        nextAllowedAtMs = 0L
        permanentStop = false
        failureLat = Double.NaN
        failureLon = Double.NaN
    }

    /**
     * Record a failure at [lat]/[lon].
     * @return delay until the next automatic retry is allowed, or `-1` when auto-retry is stopped.
     */
    @Synchronized
    fun onFailure(kind: Kind, detail: String?, lat: Double, lon: Double): Long {
        failureLat = lat
        failureLon = lon
        if (kind == Kind.Permanent) {
            permanentStop = true
            consecutiveFailures = 0
            nextAllowedAtMs = Long.MAX_VALUE / 4
            return NO_AUTO_RETRY
        }
        consecutiveFailures += 1
        val backoff = backoffMs(consecutiveFailures)
        val retryAfter = parseRetryAfterMs(detail) ?: 0L
        val delayMs = max(backoff, retryAfter)
        nextAllowedAtMs = clockMs() + delayMs
        return delayMs
    }

    /** Network came back — clear transient spacing so the next eligible request can run. */
    @Synchronized
    fun onNetworkRestored() {
        if (permanentStop) return
        resetTransientLocked()
    }

    /** Manual retry / amenity re-enable / debug recalculate — allow one attempt again. */
    @Synchronized
    fun allowManualRetry() {
        permanentStop = false
        resetTransientLocked()
    }

    /** Full reset (amenity off / clear). Does not clear in-flight — [endFetch] owns that. */
    @Synchronized
    fun reset() {
        permanentStop = false
        resetTransientLocked()
    }

    /** Remaining ms until [nextAllowedAtMs], or 0 if already due. */
    fun remainingBackoffMs(): Long {
        val rem = nextAllowedAtMs - clockMs()
        return if (rem > 0L) rem else 0L
    }

    private fun resetTransientLocked() {
        consecutiveFailures = 0
        nextAllowedAtMs = 0L
        failureLat = Double.NaN
        failureLon = Double.NaN
    }

    private fun isNewUnloadedArea(lat: Double, lon: Double): Boolean {
        if (failureLat.isNaN() || failureLon.isNaN()) return false
        return haversineKm(lat, lon, failureLat, failureLon) >= NEW_AREA_KM
    }

    companion object {
        const val INITIAL_BACKOFF_MS = 8_000L
        const val MAX_BACKOFF_MS = 180_000L
        const val NEW_AREA_KM = 4.0
        const val NO_AUTO_RETRY = -1L

        fun backoffMs(attempt: Int): Long {
            if (attempt <= 0) return INITIAL_BACKOFF_MS
            var ms = INITIAL_BACKOFF_MS
            repeat(attempt - 1) {
                ms = (ms * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
            return ms.coerceAtMost(MAX_BACKOFF_MS)
        }

        /**
         * Parses Retry-After from error detail: `retry-after:N` (seconds), integer header
         * seconds, or RateLimitTracker-style `cooldown N s remaining` / `in N seconds`.
         */
        fun parseRetryAfterMs(detail: String?): Long? {
            if (detail.isNullOrBlank()) return null
            retryAfterTagged.find(detail)?.groupValues?.getOrNull(1)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.let { return it * 1000L }
            cooldownRemaining.find(detail)?.groupValues?.getOrNull(1)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.let { return it * 1000L }
            inSeconds.find(detail)?.groupValues?.getOrNull(1)
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.let { return it * 1000L }
            return null
        }

        private val retryAfterTagged =
            Regex("""retry-after\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)
        private val cooldownRemaining =
            Regex("""cooldown\s+(\d+)\s*s\s+remaining""", RegexOption.IGNORE_CASE)
        private val inSeconds =
            Regex("""\bin\s+(\d+)\s+seconds?\b""", RegexOption.IGNORE_CASE)
    }
}
