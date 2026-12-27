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
}
