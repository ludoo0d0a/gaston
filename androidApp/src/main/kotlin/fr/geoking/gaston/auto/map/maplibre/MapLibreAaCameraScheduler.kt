package fr.geoking.gaston.auto.map.maplibre

import fr.geoking.gaston.ui.map.components.AutoMapHeading
import kotlin.math.abs

/**
 * Coalesces AA vehicle camera updates into **one** position+bearing+zoom ease per GPS fix.
 *
 * Duration matches the measured interval between fixes (bounded) so animations do not overlap
 * and cancel each other. Bearing uses shortest-path wrap and is held at standstill.
 */
class MapLibreAaCameraScheduler(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private var lastFixElapsedMs: Long? = null
    private var lastIntervalMs: Long = MapLibreAaCameraPolicy.DEFAULT_FIX_INTERVAL_MS
    private var smoothedBearing: Float = Float.NaN
    private var lastLat: Double = Double.NaN
    private var lastLon: Double = Double.NaN
    private var lastZoom: Int = Int.MIN_VALUE
    private var lastBearingApplied: Float = Float.NaN
    private var firstApplied: Boolean = false

    data class Input(
        val lat: Double,
        val lon: Double,
        val zoom: Int,
        val rawBearingDegrees: Float,
        /** Speed in m/s when known; null when unknown. */
        val speedMps: Float? = null,
        val styleJustLoaded: Boolean = false,
    )

    data class Output(
        val lat: Double,
        val lon: Double,
        val zoom: Int,
        val bearingDegrees: Float,
        val animate: Boolean,
        val durationMs: Int,
        val tiltDegrees: Double = 0.0,
        /** False when the fix should not move the camera (noise / standstill bearing-only). */
        val apply: Boolean,
    )

    fun reset() {
        lastFixElapsedMs = null
        lastIntervalMs = MapLibreAaCameraPolicy.DEFAULT_FIX_INTERVAL_MS
        smoothedBearing = Float.NaN
        lastLat = Double.NaN
        lastLon = Double.NaN
        lastZoom = Int.MIN_VALUE
        lastBearingApplied = Float.NaN
        firstApplied = false
    }

    /**
     * Records a fix and returns the single coordinated camera target for this tick.
     * Call once per GPS fix (not separately for location vs bearing).
     */
    fun onFix(input: Input): Output {
        val now = nowMs()
        val previousFix = lastFixElapsedMs
        if (previousFix != null) {
            lastIntervalMs = (now - previousFix).coerceAtLeast(0L)
        }
        lastFixElapsedMs = now

        val movedMeters = if (lastLat.isNaN()) {
            Double.POSITIVE_INFINITY
        } else {
            MapLibreAaCameraPolicy.approxMeters(lastLat, lastLon, input.lat, input.lon)
        }
        val standstill = MapLibreAaCameraPolicy.isStandstill(
            speedMps = input.speedMps,
            movedMeters = movedMeters,
        )

        val previousSmoothed = smoothedBearing
        val targetBearing = when {
            standstill && !previousSmoothed.isNaN() -> previousSmoothed
            previousSmoothed.isNaN() -> AutoMapHeading.normalizeDegrees(input.rawBearingDegrees)
            else -> MapLibreAaCameraPolicy.smoothBearing(
                current = previousSmoothed,
                target = input.rawBearingDegrees,
                alpha = MapLibreAaCameraPolicy.BEARING_SMOOTH_ALPHA,
            )
        }
        smoothedBearing = targetBearing

        val bearingDelta = if (lastBearingApplied.isNaN() || !firstApplied) {
            180f
        } else {
            MapLibreAaCameraPolicy.shortestBearingDelta(lastBearingApplied, targetBearing)
        }
        val zoomChanged = lastZoom != input.zoom && lastZoom != Int.MIN_VALUE
        val decision = MapLibreAaCameraPolicy.decide(
            styleJustLoaded = input.styleJustLoaded,
            firstCameraApplied = firstApplied,
            movedMeters = movedMeters,
            bearingDeltaDeg = if (standstill) 0f else abs(bearingDelta),
            zoomChanged = zoomChanged,
            fixIntervalMs = if (previousFix == null) {
                MapLibreAaCameraPolicy.DEFAULT_FIX_INTERVAL_MS
            } else {
                lastIntervalMs
            },
        )

        if (!input.styleJustLoaded && firstApplied && !decision.animate && !zoomChanged) {
            lastLat = input.lat
            lastLon = input.lon
            lastZoom = input.zoom
            return Output(
                lat = input.lat,
                lon = input.lon,
                zoom = input.zoom,
                bearingDegrees = targetBearing,
                animate = false,
                durationMs = 0,
                apply = false,
            )
        }

        lastLat = input.lat
        lastLon = input.lon
        lastZoom = input.zoom
        lastBearingApplied = targetBearing
        firstApplied = true
        return Output(
            lat = input.lat,
            lon = input.lon,
            zoom = input.zoom,
            bearingDegrees = targetBearing,
            animate = decision.animate,
            durationMs = decision.durationMs,
            tiltDegrees = decision.tiltDegrees,
            apply = true,
        )
    }

    /** Instant camera after style load (blank surface avoidance). */
    fun onStyleLoaded(lat: Double, lon: Double, zoom: Int, bearingDegrees: Float): Output {
        smoothedBearing = AutoMapHeading.normalizeDegrees(bearingDegrees)
        lastLat = lat
        lastLon = lon
        lastZoom = zoom
        lastBearingApplied = smoothedBearing
        firstApplied = true
        return Output(
            lat = lat,
            lon = lon,
            zoom = zoom,
            bearingDegrees = smoothedBearing,
            animate = false,
            durationMs = 0,
            apply = true,
        )
    }

    fun lastMeasuredIntervalMs(): Long = lastIntervalMs
}
