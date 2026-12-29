package fr.geoking.gaston.aac

/**
 * Per-radar corridor enrich attempt memory (GAS-24).
 *
 * - [Outcome.Empty]: Worker returned successfully with no approaches for this radar —
 *   remember for [EMPTY_TTL_MS] so empty areas are not re-polled every pan / idle tick.
 * - [Outcome.Failed]: approach fetch failed (network / 5xx / …) — allow a paced retry after
 *   [FAILURE_RETRY_MS] while the radar stays nearby (do not mark forever).
 *
 * Permanent auth/config stop is owned by [fr.geoking.gaston.radar.RadarCorridorRetryPolicy]
 * on Android; this policy only gates per-zone enrich eligibility inside [DangerZoneRepository].
 */
object CorridorEnrichAttemptPolicy {
    /** Confirmed no-approach coverage stays sticky for a session-scale window. */
    const val EMPTY_TTL_MS: Long = 6L * 60 * 60 * 1000

    /**
     * Minimum spacing before re-trying a zone after a failed approach fetch.
     * Aligns with [fr.geoking.gaston.radar.RadarCorridorRetryPolicy.INITIAL_BACKOFF_MS] order
     * of magnitude so repository + store do not hammer the Worker.
     */
    const val FAILURE_RETRY_MS: Long = 30_000L

    enum class Outcome {
        /** Successful fetch, no corridor for this radar. */
        Empty,
        /** Fetch failed — retry later. */
        Failed,
    }

    data class Attempt(
        val outcome: Outcome,
        val atMs: Long,
    )

    /**
     * True when [attempt] still blocks a new enrich for this zone at [nowMs].
     * Null attempt → not blocked.
     */
    fun isBlocked(attempt: Attempt?, nowMs: Long): Boolean {
        if (attempt == null) return false
        val age = nowMs - attempt.atMs
        return when (attempt.outcome) {
            Outcome.Empty -> age < EMPTY_TTL_MS
            Outcome.Failed -> age < FAILURE_RETRY_MS
        }
    }

    fun recordEmpty(nowMs: Long): Attempt = Attempt(Outcome.Empty, nowMs)

    fun recordFailed(nowMs: Long): Attempt = Attempt(Outcome.Failed, nowMs)
}
