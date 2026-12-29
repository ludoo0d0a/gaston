package fr.geoking.gaston.auto.map.maplibre

import fr.geoking.gaston.ui.map.components.AutoMapHeading
import kotlin.math.abs

/**
 * Camera update policy for MapLibre VirtualDisplay on Android Auto.
 *
 * - First frame / style load: instant [moveCamera] so the surface is not blank.
 * - Later fixes: one coordinated ease for position + bearing + zoom.
 * - Duration matches the measured GPS fix interval (bounded) so easings do not overlap.
 * - Bearing: shortest-path wrap at 0/360; held at standstill (no GPS noise turns).
 * - Flat 2D only (tilt/pitch = 0).
 *
 * Map camera easing is driving-relevant map content (vehicle follow), not decorative
 * SA-1 "animated graphics". It must not trigger template [invalidate] by itself.
 */
object MapLibreAaCameraPolicy {

    /** Fallback when the first interval is unknown (~1 Hz GPS). */
    const val DEFAULT_FIX_INTERVAL_MS = 1_000L
    /** Lower bound so a burst of fixes does not produce a zero-length ease. */
    const val MIN_EASE_MS = 250
    /** Upper bound so a dropped fix does not animate for several seconds. */
    const val MAX_EASE_MS = 1_200
    /** Ignore sub-meter jitter that would cause needless camera ease. */
    const val MIN_MOVE_METERS = 1.5
    const val MIN_BEARING_DELTA_DEG = 2f
    /** Exponential smoothing factor toward the latest GPS course (0..1). */
    const val BEARING_SMOOTH_ALPHA = 0.45f
    /** Below this speed (m/s), hold bearing even if GPS course jitters. */
    const val STANDSTILL_SPEED_MPS = 1.0f
    /** Sub-meter displacement also counts as standstill for bearing. */
    const val STANDSTILL_MOVE_METERS = 1.0

    data class Decision(
        val animate: Boolean,
        val durationMs: Int,
        val tiltDegrees: Double = 0.0,
    )

    fun decide(
        styleJustLoaded: Boolean,
        firstCameraApplied: Boolean,
        movedMeters: Double,
        bearingDeltaDeg: Float,
        zoomChanged: Boolean = false,
        fixIntervalMs: Long = DEFAULT_FIX_INTERVAL_MS,
    ): Decision {
        if (styleJustLoaded || !firstCameraApplied) {
            return Decision(animate = false, durationMs = 0)
        }
        val bearingDelta = abs(bearingDeltaDeg)
        val moved = movedMeters >= MIN_MOVE_METERS
        val turned = bearingDelta >= MIN_BEARING_DELTA_DEG
        if (!moved && !turned && !zoomChanged) {
            return Decision(animate = false, durationMs = 0)
        }
        return Decision(
            animate = true,
            durationMs = easeDurationMs(fixIntervalMs),
        )
    }

    /** Linear ease length matched to the last measured fix interval, clamped. */
    fun easeDurationMs(fixIntervalMs: Long): Int =
        fixIntervalMs
            .coerceIn(MIN_EASE_MS.toLong(), MAX_EASE_MS.toLong())
            .toInt()

    fun isStandstill(speedMps: Float?, movedMeters: Double): Boolean {
        if (speedMps != null && speedMps < STANDSTILL_SPEED_MPS) return true
        if (movedMeters.isFinite() && movedMeters < STANDSTILL_MOVE_METERS) return true
        return false
    }

    /**
     * Shortest-path bearing blend: [current] moves toward [target] by [alpha] of the
     * signed delta in [-180, 180], then normalized to [0, 360).
     */
    fun smoothBearing(current: Float, target: Float, alpha: Float): Float {
        val from = AutoMapHeading.normalizeDegrees(current)
        val delta = shortestBearingDelta(from, target)
        val a = alpha.coerceIn(0f, 1f)
        return AutoMapHeading.normalizeDegrees(from + delta * a)
    }

    /** Shortest signed turn in [-180, 180] for tests / callers that need the delta. */
    fun shortestBearingDelta(from: Float, to: Float): Float =
        AutoMapHeading.shortestAngleDelta(from, to)

    /**
     * Approximate meters between two WGS84 points (enough for AA camera jitter gating).
     */
    fun approxMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * 111_000.0
        val cosLat = kotlin.math.cos(Math.toRadians(lat1)).coerceIn(0.01, 1.0)
        val dLon = (lon2 - lon1) * 111_000.0 * cosLat
        return kotlin.math.hypot(dLat, dLon)
    }
}
