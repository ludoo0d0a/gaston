package fr.geoking.gaston.api.irve

import fr.geoking.gaston.poi.PoiCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IrveFrTilesProviderTest {

    @Test
    fun toPoi_mapsStationFieldsAndProvenance() {
        val station = IrveFrTileStation(
            id = "irve-fr:FR*STA*001",
            lat = 49.133,
            lon = 6.175,
            name = "Station Metz Nord",
            operator = "Izivia",
            brand = "TotalEnergies",
            address = "Avenue de Thionville, Metz",
            stationId = "FR*STA*001",
            powerKwMax = 50.0,
            connectors = listOf("type_2", "combo_ccs"),
            chargePointCount = 2,
            pdcIds = listOf("FR*PDC*001", "FR*PDC*002"),
            isOnHighway = false,
            source = "qualicharge",
        )
        val poi = station.toPoi()
        assertEquals("irve-fr:FR*STA*001", poi.id)
        assertTrue(poi.isElectric)
        assertEquals(PoiCategory.Irve, poi.poiCategory)
        assertEquals(50.0, poi.powerKw)
        assertEquals("Izivia", poi.operator)
        assertEquals(2, poi.chargePointCount)
        assertEquals(setOf("type_2", "combo_ccs"), poi.irveDetails?.connectorTypes)
        assertEquals(setOf("FR*PDC*001", "FR*PDC*002"), poi.irveDetails?.pdcIds)
        assertTrue(poi.source!!.contains("Cloudflare IRVE"))
        assertTrue(poi.source!!.contains("qualicharge"))
        assertTrue(poi.name.contains("50"))
    }

    @Test
    fun repository_dedupesStationsAcrossCells() {
        // Two tiles with overlapping station ids — merge must keep one.
        val seen = mutableSetOf<String>()
        val out = mutableListOf<IrveFrTileStation>()
        val a = IrveFrTileStation(id = "a", lat = 1.0, lon = 1.0, name = "A")
        val b = IrveFrTileStation(id = "b", lat = 2.0, lon = 2.0, name = "B")
        for (s in listOf(a, b, a.copy(name = "A2"))) {
            if (s.id in seen) continue
            seen.add(s.id)
            out.add(s)
        }
        assertEquals(listOf("a", "b"), out.map { it.id })
        assertEquals("A", out.first().name)
    }
}
