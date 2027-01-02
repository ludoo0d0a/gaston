package fr.geoking.gaston.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GAS-39: corridor paint must be danger red/orange like the web map — never black casing,
 * never the old opaque blue that read as black borders on road casings.
 */
class RadarCorridorStyleTest {

    @Test
    fun fillIsDangerRedFamily() {
        // Web danger-fill #e53935
        assertEquals(0xE5, (RadarCorridorStyle.FILL_RGB shr 16) and 0xFF)
        assertEquals(0x39, (RadarCorridorStyle.FILL_RGB shr 8) and 0xFF)
        assertEquals(0x35, RadarCorridorStyle.FILL_RGB and 0xFF)
        assertTrue(RadarCorridorStyle.FILL_OPACITY in 0.15f..0.40f)
    }

    @Test
    fun strokeIsDangerRedNotBlack() {
        // Web danger-outline #c62828
        assertEquals(0xC6, (RadarCorridorStyle.STROKE_RGB shr 16) and 0xFF)
        assertEquals(0x28, (RadarCorridorStyle.STROKE_RGB shr 8) and 0xFF)
        assertEquals(0x28, RadarCorridorStyle.STROKE_RGB and 0xFF)
        val strokeRgb = RadarCorridorStyle.STROKE_ARGB and 0x00FFFFFF
        assertNotEquals(0, strokeRgb)
        assertTrue(
            "stroke must not be near-black",
            ((strokeRgb shr 16) and 0xFF) > 0x40,
        )
        assertTrue(RadarCorridorStyle.LINE_WIDTH <= 3.0f)
    }

    @Test
    fun notLegacyBlue() {
        assertNotEquals(0xFF2563EB.toInt(), RadarCorridorStyle.FILL_RGB)
        assertNotEquals(0xFF1D4ED8.toInt(), RadarCorridorStyle.STROKE_RGB)
        assertNotEquals(0xFF1D4ED8.toInt(), RadarCorridorStyle.STROKE_ARGB)
    }
}
