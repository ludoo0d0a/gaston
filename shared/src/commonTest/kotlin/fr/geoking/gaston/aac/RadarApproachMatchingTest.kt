package fr.geoking.gaston.aac

import fr.geoking.gaston.road.RoadPolyline
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadarApproachMatchingTest {

    @Test
    fun normalizeStripsFeedPrefixes() {
        assertTrue(RadarApproachMatching.normalizeRadarId("fr_dz_12014") == "12014")
        assertTrue(RadarApproachMatching.normalizeRadarId("fr_radar_12014") == "12014")
        assertTrue(RadarApproachMatching.normalizeRadarId("osc_radar_99") == "99")
    }

    @Test
    fun radarIdsCompatibleAcrossFrDzAndFrRadar() {
        assertTrue(RadarApproachMatching.radarIdsCompatible("fr_radar_12014", "fr_dz_12014"))
        assertTrue(RadarApproachMatching.radarIdsCompatible("fr_dz_12014", "fr_dz_12014"))
        assertFalse(RadarApproachMatching.radarIdsCompatible("fr_radar_1", "fr_dz_2"))
        assertFalse(RadarApproachMatching.radarIdsCompatible(null, "fr_dz_1"))
    }

    @Test
    fun matchesZoneByNormalizedId() {
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "fr_dz_12014",
            latitude = 48.85,
            longitude = 2.35,
            speedLimitKmH = 50,
            source = "FranceRadars",
        )
        val road = RoadPolyline(
            id = 1L,
            highwayType = "primary",
            name = null,
            points = listOf(48.84 to 2.35, 48.85 to 2.35),
            direction = "toward_radar",
            radarId = "fr_radar_12014",
        )
        assertTrue(RadarApproachMatching.matchesZone(road, zone))
    }

    @Test
    fun matchesZoneByTipProximityWhenIdsDiffer() {
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "fr_dz_lufop_abc",
            latitude = 48.85,
            longitude = 2.35,
            speedLimitKmH = 50,
            source = "FranceRadars",
        )
        val near = RoadPolyline(
            id = 2L,
            highwayType = "residential",
            name = null,
            points = listOf(48.849 to 2.35, 48.8505 to 2.3501),
            direction = "toward_radar",
            radarId = "fr_radar_99999",
        )
        val far = RoadPolyline(
            id = 3L,
            highwayType = "residential",
            name = null,
            points = listOf(48.84 to 2.35, 48.90 to 2.40),
            direction = "toward_radar",
            radarId = "fr_radar_99999",
        )
        assertTrue(RadarApproachMatching.matchesZone(near, zone))
        assertFalse(RadarApproachMatching.matchesZone(far, zone))
    }

    @Test
    fun tipProximity_allowsLufopDriftUpTo500m() {
        // ~400 m east of zone — outside the old 250 m tip window, inside GAS-39 500 m.
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "osc_radar_203301",
            latitude = 49.212,
            longitude = 6.160,
            speedLimitKmH = 50,
            source = "Lufop",
        )
        val tipLon = 6.160 + (400.0 / (111_000.0 * kotlin.math.cos(49.212 * kotlin.math.PI / 180.0)))
        val drifted = RoadPolyline(
            id = 4L,
            highwayType = "primary",
            name = null,
            points = listOf(49.210 to tipLon, 49.212 to tipLon),
            direction = "toward_radar",
            radarId = "fr_radar_51555",
        )
        assertTrue(
            RadarApproachMatching.tipNearZone(drifted, zone.centerLatitude, zone.centerLongitude),
        )
        assertTrue(RadarApproachMatching.matchesZone(drifted, zone))
    }
}
