package fr.geoking.gaston.auto.map.maplibre

import fr.geoking.gaston.ui.map.components.AutoMapHeading
import kotlin.math.abs

/**
 * Camera update policy for MapLibre VirtualDisplay on Android Auto.
 *
 * - First frame / style load: instant [moveCamera] so the surface is not blank.
 * - Later location/bearing updates: [easeCamera] with short-way bearing (MapLibre interpolates).
 * - Stationary noisy heading: skip bearing updates (delegates to [AutoMapHeading.resolveBearing]).
 * - Flat 2D only (tilt/pitch = 0).
 *
 * Map camera easing is driving-relevant map content (vehicle follow), not decorative
 * SA-1 "animated graphics". It must not trigger template [invalidate] by itself.
 */
object MapLibreAaCameraPolicy {

    const val EASE_DURATION_MS = 700
    const val BEARING_ONLY_EASE_MS = 500
    /** Ignore sub-meter jitter that would cause needless camera ease. */
    const val MIN_MOVE_METERS = 1.5
    const val MIN_BEARING_DELTA_DEG = 2f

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
    ): Decision {
        if (styleJustLoaded || !firstCameraApplied) {
            return Decision(animate = false, durationMs = 0)
        }
        val bearingDelta = abs(bearingDeltaDeg)
        val moved = movedMeters >= MIN_MOVE_METERS
        val turned = bearingDelta >= MIN_BEARING_DELTA_DEG
        if (!moved && !turned) {
            return Decision(animate = false, durationMs = 0)
        }
        val duration = when {
            moved -> EASE_DURATION_MS
            else -> BEARING_ONLY_EASE_MS
        }
        return Decision(animate = true, durationMs = duration)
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
