package fr.geoking.gaston.api.cloudflare

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CloudflareFuelFrClientPrecisionTest {

    @Test
    fun fuelFrPrecisionIsGeohash4() {
        assertEquals(4, CloudflareFuelFrClient.FUEL_FR_PRECISION)
    }

    @Test
    fun cellsForViewportUsesPrecision4() {
        val cells = CloudflareFuelFrClient.cellsForViewport(
            latitude = 48.8566,
            longitude = 2.3522,
            radiusKm = 10.0,
        )
        assertTrue(cells.isNotEmpty())
        for (cell in cells) {
            assertEquals(4, cell.length, "expected geohash-4 cell, got $cell")
        }
    }
}
