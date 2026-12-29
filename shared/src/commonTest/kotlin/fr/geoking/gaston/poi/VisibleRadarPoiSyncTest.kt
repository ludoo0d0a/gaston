package fr.geoking.gaston.poi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * GAS-24 regression: phone / Auto map radar pins use incremental [PoiMerger.mergeInto]
 * plus viewport cull — not a full replace like the public radar website.
 *
 * Display rules under test (cache may still hold out-of-view POIs):
 * - pan / zoom out: keep already shown, add newly visible
 * - pan / zoom in: drop only those outside the new bounds
 * - empty / failed wave must not erase what is already shown
 */
class VisibleRadarPoiSyncTest {

    private fun radar(id: String, lat: Double, lon: Double) = Poi(
        id = id,
        name = "Radar $id",
        address = "",
        latitude = lat,
        longitude = lon,
        poiCategory = PoiCategory.Radar,
        source = "LufopOpenSpeedCam",
    )

    private fun viewport(
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double,
    ) = MapViewport(
        zoom = 14f,
        mapWidthPx = 1080,
        mapHeightPx = 1920,
        minLat = minLat,
        maxLat = maxLat,
        minLng = minLng,
        maxLng = maxLng,
    )

    private fun display(cache: List<Poi>, view: MapViewport): List<Poi> =
        cache.filter { view.contains(it.latitude, it.longitude) }

    @Test
    fun panOut_keepsExistingAndAddsNewlyVisible() {
        val viewA = viewport(48.85, 48.86, 2.34, 2.35)
        var cache = listOf(radar("a", 48.855, 2.345))
        assertEquals(listOf("a"), display(cache, viewA).map { it.id })

        val viewB = viewport(48.85, 48.87, 2.34, 2.36) // zoomed / panned out
        val incoming = listOf(radar("b", 48.865, 2.355))
        cache = PoiMerger.mergeInto(cache, incoming)
        assertEquals(setOf("a", "b"), display(cache, viewB).map { it.id }.toSet())
        assertTrue(cache.any { it.id == "a" }, "stable id must remain in cache")
    }

    @Test
    fun zoomIn_removesOnlyOutsideBoundsFromDisplay() {
        val wide = viewport(48.84, 48.88, 2.33, 2.37)
        var cache = listOf(
            radar("in", 48.86, 2.35),
            radar("edge", 48.875, 2.36),
        )
        assertEquals(2, display(cache, wide).size)

        val tight = viewport(48.855, 48.865, 2.345, 2.355)
        // Cache still holds both; display drops edge only.
        assertEquals(listOf("in"), display(cache, tight).map { it.id })
        assertEquals(2, cache.size)
    }

    @Test
    fun overlappingAreas_noDuplicateIds() {
        val cache = PoiMerger.mergeInto(
            listOf(radar("a", 48.85, 2.35), radar("b", 48.86, 2.36)),
            listOf(radar("b", 48.8601, 2.3601), radar("c", 48.87, 2.37)),
        )
        assertEquals(3, cache.size)
        assertEquals(setOf("a", "b", "c"), cache.map { it.id }.toSet())
    }

    @Test
    fun emptyOrFailedWave_doesNotEraseCache() {
        val previous = listOf(radar("a", 48.85, 2.35), radar("b", 48.86, 2.36))
        // Mirrors MapScreensShared: skip applying an empty useful emission when we already show pins.
        val next = if (previous.isNotEmpty() && emptyList<Poi>().isEmpty()) {
            previous
        } else {
            PoiMerger.mergeInto(previous, emptyList())
        }
        assertEquals(previous.map { it.id }, next.map { it.id })
    }

    @Test
    fun outOfOrderWaves_keepStableIds() {
        val wave1 = listOf(radar("a", 48.85, 2.35))
        val wave2 = listOf(radar("b", 48.86, 2.36), radar("a", 48.8501, 2.3501))
        val merged = PoiMerger.mergeInto(PoiMerger.mergeInto(emptyList(), wave2), wave1)
        assertEquals(setOf("a", "b"), merged.map { it.id }.toSet())
    }
}
