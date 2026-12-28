package fr.geoking.gaston.ui.map

import fr.geoking.gaston.poi.radiusKmFromMapViewport

/**
 * Last phone-map camera the user looked at.
 * Radar debug falls back to this when GPS is unavailable, and reuses its zoom when
 * centering on GPS at open; after the user pans/zooms, the active camera drives queries.
 */
object LastMapCameraStore {
    @Volatile
    var latest: MapCameraSample? = null
        private set

    @Volatile
    var mapWidthPx: Int = 0
        private set

    @Volatile
    var mapHeightPx: Int = 0
        private set

    fun update(sample: MapCameraSample, widthPx: Int = mapWidthPx, heightPx: Int = mapHeightPx) {
        latest = sample
        if (widthPx > 0) mapWidthPx = widthPx
        if (heightPx > 0) mapHeightPx = heightPx
    }

    fun update(lat: Double, lon: Double, zoom: Float, widthPx: Int = mapWidthPx, heightPx: Int = mapHeightPx) {
        update(MapCameraSample(lat, lon, zoom), widthPx, heightPx)
    }

    /** Test-only: drop the last camera so callers fall back to GPS. */
    fun clear() {
        latest = null
        mapWidthPx = 0
        mapHeightPx = 0
    }

    /**
     * Search radius (km) for [sample], matching map POI viewport math.
     * Falls back to [fallbackWidthPx]×[fallbackHeightPx] when map size was never recorded.
     */
    fun radiusKm(
        sample: MapCameraSample,
        minKm: Double = 3.0,
        maxKm: Double = 50.0,
        fallbackWidthPx: Int = 1080,
        fallbackHeightPx: Int = 1920,
    ): Double {
        val w = mapWidthPx.takeIf { it > 0 } ?: fallbackWidthPx
        val h = mapHeightPx.takeIf { it > 0 } ?: fallbackHeightPx
        return radiusKmFromMapViewport(
            centerLat = sample.centerLat,
            centerLng = sample.centerLon,
            zoom = sample.zoom,
            mapWidthPx = w,
            mapHeightPx = h,
        ).toDouble().coerceIn(minKm, maxKm)
    }
}
