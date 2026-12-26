package fr.geoking.gaston.aac

/**
 * Realistic GPS-trace fixtures for radar / danger-zone replay tests.
 * Coordinates are synthetic but geometry-consistent (bearing, distances).
 */
object GpsTraceFixtures {

    data class Sample(
        val lat: Double,
        val lon: Double,
        val speedKmH: Double,
        val bearingDeg: Double,
        val label: String = "",
    )

    data class Trace(
        val radarId: String,
        val radarLat: Double,
        val radarLon: Double,
        val bidirectional: Boolean,
        val vma: Int,
        val approaches: List<AudunApproachFixtures.Approach>,
        val samples: List<Sample>,
    )

    /** Luxembourg city — Boulevard de la Foire (Kirchberg), fixed urban radar. */
    val LU_FOIRE_LAT = 49.62785
    val LU_FOIRE_LON = 6.14820
    val LU_FOIRE_ID = "lu_radar_boulevard_foire"

    private val luFoirePath: List<Pair<Double, Double>> = listOf(
        49.62250 to 6.14580,
        49.62340 to 6.14620,
        49.62430 to 6.14660,
        49.62520 to 6.14700,
        49.62610 to 6.14740,
        49.62690 to 6.14780,
        49.62785 to 6.14820,
    )

    /** A31 motorway radar 113 — ~3.7 km northbound approach. */
    val A31_113_LAT = 49.31850
    val A31_113_LON = 6.16820
    val A31_113_ID = "fr_radar_113"

    /** Straight-ish motorway samples spaced ~400 m over ~3.7 km toward the tip. */
    private val a31Path: List<Pair<Double, Double>> = run {
        val tipLat = A31_113_LAT
        val tipLon = A31_113_LON
        // Approach from south (~bearing 8°). ~3.7 km → Δlat ≈ 0.0333
        val startLat = tipLat - 0.0333
        val startLon = tipLon - 0.0040
        val n = 12
        (0..n).map { i ->
            val t = i / n.toDouble()
            (startLat + (tipLat - startLat) * t) to (startLon + (tipLon - startLon) * t)
        }
    }

    fun luxembourgBoulevardFoire(): Trace {
        val approaches = listOf(
            AudunApproachFixtures.Approach(
                radarId = LU_FOIRE_ID,
                bearingDeg = 28.0,
                distanceM = 650.0,
                path = luFoirePath,
            ),
        )
        val mid = luFoirePath[luFoirePath.size / 2]
        val heading = RadarRoadCorridorCalculator.headingTowardTipAlongPath(mid.first, mid.second, luFoirePath)!!
        return Trace(
            radarId = LU_FOIRE_ID,
            radarLat = LU_FOIRE_LAT,
            radarLon = LU_FOIRE_LON,
            bidirectional = false,
            vma = 50,
            approaches = approaches,
            samples = listOf(
                Sample(mid.first, mid.second, 48.0, heading, "on_approach"),
                Sample(
                    mid.first + 0.0012,
                    mid.second - 0.0015,
                    45.0,
                    heading,
                    "parallel_street",
                ),
            ),
        )
    }

    fun a31Radar113(): Trace {
        val approaches = listOf(
            AudunApproachFixtures.Approach(
                radarId = A31_113_ID,
                bearingDeg = 8.0,
                distanceM = 3700.0,
                path = a31Path,
            ),
        )
        // ~1.2 km from tip along path
        val idx = (a31Path.size * 0.65).toInt().coerceIn(1, a31Path.lastIndex - 1)
        val onRoad = a31Path[idx]
        val heading = RadarRoadCorridorCalculator.headingTowardTipAlongPath(onRoad.first, onRoad.second, a31Path)!!
        val far = a31Path[1]
        val farHeading = RadarRoadCorridorCalculator.headingTowardTipAlongPath(far.first, far.second, a31Path)!!
        return Trace(
            radarId = A31_113_ID,
            radarLat = A31_113_LAT,
            radarLon = A31_113_LON,
            bidirectional = false,
            vma = 130,
            approaches = approaches,
            samples = listOf(
                Sample(far.first, far.second, 125.0, farHeading, "far_approach_3km"),
                Sample(onRoad.first, onRoad.second, 128.0, heading, "mid_approach"),
                Sample(
                    onRoad.first,
                    onRoad.second,
                    128.0,
                    OsmSpeedCameraDirection.normalizeBearing(heading + 180.0),
                    "opposite_carriageway",
                ),
            ),
        )
    }

    fun zoneFromTrace(trace: Trace): DangerZone {
        val paths = trace.approaches.map { it.path }
        val rings = RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(paths)
        val bearing = trace.approaches.firstOrNull()?.bearingDeg
        return DangerZoneFactory.fromSpeedControlPoint(
            id = trace.radarId,
            latitude = trace.radarLat,
            longitude = trace.radarLon,
            speedLimitKmH = trace.vma,
            source = "fixture-gps-trace",
        ).withRoadCorridor(rings, synthetic = false, paths = paths).copy(
            monitoredBearingDegrees = bearing,
            monitoredBidirectional = trace.bidirectional,
            directionConfidence = DirectionConfidence.High,
        )
    }
}
