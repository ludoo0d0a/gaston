package fr.geoking.gaston.aac

import fr.geoking.gaston.shared.location.haversineKm
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Replays GPS-trace fixtures against road-corridor danger zones.
 * Complements [ApproachRoadMatchingTest] with LU Foire + A31 113 + noise / turn-off.
 */
class GpsTraceReplayTest {

    private fun pointAlongPath(
        path: List<Pair<Double, Double>>,
        fractionFromFar: Double,
    ): Pair<Double, Double> {
        val targetDist = pathLength(path) * (1.0 - fractionFromFar.coerceIn(0.0, 1.0))
        var walked = 0.0
        for (i in 0 until path.size - 1) {
            val a = path[i]
            val b = path[i + 1]
            val seg = haversineKm(a.first, a.second, b.first, b.second) * 1000.0
            if (walked + seg >= targetDist) {
                val t = ((targetDist - walked) / seg).coerceIn(0.0, 1.0)
                return (a.first + (b.first - a.first) * t) to (a.second + (b.second - a.second) * t)
            }
            walked += seg
        }
        return path.last()
    }

    private fun pathLength(path: List<Pair<Double, Double>>): Double {
        var s = 0.0
        for (i in 0 until path.size - 1) {
            s += haversineKm(path[i].first, path[i].second, path[i + 1].first, path[i + 1].second) * 1000.0
        }
        return s
    }

    private fun headingTowardTip(path: List<Pair<Double, Double>>, at: Pair<Double, Double>): Double =
        RadarRoadCorridorCalculator.headingTowardTipAlongPath(at.first, at.second, path)!!

    private fun audunZone51515(): DangerZone {
        val approaches = AudunApproachFixtures.approachesFor("fr_radar_51515")
        val paths = approaches.map { it.path }
        val rings = RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(paths)
        return DangerZoneFactory.fromSpeedControlPoint(
            id = "fr_radar_51515",
            latitude = AudunApproachFixtures.RADAR_51515_LAT,
            longitude = AudunApproachFixtures.RADAR_51515_LON,
            speedLimitKmH = 70,
            source = "fixture-audun",
        ).withRoadCorridor(rings, synthetic = false, paths = paths).copy(
            monitoredBearingDegrees = approaches.first().bearingDeg,
            monitoredBidirectional = false,
            directionConfidence = DirectionConfidence.High,
        )
    }

    @Test
    fun luxembourgBoulevardFoire_onApproachTriggers() {
        val trace = GpsTraceFixtures.luxembourgBoulevardFoire()
        val zone = GpsTraceFixtures.zoneFromTrace(trace)
        val on = trace.samples.first { it.label == "on_approach" }
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = on.lat,
            vehLon = on.lon,
            vehSpeedKmH = on.speedKmH,
            vehBearing = on.bearingDeg,
            zone = zone,
        )
        assertTrue(eval.isInside, "Boulevard de la Foire approach must alert")
    }

    @Test
    fun luxembourgBoulevardFoire_parallelStreetNoTrigger() {
        val trace = GpsTraceFixtures.luxembourgBoulevardFoire()
        val zone = GpsTraceFixtures.zoneFromTrace(trace)
        val parallel = trace.samples.first { it.label == "parallel_street" }
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = parallel.lat,
            vehLon = parallel.lon,
            vehSpeedKmH = parallel.speedKmH,
            vehBearing = parallel.bearingDeg,
            zone = zone,
        )
        assertFalse(eval.isInside, "parallel street near Foire must not alert")
    }

    @Test
    fun a31Radar113_longMotorwayApproachTriggers() {
        val trace = GpsTraceFixtures.a31Radar113()
        val zone = GpsTraceFixtures.zoneFromTrace(trace)
        assertTrue(zone.radiusMeters >= 3500.0, "motorway VMA 130 → ≥4 km radius")
        val mid = trace.samples.first { it.label == "mid_approach" }
        val dist = haversineKm(mid.lat, mid.lon, trace.radarLat, trace.radarLon) * 1000.0
        assertTrue(dist in 800.0..3500.0, "mid sample should be ~1–3 km out, got $dist")
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = mid.lat,
            vehLon = mid.lon,
            vehSpeedKmH = mid.speedKmH,
            vehBearing = mid.bearingDeg,
            zone = zone,
        )
        assertTrue(eval.isInside, "A31 113 mid approach must alert")
    }

    @Test
    fun a31Radar113_farApproachStillTriggers() {
        val trace = GpsTraceFixtures.a31Radar113()
        val zone = GpsTraceFixtures.zoneFromTrace(trace)
        val far = trace.samples.first { it.label == "far_approach_3km" }
        val dist = haversineKm(far.lat, far.lon, trace.radarLat, trace.radarLon) * 1000.0
        assertTrue(dist >= 2500.0, "far sample should be ≥2.5 km, got $dist")
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = far.lat,
            vehLon = far.lon,
            vehSpeedKmH = far.speedKmH,
            vehBearing = far.bearingDeg,
            zone = zone,
        )
        assertTrue(eval.isInside, "A31 113 far (~3 km) approach must alert")
    }

    @Test
    fun a31Radar113_oppositeCarriagewayNoTrigger() {
        val trace = GpsTraceFixtures.a31Radar113()
        val zone = GpsTraceFixtures.zoneFromTrace(trace)
        val opp = trace.samples.first { it.label == "opposite_carriageway" }
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = opp.lat,
            vehLon = opp.lon,
            vehSpeedKmH = opp.speedKmH,
            vehBearing = opp.bearingDeg,
            zone = zone,
        )
        assertFalse(eval.isInside, "opposite direction on one-way A31 radar must not alert")
    }

    @Test
    fun audun51515_gpsNoiseThenTurnOffCancels() {
        val zone = audunZone51515()
        val path = zone.approachPaths.single()
        val onRoad = pointAlongPath(path, 0.4)
        val heading = headingTowardTip(path, onRoad)
        val noisy = DangerZoneTriangle.offsetMeters(onRoad.first, onRoad.second, heading + 90.0, 12.0)
        val jitter = OsmSpeedCameraDirection.normalizeBearing(heading + 10.0)
        assertTrue(
            DangerZoneEvaluator.evaluate(
                vehLat = noisy.first,
                vehLon = noisy.second,
                vehSpeedKmH = 62.0,
                vehBearing = jitter,
                zone = zone,
            ).isInside,
            "GPS noise within corridor should still alert",
        )
        val turned = OsmSpeedCameraDirection.normalizeBearing(heading + 100.0)
        assertFalse(
            DangerZoneEvaluator.evaluate(
                vehLat = onRoad.first,
                vehLon = onRoad.second,
                vehSpeedKmH = 55.0,
                vehBearing = turned,
                zone = zone,
            ).isInside,
            "turn-off before radar must cancel",
        )
    }

    @Test
    fun explainGivesOffRoadReasonForParallel() {
        val zone = audunZone51515()
        val path = zone.approachPaths.single()
        val onRoad = pointAlongPath(path, 0.4)
        val heading = headingTowardTip(path, onRoad)
        val offset = DangerZoneTriangle.offsetMeters(onRoad.first, onRoad.second, heading + 90.0, 90.0)
        val ex = DangerZoneExplainer.explain(
            vehLat = offset.first,
            vehLon = offset.second,
            vehSpeedKmH = 65.0,
            vehBearing = heading,
            zone = zone,
        )
        assertFalse(ex.evaluation.isInside)
        assertTrue(ex.rejectReason == ZoneMatchRejectReason.OffRoad, "got ${ex.rejectReason}")
    }
}
