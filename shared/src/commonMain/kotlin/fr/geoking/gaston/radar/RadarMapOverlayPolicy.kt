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
 */
object RadarMapOverlayPolicy {
    /**
     * Single-road corridor polygons from backend approaches.
     * Shown only when [FeatureFlag.RADAR_DEBUG] is on — never on the normal Carte.
     */
    fun shouldDrawCorridorsOnMap(
        radarEnabled: Boolean = FeatureFlag.RADAR,
        radarDebug: Boolean = FeatureFlag.RADAR_DEBUG,
    ): Boolean = radarEnabled && radarDebug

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
