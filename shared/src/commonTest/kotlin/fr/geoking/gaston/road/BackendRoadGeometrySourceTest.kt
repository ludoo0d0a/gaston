package fr.geoking.gaston.road

import fr.geoking.gaston.api.radars.RadarRoadsApproach
import fr.geoking.gaston.road.BackendRoadGeometrySource.Companion.toRoadPolyline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BackendRoadGeometrySourceTest {

    @Test
    fun toRoadPolyline_mapsLonLatToLatLonAndMetadata() {
        val approach = RadarRoadsApproach(
            id = "osm:fr_radar_1:way/100:toward_radar",
            radarId = "fr_radar_1",
            provider = "osm",
            providerFeatureId = "way/100",
            roadClass = "primary",
            name = "Avenue Foch",
            ref = "D400",
            maxspeed = 50,
            oneway = 0,
            direction = "toward_radar",
            coordinates = listOf(
                listOf(6.18, 48.692),
                listOf(6.184, 48.694),
            ),
        )
        val poly = approach.toRoadPolyline()
        assertNotNull(poly)
        assertEquals("primary", poly.highwayType)
        assertEquals("Avenue Foch", poly.name)
        assertEquals(50, poly.maxspeed)
        assertEquals(false, poly.oneway)
        assertEquals("toward_radar", poly.direction)
        assertEquals("osm", poly.provider)
        assertEquals(48.692, poly.points.first().first, 1e-6)
        assertEquals(6.18, poly.points.first().second, 1e-6)
        assertTrue(poly.id > 0)
    }

    @Test
    fun stableLongId_isDeterministic() {
        val a = BackendRoadGeometrySource.stableLongId("osm:x:way/1:toward_radar")
        val b = BackendRoadGeometrySource.stableLongId("osm:x:way/1:toward_radar")
        assertEquals(a, b)
    }
}
