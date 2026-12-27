package fr.geoking.gaston.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapScaleMathTest {

    @Test
    fun mapLibre512IsHalfOfClassic256MetersPerDp() {
        val lat = 48.8566
        val zoom = 12f
        val classic256 = MapScaleMath.metersPerDp(zoom, lat, tileSize = 256.0)
        val mapLibre = MapScaleMath.metersPerDp(zoom, lat, tileSize = 512.0)
        assertEquals(classic256 / 2.0, mapLibre, classic256 * 1e-9)
    }

    @Test
    fun parisZoom12UsesOneKmNotTwoKm() {
        // With the old 256-only formula this labelled ~2 km; MapLibre 512 → ~1 km.
        val result = MapScaleMath.compute(zoom = 12f, latitude = 48.8566)
        assertEquals("1 km", result.label)
        assertEquals(1000.0, result.distanceMeters, 0.0)
        assertTrue(result.widthDp in 40.0..120.0)
    }
}
