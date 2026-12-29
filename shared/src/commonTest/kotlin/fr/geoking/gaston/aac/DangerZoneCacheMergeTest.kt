package fr.geoking.gaston.aac

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * GAS-24: incremental danger-zone cache — add / keep / remove without corridor blink.
 */
class DangerZoneCacheMergeTest {

    private fun zone(
        id: String,
        lat: Double,
        lon: Double,
        radiusMeters: Double = 300.0,
        rings: List<List<Pair<Double, Double>>> = emptyList(),
        paths: List<List<Pair<Double, Double>>> = emptyList(),
    ) = DangerZone(
        id = id,
        centerLatitude = lat,
        centerLongitude = lon,
        radiusMeters = radiusMeters,
        speedLimitKmH = 90,
        kind = DangerZoneKind.SpeedControlArea,
        source = "test",
        roadClass = RoadNetworkClass.ExtraUrban,
        corridorRings = rings,
        approachPaths = paths,
    )

    private val sampleRing = listOf(
        48.84 to 2.34,
        48.84 to 2.36,
        48.86 to 2.36,
        48.86 to 2.34,
        48.84 to 2.34,
    )
    private val samplePath = listOf(48.84 to 2.35, 48.85 to 2.35)

    @Test
    fun emptyIncoming_neverErasesPrevious() {
        val previous = listOf(
            zone("a", 48.85, 2.35, rings = listOf(sampleRing), paths = listOf(samplePath)),
        )
        val merged = DangerZoneCacheMerge.merge(
            previous = previous,
            incoming = emptyList(),
            latitude = 48.86,
            longitude = 2.36,
            radiusKm = 8.0,
        )
        assertEquals(previous, merged)
        assertTrue(merged.single().corridorRings.isNotEmpty())
    }

    @Test
    fun overlappingRefresh_preservesCorridorAndApproach() {
        val previous = listOf(
            zone("a", 48.85, 2.35, rings = listOf(sampleRing), paths = listOf(samplePath)),
            zone("b", 48.851, 2.351),
        )
        val incoming = listOf(
            zone("a", 48.8501, 2.3501), // same id, no enrichment yet
            zone("c", 48.852, 2.352),
        )
        val merged = DangerZoneCacheMerge.merge(
            previous = previous,
            incoming = incoming,
            latitude = 48.85,
            longitude = 2.35,
            radiusKm = 8.0,
        )
        val byId = merged.associateBy { it.id }
        assertEquals(setOf("a", "b", "c"), byId.keys)
        assertEquals(listOf(sampleRing), byId.getValue("a").corridorRings)
        assertEquals(listOf(samplePath), byId.getValue("a").approachPaths)
        assertEquals(48.8501, byId.getValue("a").centerLatitude, 1e-9)
    }

    @Test
    fun panAddsNew_keepsInRange_removesFar() {
        val previous = listOf(
            zone("keep", 48.85, 2.35, rings = listOf(sampleRing)),
            zone("far", 49.20, 2.80, rings = listOf(sampleRing)),
        )
        val incoming = listOf(
            zone("new", 48.86, 2.36),
        )
        val merged = DangerZoneCacheMerge.merge(
            previous = previous,
            incoming = incoming,
            latitude = 48.86,
            longitude = 2.36,
            radiusKm = 8.0,
        )
        val ids = merged.map { it.id }.toSet()
        assertTrue("keep" in ids)
        assertTrue("new" in ids)
        assertTrue("far" !in ids)
        assertTrue(merged.first { it.id == "keep" }.corridorRings.isNotEmpty())
    }

    @Test
    fun outOfOrderWaves_sameIdsStayStable() {
        val first = listOf(zone("a", 48.85, 2.35), zone("b", 48.86, 2.36))
        val afterLate = DangerZoneCacheMerge.merge(
            previous = first,
            incoming = listOf(zone("b", 48.8601, 2.3601), zone("a", 48.8501, 2.3501)),
            latitude = 48.85,
            longitude = 2.35,
            radiusKm = 10.0,
        )
        assertEquals(setOf("a", "b"), afterLate.map { it.id }.toSet())
    }

    @Test
    fun zoomInStyle_dropsOnlyOutsideRadius() {
        val previous = listOf(
            zone("in", 48.850, 2.350, rings = listOf(sampleRing)),
            zone("edge", 48.900, 2.350, rings = listOf(sampleRing)),
        )
        // Smaller radius around same center — edge leaves retention, in stays.
        val merged = DangerZoneCacheMerge.merge(
            previous = previous,
            incoming = listOf(zone("in", 48.850, 2.350)),
            latitude = 48.850,
            longitude = 2.350,
            radiusKm = 2.0,
        )
        assertEquals(listOf("in"), merged.map { it.id })
        assertTrue(merged.single().corridorRings.isNotEmpty())
    }
}
