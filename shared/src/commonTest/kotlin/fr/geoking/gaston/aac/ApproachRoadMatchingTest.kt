package fr.geoking.gaston.aac

import fr.geoking.gaston.shared.location.haversineKm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Road-corridor danger zones using Audun-le-Tiche fixtures (real OSM approaches).
 *
 * - 51515: unidirectional entrance (D16)
 * - 51514: bidirectional curve (D16) — both directions alert
 */
class ApproachRoadMatchingTest {

    private fun zoneFor(
        radarId: String,
        lat: Double,
        lon: Double,
        bidirectional: Boolean,
        vma: Int,
    ): DangerZone {
        val approaches = AudunApproachFixtures.approachesFor(radarId)
        val paths = approaches.map { it.path }
        val rings = RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(paths)
        val bearing = approaches.firstOrNull()?.bearingDeg
        return DangerZoneFactory.fromSpeedControlPoint(
            id = radarId,
            latitude = lat,
            longitude = lon,
            speedLimitKmH = vma,
            source = "fixture-audun",
        ).withRoadCorridor(rings, synthetic = false, paths = paths).copy(
            monitoredBearingDegrees = bearing,
            monitoredBidirectional = bidirectional,
            directionConfidence = DirectionConfidence.High,
        )
    }

    private fun pointAlongPath(
        path: List<Pair<Double, Double>>,
        fractionFromFar: Double,
    ): Pair<Double, Double> {
        // fractionFromFar 0 = far end, 1 = tip
        val targetDist = pathPathLength(path) * (1.0 - fractionFromFar.coerceIn(0.0, 1.0))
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

    private fun pathPathLength(path: List<Pair<Double, Double>>): Double {
        var s = 0.0
        for (i in 0 until path.size - 1) {
            s += haversineKm(path[i].first, path[i].second, path[i + 1].first, path[i + 1].second) * 1000.0
        }
        return s
    }

    private fun headingTowardTip(path: List<Pair<Double, Double>>, at: Pair<Double, Double>): Double =
        RadarRoadCorridorCalculator.headingTowardTipAlongPath(at.first, at.second, path)!!

    @Test
    fun audunFixturesLoaded() {
        assertEquals(1, AudunApproachFixtures.approachesFor("fr_radar_51515").size)
        assertEquals(2, AudunApproachFixtures.approachesFor("fr_radar_51514").size)
        assertTrue(AudunApproachFixtures.approachesFor("fr_radar_51514").all { it.path.size >= 4 })
    }

    @Test
    fun onRoadApproachTriggers_51515() {
        val zone = zoneFor(
            "fr_radar_51515",
            AudunApproachFixtures.RADAR_51515_LAT,
            AudunApproachFixtures.RADAR_51515_LON,
            bidirectional = false,
            vma = 70,
        )
        assertTrue(zone.usesRoadCorridor)
        val path = zone.approachPaths.single()
        val onRoad = pointAlongPath(path, fractionFromFar = 0.35)
        val heading = headingTowardTip(path, onRoad)
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = onRoad.first,
            vehLon = onRoad.second,
            vehSpeedKmH = 65.0,
            vehBearing = heading,
            zone = zone,
        )
        assertTrue(eval.isInside, "on-road approach must alert")
    }

    @Test
    fun onRoadApproachThroughCurveTriggers_51514() {
        val zone = zoneFor(
            "fr_radar_51514",
            AudunApproachFixtures.RADAR_51514_LAT,
            AudunApproachFixtures.RADAR_51514_LON,
            bidirectional = true,
            vma = 70,
        )
        assertEquals(2, zone.approachPaths.size)
        for (path in zone.approachPaths) {
            val onCurve = pointAlongPath(path, fractionFromFar = 0.4)
            val heading = headingTowardTip(path, onCurve)
            val eval = DangerZoneEvaluator.evaluate(
                vehLat = onCurve.first,
                vehLon = onCurve.second,
                vehSpeedKmH = 70.0,
                vehBearing = heading,
                zone = zone,
            )
            assertTrue(eval.isInside, "curve approach must alert")
        }
    }

