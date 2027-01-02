package fr.geoking.gaston.aac

import fr.geoking.gaston.road.RoadPolyline
import fr.geoking.gaston.shared.location.haversineKm

/**
 * Matches Worker tile / radar-roads approaches to on-device danger zones.
 *
 * Zone ids use feed prefixes (`fr_dz_`, `osc_radar_`, …) while tile approaches
 * use `fr_radar_<numéro>` — compare the shared numeric/slug tail, and fall back
 * to tip proximity when feeds disagree on ids.
 */
object RadarApproachMatching {
    /**
     * Tip of an approach polyline must land this close to the zone center.
     * Tile approaches use `fr_radar_*` positions; on-device zones often come from Lufop
     * (`osc_radar_*`) with a different id space — tip proximity is the join. 500 m covers
     * typical Lufop ↔ data.gouv coordinate drift without stealing a neighbouring radar.
     */
    const val TIP_NEAR_ZONE_METERS = 500.0

    private val ID_PREFIXES = listOf(
        "fr_dz_",
        "fr_radar_",
        "osc_radar_",
        "lu_dz_",
        "lu_radar_",
        "lu_",
        "be_dz_",
        "be_radar_",
    )

    fun normalizeRadarId(id: String): String {
        var s = id.trim().lowercase()
        for (prefix in ID_PREFIXES) {
            if (s.startsWith(prefix)) {
                s = s.removePrefix(prefix)
                break
            }
        }
        return s
    }

    fun radarIdsCompatible(approachRadarId: String?, zoneId: String?): Boolean {
        if (approachRadarId.isNullOrBlank() || zoneId.isNullOrBlank()) return false
        if (approachRadarId == zoneId) return true
        val a = normalizeRadarId(approachRadarId)
        val b = normalizeRadarId(zoneId)
        return a.isNotEmpty() && a == b
    }

    fun tipNearZone(
        road: RoadPolyline,
        zoneLat: Double,
        zoneLon: Double,
        maxMeters: Double = TIP_NEAR_ZONE_METERS,
    ): Boolean {
        val tip = road.points.lastOrNull() ?: return false
        return haversineKm(tip.first, tip.second, zoneLat, zoneLon) * 1000.0 <= maxMeters
    }

    fun matchesZone(road: RoadPolyline, zone: DangerZone): Boolean {
        if (road.direction != "toward_radar" || road.points.size < 2) return false
        if (radarIdsCompatible(road.radarId, zone.id)) return true
        return tipNearZone(road, zone.centerLatitude, zone.centerLongitude)
    }
}
