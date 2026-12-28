package fr.geoking.gaston.radar

import fr.geoking.gaston.FeatureFlag

/**
 * Map + corridor fetch policy for radar geometry.
 *
 * Runtime corridors come only from Worker tiles (`/v1/tiles/…`) or `/v1/radar-roads`,
 * buffered for drawing — never from client Overpass walks or synthetic ribbons.
 *
 * Alert detection uses [fr.geoking.gaston.aac.DangerZoneEvaluator] and
 * [fr.geoking.gaston.aac.DangerZone.approachPaths] — independent of map overlay.
 *
 * When [FeatureFlag.RADAR] is off: no zones, no approach fetch, no overlay.
 *
 * Call sites must still gate on the map "Zone de danger" / `speed_camera` amenity
 * ([isRadarMapLayerOn]) so nothing paints when that filter is off.
 */
object RadarMapOverlayPolicy {
    /**
     * Road-following corridor polygons from backend approaches (R2 tiles / radar-roads).
     * Enabled whenever radar is compiled in — replaces the legacy AFFTAC wedge on Carte.
     * [FeatureFlag.RADAR_DEBUG] only opens the debug control screen; it does not gate this.
     */
    fun shouldDrawCorridorsOnMap(
        radarEnabled: Boolean = FeatureFlag.RADAR,
    ): Boolean = radarEnabled

    /**
     * Phone / AA map gate: feature flag **and** Zone de danger amenity selected.
     * Use this at draw/request sites so corridors never paint when the radar layer is off.
     */
    fun shouldDrawCorridorsOnPhoneMap(
        radarAmenitySelected: Boolean,
        radarEnabled: Boolean = FeatureFlag.RADAR,
    ): Boolean = shouldDrawCorridorsOnMap(radarEnabled) && radarAmenitySelected

    /**
     * Legacy circular sector / pie-slice overlays ([DangerZoneTriangle.overlayRingsForRadarPoi]).
     * Always off on the map — Zone de danger uses road corridors instead.
     * Alert hit-testing still uses sectors only when a zone has no approach path.
     */
    fun shouldDrawLegacySectorOverlays(
        radarEnabled: Boolean = FeatureFlag.RADAR,
    ): Boolean = false && radarEnabled

    /** Dense Overpass cyan road web on the map — always off. */
    fun shouldDrawRoadVectorLayer(
        radarEnabled: Boolean = FeatureFlag.RADAR,
        radarDebug: Boolean = FeatureFlag.RADAR_DEBUG,
    ): Boolean = false && radarEnabled && radarDebug

    /** Fetch road vectors solely to paint them on the map — always off. */
    fun shouldFetchRoadGeometryForMapDisplay(
        radarEnabled: Boolean = FeatureFlag.RADAR,
    ): Boolean = false && radarEnabled

    /** Client Overpass snap/walk corridor builder — removed from runtime. */
    fun shouldBuildCorridorsFromOverpassWalk(
        radarEnabled: Boolean = FeatureFlag.RADAR,
    ): Boolean = false && radarEnabled
}
