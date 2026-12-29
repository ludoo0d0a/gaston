package fr.geoking.gaston.radar

/**
 * Pure decision for [RadarCorridorStore] after a [fr.geoking.gaston.aac.DangerZoneRepository]
 * corridor load (GAS-24 + GAS-32).
 *
 * Cached rings from earlier enrichments must not clear a typed fetch failure — otherwise a
 * transient Worker error while some corridors are already drawn never retries while the
 * camera stays nearby.
 */
object RadarCorridorLoadDecision {
    enum class Action {
        /** Publish rings and clear unavailable / backoff. */
        SuccessWithRings,
        /** Confirmed empty coverage — clear unavailable; no rings. */
        SuccessEmpty,
        /** Keep any rings already obtained; schedule paced retry from [fetchError]. */
        FailureKeepRingsAndRetry,
        /** No rings; surface unavailable + paced / permanent retry policy. */
        FailureEmptyAndRetry,
    }

    fun decide(ringCount: Int, fetchError: String?): Action {
        val failed = !fetchError.isNullOrBlank()
        return when {
            failed && ringCount > 0 -> Action.FailureKeepRingsAndRetry
            failed -> Action.FailureEmptyAndRetry
            ringCount > 0 -> Action.SuccessWithRings
            else -> Action.SuccessEmpty
        }
    }
}
