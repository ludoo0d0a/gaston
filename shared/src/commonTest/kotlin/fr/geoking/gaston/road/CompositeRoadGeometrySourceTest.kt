package fr.geoking.gaston.road

import fr.geoking.gaston.aac.RoadNetworkClass
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class CompositeRoadGeometrySourceTest {

    private class FixedSource(private val roads: List<RoadPolyline>) : RoadGeometrySource {
        var calls = 0
        override suspend fun fetchRoadsNear(
            latitude: Double,
            longitude: Double,
            radiusKm: Double,
        ): List<RoadPolyline> {
            calls++
            return roads
        }

        override suspend fun fetchRoadsAround(
            latitude: Double,
            longitude: Double,
            radiusMeters: Double,
            roadClass: RoadNetworkClass,
        ): List<RoadPolyline> {
            calls++
            return roads
        }

        override suspend fun clearCache() {}
    }

    @Test
    fun prefersPrimaryWhenNonEmpty() = runBlocking {
        val primary = FixedSource(
            listOf(RoadPolyline(1, "primary", "A", listOf(1.0 to 2.0, 1.1 to 2.1), provider = "osm")),
        )
        val fallback = FixedSource(
            listOf(RoadPolyline(2, "motorway", "B", listOf(3.0 to 4.0, 3.1 to 4.1))),
        )
        val composite = CompositeRoadGeometrySource(primary, fallback)
        val roads = composite.fetchRoadsNear(48.0, 6.0, 1.0)
        assertEquals(1, roads.size)
        assertEquals("A", roads.first().name)
        assertEquals(1, primary.calls)
        assertEquals(0, fallback.calls)
    }

    @Test
    fun fallsBackWhenPrimaryEmpty() = runBlocking {
        val primary = FixedSource(emptyList())
        val fallback = FixedSource(
            listOf(RoadPolyline(2, "motorway", "B", listOf(3.0 to 4.0, 3.1 to 4.1))),
        )
        val composite = CompositeRoadGeometrySource(primary, fallback)
        val roads = composite.fetchRoadsAround(48.0, 6.0, 500.0, RoadNetworkClass.Motorway)
        assertEquals("B", roads.first().name)
        assertEquals(1, fallback.calls)
    }
}
