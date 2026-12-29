package fr.geoking.gaston.auto.map.maplibre

/**
 * Decides what to do when MapLibre reports a style / map load failure on Android Auto.
 *
 * A transient network failure must **never** persist [fr.geoking.gaston.CarMapMode.Raster].
 * Prefer the already-loaded style, then bounded backoff retries, then a session-only fallback.
 */
object MapLibreAaStyleLoadPolicy {

    const val MAX_ATTEMPTS = 4
    private val BACKOFF_MS = longArrayOf(500L, 1_500L, 3_000L, 6_000L)

    enum class Action {
        /** Style already loaded — keep showing it; schedule a quiet retry. */
        KeepCachedStyle,
        /** Retry loading the style URI after [retryDelayMs]. */
        Retry,
        /** Retries exhausted — temporary Custom map for this car session only (do not persist). */
        SessionFallback,
    }

    data class Decision(
        val action: Action,
        val retryDelayMs: Long = 0L,
        val nextAttempt: Int = 0,
    )

    /**
     * @param attemptZeroBased how many failures have already been counted (0 = first failure)
     * @param styleAlreadyLoaded true when a previous style load succeeded (ambient cache / tiles may show)
     */
    fun decide(attemptZeroBased: Int, styleAlreadyLoaded: Boolean): Decision {
        if (attemptZeroBased >= MAX_ATTEMPTS) {
            return Decision(action = Action.SessionFallback, nextAttempt = attemptZeroBased)
        }
        val delay = backoffMs(attemptZeroBased)
        val next = attemptZeroBased + 1
        return if (styleAlreadyLoaded) {
            Decision(action = Action.KeepCachedStyle, retryDelayMs = delay, nextAttempt = next)
        } else {
            Decision(action = Action.Retry, retryDelayMs = delay, nextAttempt = next)
        }
    }

    fun backoffMs(attemptZeroBased: Int): Long {
        if (attemptZeroBased < 0) return BACKOFF_MS.first()
        if (attemptZeroBased >= BACKOFF_MS.size) return BACKOFF_MS.last()
        return BACKOFF_MS[attemptZeroBased]
    }

    /** Persisting Raster on style failure is always wrong. */
    fun shouldPersistRasterFallback(): Boolean = false
}
