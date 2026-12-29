package fr.geoking.gaston.auto.map.maplibre

import fr.geoking.gaston.MapTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoMapStyleUrlDarkModeTest {

    @Test
    fun resolveThemeForDarkness_keepsPreferredWhenMatching() {
        assertEquals(MapTheme.Voyager, resolveThemeForDarkness(MapTheme.Voyager, wantDark = false))
        assertEquals(MapTheme.Dark, resolveThemeForDarkness(MapTheme.Dark, wantDark = true))
        assertEquals(MapTheme.Fiord, resolveThemeForDarkness(MapTheme.Fiord, wantDark = true))
    }

    @Test
    fun resolveThemeForDarkness_swapsWhenHostDisagrees() {
        val light = resolveThemeForDarkness(MapTheme.Dark, wantDark = false)
        assertFalse(light.isDark)
        val dark = resolveThemeForDarkness(MapTheme.Voyager, wantDark = true)
        assertTrue(dark.isDark)
    }

    @Test
    fun allResolvedThemes_remainOpenFreeMap() {
        for (theme in MapTheme.entries) {
            for (wantDark in listOf(true, false)) {
                val resolved = resolveThemeForDarkness(theme, wantDark)
                assertTrue(resolved.styleUrl.contains("openfreemap.org"))
                assertEquals(wantDark, resolved.isDark)
            }
        }
    }
}
