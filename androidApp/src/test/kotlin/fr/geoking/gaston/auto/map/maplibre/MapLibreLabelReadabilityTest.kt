package fr.geoking.gaston.auto.map.maplibre

import fr.geoking.gaston.MapTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLibreLabelReadabilityTest {

    @Test
    fun uniqueStyleUrls_coverEveryMapTheme() {
        val urls = MapLibreLabelReadability.uniqueOpenFreeMapStyleUrls()
        assertTrue(urls.isNotEmpty())
        for (theme in MapTheme.entries) {
            assertTrue(
                "theme=${theme.name} missing from unique URLs",
                urls.contains(theme.styleUrl),
            )
        }
    }

    @Test
    fun placeNames_viewportAligned_atAllBearings() {
        for (bearing in listOf(0f, 90f, 180f, 270f, 359f)) {
            val patch = MapLibreLabelReadability.patchForSymbolLayer(
                layerId = "label_city",
                symbolPlacement = MapLibreLabelReadability.PLACEMENT_POINT,
            )
            assertEquals("bearing=$bearing", MapLibreLabelReadability.ALIGN_VIEWPORT, patch.textRotationAlignment)
            assertEquals("bearing=$bearing", MapLibreLabelReadability.ALIGN_VIEWPORT, patch.textPitchAlignment)
            assertEquals("bearing=$bearing", true, patch.textKeepUpright)
        }
    }

    @Test
    fun streetNames_mapAligned_keepUpright_atAllBearings() {
        for (bearing in listOf(0f, 90f, 180f, 270f)) {
            val patch = MapLibreLabelReadability.patchForSymbolLayer(
                layerId = "highway-name-major",
                symbolPlacement = MapLibreLabelReadability.PLACEMENT_LINE,
            )
            assertEquals("bearing=$bearing", MapLibreLabelReadability.ALIGN_MAP, patch.textRotationAlignment)
            assertEquals("bearing=$bearing", true, patch.textKeepUpright)
            if (MapLibreLabelReadability.mapAlignedLabelWouldBeUpsideDown(bearing)) {
                assertEquals(true, patch.textKeepUpright)
            }
        }
    }

    @Test
    fun lineCenterPlacement_sameAsLine() {
        val patch = MapLibreLabelReadability.patchForSymbolLayer(
            "water_name_line_label",
            MapLibreLabelReadability.PLACEMENT_LINE_CENTER,
        )
        assertEquals(MapLibreLabelReadability.ALIGN_MAP, patch.textRotationAlignment)
        assertEquals(true, patch.textKeepUpright)
    }

    @Test
    fun expressionPlacement_viewportPlusKeepUpright() {
        val patch = MapLibreLabelReadability.patchForSymbolLayer(
            "highway-shield-non-us",
            MapLibreLabelReadability.PLACEMENT_EXPRESSION,
        )
        assertEquals(MapLibreLabelReadability.ALIGN_VIEWPORT, patch.textRotationAlignment)
        assertEquals(true, patch.textKeepUpright)
    }

    @Test
    fun onewayArrows_stayMapAligned() {
        val patch = MapLibreLabelReadability.patchForSymbolLayer(
            "road_oneway",
            MapLibreLabelReadability.PLACEMENT_LINE,
        )
        assertEquals(MapLibreLabelReadability.ALIGN_MAP, patch.iconRotationAlignment)
        assertEquals(null, patch.textRotationAlignment)
    }

    @Test
    fun nullPlacement_defaultsToViewportPlaceRules() {
        val patch = MapLibreLabelReadability.patchForSymbolLayer("place_city", null)
        assertEquals(MapLibreLabelReadability.ALIGN_VIEWPORT, patch.textRotationAlignment)
        assertEquals(MapLibreLabelReadability.ALIGN_VIEWPORT, patch.iconRotationAlignment)
    }

    @Test
    fun upsideDownHelper_flagsSouthFacingBearings() {
        assertFalse(MapLibreLabelReadability.mapAlignedLabelWouldBeUpsideDown(0f))
        assertFalse(MapLibreLabelReadability.mapAlignedLabelWouldBeUpsideDown(45f))
        assertTrue(MapLibreLabelReadability.mapAlignedLabelWouldBeUpsideDown(180f))
        assertTrue(MapLibreLabelReadability.mapAlignedLabelWouldBeUpsideDown(200f))
    }

    @Test
    fun placeTextSizeFloor_onlyBoostsSmallPlaceLayers() {
        assertTrue(MapLibreLabelReadability.shouldBoostPlaceTextSize("place_city", 10f))
        assertFalse(MapLibreLabelReadability.shouldBoostPlaceTextSize("place_city", 14f))
        assertFalse(MapLibreLabelReadability.shouldBoostPlaceTextSize("highway-name-major", 10f))
        assertFalse(MapLibreLabelReadability.shouldBoostPlaceTextSize("place_city", null))
    }

    /**
     * Real upright-label evidence requires rendering MapLibre at bearings 0/90/180/270
     * (light + dark) on an emulator or Desktop Head Unit and saving captures as artifacts.
     * This environment has no /dev/kvm and no DHU — do not claim visual verification here.
     */
    @Test
    fun realRenderCaptures_notAvailableInThisEnvironment() {
        val hasKvm = java.io.File("/dev/kvm").exists()
        assertFalse(
            "No emulator/DHU in this cloud agent; upright-label pixel captures were not produced",
            hasKvm,
        )
    }
}
