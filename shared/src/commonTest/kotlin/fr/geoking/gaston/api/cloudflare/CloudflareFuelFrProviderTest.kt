package fr.geoking.gaston.api.cloudflare

import fr.geoking.gaston.poi.PoiCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CloudflareFuelFrProviderTest {

    @Test
    fun toPoi_preservesBrandHighwayOpen24hAndFuels() {
        val dto = FuelFrStationDto(
            id = "57280001",
            name = "Auchan Semécourt",
            brand = "Auchan",
            brandSource = "gas_api",
            lat = 49.199,
            lon = 6.15,
            address = "VOIE ROMAINE, 57280, Semécourt",
            isOnHighway = false,
            open24h = true,
            fuels = listOf(
                FuelFrFuelDto(
                    name = "Gazole",
                    price = 1.65,
                    updatedAt = "2026-12-28 08:00:00",
                    outOfStock = false,
                ),
                FuelFrFuelDto(
                    name = "E10",
                    price = 0.0,
                    updatedAt = null,
                    outOfStock = true,
                    shortageType = "temporaire",
                ),
            ),
            source = "CloudflareFuelFr",
        )

        val poi = dto.toPoi()
        assertNotNull(poi)
        assertEquals("57280001", poi.id)
        assertEquals("57280001", poi.refId)
        assertEquals("Auchan", poi.brand)
        assertEquals("Auchan Semécourt", poi.name)
        assertEquals(false, poi.isOnHighway)
        assertEquals(true, poi.amenities?.open24h)
        assertEquals(PoiCategory.Gas, poi.poiCategory)
        assertEquals("CloudflareFuelFr", poi.source)
        val fuels = poi.fuelPrices
        assertNotNull(fuels)
        assertEquals(2, fuels.size)
        assertEquals(1.65, fuels[0].price)
        assertEquals(false, fuels[0].outOfStock)
        assertTrue(fuels[1].outOfStock)
    }

    @Test
    fun toPoi_highwayFlagMapsToIsOnHighway() {
        val poi = FuelFrStationDto(
            id = "1",
            name = "Total Aire",
            brand = "Total",
            lat = 48.0,
            lon = 2.0,
            isOnHighway = true,
            open24h = false,
        ).toPoi()
        assertNotNull(poi)
        assertEquals(true, poi.isOnHighway)
        assertEquals(true, poi.amenities?.motorwayIndicator)
    }
}
