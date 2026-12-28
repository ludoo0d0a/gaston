package fr.geoking.gaston.poi

import kotlin.math.abs

/**
 * Viewport padding + hysteresis for phone map pan/zoom.
 *
 * Goal: avoid re-filtering / re-pushing MapLibre POIs on every tiny camera settle when the
 * visible screen is still covered by the previously synced (padded) region.
 */
object MapVisiblePoiSync {
    /** Expand visible bounds by this fraction of span on each side (0.35 ≈ +70% area). */
    const val DEFAULT_MARGIN_FRACTION: Double = 0.35

    /** Zoom delta that forces a resync even if the padded bbox still covers the view. */
    const val DEFAULT_ZOOM_EPSILON: Float = 0.35f

    /**
     * Returns [viewport] with lat/lng bounds expanded by [marginFraction] of each span.
     * Zoom / pixel size are preserved. No-op when explicit bounds are missing.
     */
    fun expand(
        viewport: MapViewport,
        marginFraction: Double = DEFAULT_MARGIN_FRACTION,
    ): MapViewport {
        val minLat = viewport.minLat ?: return viewport
        val maxLat = viewport.maxLat ?: return viewport
        val minLng = viewport.minLng ?: return viewport
        val maxLng = viewport.maxLng ?: return viewport
        val latPad = (maxLat - minLat) * marginFraction
        val lngPad = (maxLng - minLng) * marginFraction
        return viewport.copy(
            minLat = minLat - latPad,
            maxLat = maxLat + latPad,
            minLng = minLng - lngPad,
            maxLng = maxLng + lngPad,
        )
    }

    /**
     * True when [inner] (typically the live visible bbox) lies entirely inside [outer]
     * (typically the last padded sync bbox). Missing bounds → not covered.
     */
    fun covers(outer: MapViewport, inner: MapViewport): Boolean {
        val oMinLat = outer.minLat ?: return false
        val oMaxLat = outer.maxLat ?: return false
        val oMinLng = outer.minLng ?: return false
        val oMaxLng = outer.maxLng ?: return false
        val iMinLat = inner.minLat ?: return false
        val iMaxLat = inner.maxLat ?: return false
        val iMinLng = inner.minLng ?: return false
        val iMaxLng = inner.maxLng ?: return false
        return iMinLat >= oMinLat &&
            iMaxLat <= oMaxLat &&
            iMinLng >= oMinLng &&
            iMaxLng <= oMaxLng
    }

    /**
     * Whether the synced (padded) POI set should be recomputed for a newly idle [visible] viewport.
     * - First sync always refreshes.
     * - Zoom change beyond [zoomEpsilon] always refreshes.
     * - Otherwise refresh only when [visible] is no longer covered by [syncedPadded].
     */
    fun shouldRefreshSyncedViewport(
        syncedPadded: MapViewport?,
        visible: MapViewport,
        zoomEpsilon: Float = DEFAULT_ZOOM_EPSILON,
    ): Boolean {
        if (syncedPadded == null) return true
        if (abs(syncedPadded.zoom - visible.zoom) >= zoomEpsilon) return true
        return !covers(syncedPadded, visible)
    }
}
