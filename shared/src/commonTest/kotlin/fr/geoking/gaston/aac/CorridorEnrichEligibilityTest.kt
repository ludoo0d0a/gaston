package fr.geoking.gaston.aac

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * GAS-39: map enrich radius must follow the map query circle, not alert radius + 3 km.
 */
class CorridorEnrichEligibilityTest {

    @Test
    fun aacPath_usesZoneRadiusPlusPad() {
        // Urban VMA ≤50 → 300 m alert radius → enrich only within 3.3 km (legacy).
        val max = CorridorEnrichEligibility.maxDistanceMeters(
            zoneRadiusMeters = DangerZoneDistances.URBAN_METERS,
            mapQueryRadiusMeters = null,
        )
        assertEquals(DangerZoneDistances.URBAN_METERS + CorridorEnrichEligibility.AAC_PREFETCH_PAD_METERS, max)
        assertTrue(CorridorEnrichEligibility.isInRange(3_200.0, DangerZoneDistances.URBAN_METERS, null))
        assertFalse(CorridorEnrichEligibility.isInRange(3_400.0, DangerZoneDistances.URBAN_METERS, null))
    }

    @Test
    fun mapPath_usesQueryRadiusEvenForUrbanZones() {
        // Phone map asks for 12 km of corridors — a VMA 50 radar at 5 km must still enrich.
        val mapR = 12_000.0
        assertTrue(
            CorridorEnrichEligibility.isInRange(
                distanceMeters = 5_000.0,
                zoneRadiusMeters = DangerZoneDistances.URBAN_METERS,
                mapQueryRadiusMeters = mapR,
            ),
        )
        assertTrue(
            CorridorEnrichEligibility.isInRange(
                distanceMeters = 11_900.0,
                zoneRadiusMeters = DangerZoneDistances.URBAN_METERS,
                mapQueryRadiusMeters = mapR,
            ),
        )
        assertFalse(
            CorridorEnrichEligibility.isInRange(
                distanceMeters = 12_100.0,
                zoneRadiusMeters = DangerZoneDistances.URBAN_METERS,
                mapQueryRadiusMeters = mapR,
            ),
        )
    }

    @Test
    fun mapPath_ignoresAlertRadiusWhenQueryProvided() {
        val urbanOnly = CorridorEnrichEligibility.maxDistanceMeters(
            zoneRadiusMeters = DangerZoneDistances.URBAN_METERS,
            mapQueryRadiusMeters = null,
        )
        val map = CorridorEnrichEligibility.maxDistanceMeters(
            zoneRadiusMeters = DangerZoneDistances.URBAN_METERS,
            mapQueryRadiusMeters = 12_000.0,
        )
        assertTrue(map > urbanOnly, "map query must outrank the tight AAC prefetch")
        assertEquals(12_000.0, map)
    }
}