    @Test
    fun nearbyParallelRoadDoesNotTrigger() {
        val zone = zoneFor(
            "fr_radar_51515",
            AudunApproachFixtures.RADAR_51515_LAT,
            AudunApproachFixtures.RADAR_51515_LON,
            bidirectional = false,
            vma = 70,
        )
        val path = zone.approachPaths.single()
        val onRoad = pointAlongPath(path, fractionFromFar = 0.4)
        val heading = headingTowardTip(path, onRoad)
        // Offset ~90 m perpendicular — parallel / side road outside ±40 m match width.
        val offset = DangerZoneTriangle.offsetMeters(onRoad.first, onRoad.second, heading + 90.0, 90.0)
        assertFalse(zone.contains(offset.first, offset.second))
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = offset.first,
            vehLon = offset.second,
            vehSpeedKmH = 65.0,
            vehBearing = heading,
            zone = zone,
        )
        assertFalse(eval.isInside, "parallel road must not alert")
    }

    @Test
    fun oppositeDirectionOnUnidirectionalDoesNotTrigger_51515() {
        val zone = zoneFor(
            "fr_radar_51515",
            AudunApproachFixtures.RADAR_51515_LAT,
            AudunApproachFixtures.RADAR_51515_LON,
            bidirectional = false,
            vma = 70,
        )
        val path = zone.approachPaths.single()
        val onRoad = pointAlongPath(path, fractionFromFar = 0.35)
        val toward = headingTowardTip(path, onRoad)
        val opposite = OsmSpeedCameraDirection.normalizeBearing(toward + 180.0)
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = onRoad.first,
            vehLon = onRoad.second,
            vehSpeedKmH = 65.0,
            vehBearing = opposite,
            zone = zone,
        )
        assertFalse(eval.isInside, "opposite direction on uni radar must not alert")
    }

    @Test
    fun bidirectionalTriggersBothWays_51514() {
        val zone = zoneFor(
            "fr_radar_51514",
            AudunApproachFixtures.RADAR_51514_LAT,
            AudunApproachFixtures.RADAR_51514_LON,
            bidirectional = true,
            vma = 70,
        )
        val bearings = zone.approachPaths.map { path ->
            val p = pointAlongPath(path, 0.35)
            headingTowardTip(path, p)
        }
        val delta = DangerZoneEvaluator.angleDifference(bearings[0], bearings[1])
        assertTrue(delta >= 120.0, "opposite approaches delta=$delta")

        for (path in zone.approachPaths) {
            val p = pointAlongPath(path, 0.35)
            val h = headingTowardTip(path, p)
            assertTrue(
                DangerZoneEvaluator.evaluate(
                    vehLat = p.first,
                    vehLon = p.second,
                    vehSpeedKmH = 70.0,
                    vehBearing = h,
                    zone = zone,
                ).isInside,
            )
        }
    }

    @Test
    fun gpsNoiseWithinCorridorStillTriggers() {
        val zone = zoneFor(
            "fr_radar_51515",
            AudunApproachFixtures.RADAR_51515_LAT,
            AudunApproachFixtures.RADAR_51515_LON,
            bidirectional = false,
            vma = 70,
        )
        val path = zone.approachPaths.single()
        val onRoad = pointAlongPath(path, 0.4)
        val heading = headingTowardTip(path, onRoad)
        // 15 m lateral noise + 12° heading jitter — still inside match width / tolerance.
        val noisy = DangerZoneTriangle.offsetMeters(onRoad.first, onRoad.second, heading + 90.0, 15.0)
        val jitterHeading = OsmSpeedCameraDirection.normalizeBearing(heading + 12.0)
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = noisy.first,
            vehLon = noisy.second,
            vehSpeedKmH = 60.0,
            vehBearing = jitterHeading,
            zone = zone,
        )
        assertTrue(eval.isInside, "GPS noise within corridor should still alert")
    }

    @Test
    fun turnOffBeforeRadarDoesNotTrigger() {
        val zone = zoneFor(
            "fr_radar_51515",
            AudunApproachFixtures.RADAR_51515_LAT,
            AudunApproachFixtures.RADAR_51515_LON,
            bidirectional = false,
            vma = 70,
        )
        val path = zone.approachPaths.single()
        val onRoad = pointAlongPath(path, 0.5)
        // Abrupt turn: heading ~90° off the approach toward tip.
        val toward = headingTowardTip(path, onRoad)
        val turned = OsmSpeedCameraDirection.normalizeBearing(toward + 95.0)
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = onRoad.first,
            vehLon = onRoad.second,
            vehSpeedKmH = 50.0,
            vehBearing = turned,
            zone = zone,
        )
        assertFalse(eval.isInside, "turning off the approach must cancel alert")
    }

    @Test
    fun corridorRingsReplaceDiscForMap() {
        val zone = zoneFor(
            "fr_radar_51514",
            AudunApproachFixtures.RADAR_51514_LAT,
            AudunApproachFixtures.RADAR_51514_LON,
            bidirectional = true,
            vma = 70,
        )
        assertTrue(zone.corridorRings.isNotEmpty())
        // Point far off-road but inside ExtraUrban disc radius must NOT be contained.
        val side = DangerZoneTriangle.offsetMeters(
            AudunApproachFixtures.RADAR_51514_LAT,
            AudunApproachFixtures.RADAR_51514_LON,
            90.0,
            200.0,
        )
        assertTrue(
            haversineKm(
                AudunApproachFixtures.RADAR_51514_LAT,
                AudunApproachFixtures.RADAR_51514_LON,
                side.first,
                side.second,
            ) * 1000.0 < zone.radiusMeters,
        )
        assertFalse(zone.contains(side.first, side.second))
    }
}
