package fr.geoking.gaston.shared.location

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Standard Haversine formula for distance in kilometers. */
fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371.0
    val rad = PI / 180.0
    val dLat = (lat2 - lat1) * rad
    val dLon = (lon2 - lon1) * rad
    val sinDLat = sin(dLat / 2)
    val sinDLon = sin(dLon / 2)
    val a = sinDLat * sinDLat +
        cos(lat1 * rad) * cos(lat2 * rad) *
        sinDLon * sinDLon
    val c = 2 * atan2(sqrt(a), sqrt(1 - a))
    return r * c
}

/** Fast equirectangular approximation for distance in kilometers (good for small distances). */
fun approxDistanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLatKm = (lat2 - lat1) * 111.0
    val avgLatRad = ((lat1 + lat2) / 2.0) * PI / 180.0
    val dLonKm = (lon2 - lon1) * 111.0 * cos(avgLatRad)
    return sqrt(dLatKm * dLatKm + dLonKm * dLonKm)
}

/**
 * Typical road-network detour vs straight-line distance for local urban/suburban driving.
 * Used for fast on-device ETA estimates (no routing network call).
 */
const val ROAD_DETOUR_FACTOR = 1.3

/** Assumed average driving speed (km/h) for local on-device ETA estimates. */
const val LOCAL_DRIVE_SPEED_KMH = 40.0

/**
 * Estimates driving time in minutes from [fromLat]/[fromLon] to [toLat]/[toLon]
 * using haversine distance × [detourFactor] / [speedKmh].
 *
 * Local only — does not call a routing API.
 */
fun estimateDrivingMinutes(
    fromLat: Double,
    fromLon: Double,
    toLat: Double,
    toLon: Double,
    detourFactor: Double = ROAD_DETOUR_FACTOR,
    speedKmh: Double = LOCAL_DRIVE_SPEED_KMH,
): Double {
    if (speedKmh <= 0.0) return Double.POSITIVE_INFINITY
    val roadKm = haversineKm(fromLat, fromLon, toLat, toLon) * detourFactor
    return (roadKm / speedKmh) * 60.0
}

/** Estimated road distance (km) using [ROAD_DETOUR_FACTOR]. */
fun estimateRoadKm(
    fromLat: Double,
    fromLon: Double,
    toLat: Double,
    toLon: Double,
    detourFactor: Double = ROAD_DETOUR_FACTOR,
): Double = haversineKm(fromLat, fromLon, toLat, toLon) * detourFactor

/**
 * Initial bearing in degrees [0, 360) from [fromLat]/[fromLon] toward [toLat]/[toLon].
 */
fun bearingDegrees(
    fromLat: Double,
    fromLon: Double,
    toLat: Double,
    toLon: Double,
): Double {
    val rad = PI / 180.0
    val lat1 = fromLat * rad
    val lat2 = toLat * rad
    val dLon = (toLon - fromLon) * rad
    val y = sin(dLon) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
    val brng = atan2(y, x) / rad
    return (brng + 360.0) % 360.0
}

/** Smallest absolute difference between two bearings in degrees, in [0, 180]. */
fun bearingDeltaDegrees(a: Double, b: Double): Double {
    val raw = abs((a - b) % 360.0)
    return if (raw > 180.0) 360.0 - raw else raw
}

/**
 * True when [toLat]/[toLon] lies within ±[halfAngleDeg] of [headingDegrees]
 * from [fromLat]/[fromLon].
 */
fun isWithinForwardCone(
    fromLat: Double,
    fromLon: Double,
    headingDegrees: Double,
    toLat: Double,
    toLon: Double,
    halfAngleDeg: Double = 55.0,
): Boolean {
    val toBearing = bearingDegrees(fromLat, fromLon, toLat, toLon)
    return bearingDeltaDegrees(headingDegrees, toBearing) <= halfAngleDeg
}
