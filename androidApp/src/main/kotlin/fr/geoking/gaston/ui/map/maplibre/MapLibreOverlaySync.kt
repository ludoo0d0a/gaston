package fr.geoking.gaston.ui.map.maplibre

/**
 * Pure helpers for when phone MapLibre overlay layers (POIs, radar corridors, traffic, …)
 * may be applied to the style.
 *
 * [MapLibreMap.setStyle] discards every custom source/layer. LibreMap therefore tracks a
 * monotonic [styleEpoch] bumped in [MapLibreView]'s `onStyleLoaded` and only syncs overlays
 * once that epoch is positive — and again on every subsequent bump.
 */
object MapLibreOverlaySync {
    /** True once at least one style load has completed for the current MapLibre map. */
    fun shouldApplyOverlays(styleEpoch: Int): Boolean = styleEpoch > 0

    /**
     * Whether a new style load requires overlay GeoJSON to be re-uploaded.
     * [previousSyncedEpoch] is the epoch last successfully synced by the caller.
     */
    fun needsResyncAfterStyleLoad(styleEpoch: Int, previousSyncedEpoch: Int): Boolean =
        shouldApplyOverlays(styleEpoch) && styleEpoch != previousSyncedEpoch
}
