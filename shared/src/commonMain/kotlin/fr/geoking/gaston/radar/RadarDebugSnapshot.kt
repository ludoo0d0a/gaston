package fr.geoking.gaston.radar

import fr.geoking.gaston.aac.DangerZone
import fr.geoking.gaston.aac.DangerZoneExplain
import fr.geoking.gaston.aac.DangerZoneExplainer
import fr.geoking.gaston.aac.DangerZoneTriangle
import fr.geoking.gaston.aac.ZoneMatchRejectReason
import fr.geoking.gaston.road.RadarTileDataStatus
import fr.geoking.gaston.shared.location.haversineKm
import kotlin.math.roundToInt

/**
 * Pure snapshot for the radar debug control screen (phone / optional AA).
 */
data class RadarDebugRadarRow(
    val id: String,
    val distanceMeters: Double,
    val bearingDeg: Double?,
    val category: String?,
    val vmaKmH: Int?,
    val directionLabel: String,
    val inZone: Boolean,
    val reason: String,
)

data class RadarDebugNextRadar(
    val id: String,
    val distanceAlongRoadMeters: Double,
    val etaSeconds: Double?,
    val vmaKmH: Int?,
    val currentSpeedKmH: Double,
    val corridorTier: String?,
)

data class RadarDebugNearestOut(
    val id: String,
    val reason: ZoneMatchRejectReason?,
    val detail: String?,
    val offRoadMeters: Double?,
    val headingDeltaDeg: Double?,
)

data class RadarDebugTierInfo(
    val zoneRadiusMeters: Double,
    val nearMeters: Double,
    val kmRemindersMeters: List<Double>,
    val currentTier: String?,
)

data class RadarDebugNotificationHint(
    val sound: Boolean,
    val voice: Boolean,
    val visual: Boolean,
    val androidAutoHun: Boolean,
    val summary: String,
)

data class RadarDebugSnapshot(
    val around: List<RadarDebugRadarRow>,
    val nextOnApproach: RadarDebugNextRadar?,
    val nearestOutOfZone: RadarDebugNearestOut?,
    val tiers: RadarDebugTierInfo?,
    val notification: RadarDebugNotificationHint,
    val dataStatus: RadarTileDataStatus,
    /** Why corridors are missing / present (backend tiles only — no local compute). */
    val corridorNote: String = "",
)

object RadarDebugSnapshotBuilder {
    fun build(
        vehLat: Double,
        vehLon: Double,
        vehSpeedKmH: Double,
        vehBearing: Double?,
        zones: List<DangerZone>,
        dataStatus: RadarTileDataStatus,
        radarWarningEnabled: Boolean,
        androidAutoConnected: Boolean = false,
    ): RadarDebugSnapshot {
        val explains = zones.map { zone ->
            zone to DangerZoneExplainer.explain(vehLat, vehLon, vehSpeedKmH, vehBearing, zone)
        }
        val around = explains
            .map { (zone, ex) ->
                val dist = ex.evaluation.distanceToCenterMeters
                val bearing = if (vehBearing != null) {
                    fr.geoking.gaston.aac.DangerZoneEvaluator.calculateBearing(
                        vehLat, vehLon, zone.centerLatitude, zone.centerLongitude,
                    )
                } else null
                RadarDebugRadarRow(
                    id = zone.id,
                    distanceMeters = dist,
                    bearingDeg = bearing,
                    category = zone.kind.name,
                    vmaKmH = zone.speedLimitKmH,
                    directionLabel = when {
                        zone.monitoredBidirectional -> "bidirectional"
                        zone.monitoredBearingDegrees != null ->
                            "bearing ${zone.monitoredBearingDegrees.roundToInt()}°"
                        else -> "unknown"
                    },
                    inZone = ex.evaluation.isInside,
                    reason = ex.detail ?: if (ex.evaluation.isInside) "in zone" else "out",
                )
            }
            .sortedBy { it.distanceMeters }

        val inside = explains.filter { it.second.evaluation.isInside }
            .minByOrNull { it.second.evaluation.distanceToCenterMeters }
        val next = inside?.let { (zone, ex) ->
            val dist = ex.evaluation.distanceToCenterMeters
            val eta = if (vehSpeedKmH > 1.0) (dist / (vehSpeedKmH / 3.6)) else null
            RadarDebugNextRadar(
                id = zone.id,
                distanceAlongRoadMeters = dist,
                etaSeconds = eta,
                vmaKmH = zone.speedLimitKmH,
                currentSpeedKmH = vehSpeedKmH,
                corridorTier = ex.tierLabel,
            )
        }

        val nearestOut = explains
            .filter { !it.second.evaluation.isInside }
            .minByOrNull { it.second.evaluation.distanceToCenterMeters }
            ?.let { (zone, ex) ->
                RadarDebugNearestOut(
                    id = zone.id,
                    reason = ex.rejectReason,
                    detail = ex.detail,
                    offRoadMeters = ex.offRoadMeters,
                    headingDeltaDeg = ex.headingDeltaDeg,
                )
            }

        val tierZone = inside?.first ?: zones.minByOrNull {
            haversineKm(vehLat, vehLon, it.centerLatitude, it.centerLongitude)
        }
        val tiers = tierZone?.let { z ->
            val dist = haversineKm(vehLat, vehLon, z.centerLatitude, z.centerLongitude) * 1000.0
            RadarDebugTierInfo(
                zoneRadiusMeters = z.radiusMeters,
                nearMeters = DangerZoneTriangle.NEAR_ALERT_METERS,
                kmRemindersMeters = DangerZoneTriangle.kmReminderRadiiMeters(z.radiusMeters),
                currentTier = inside?.second?.tierLabel
                    ?: if (dist <= z.radiusMeters) "within radius" else "outside radius",
            )
        }

        val wouldFire = inside != null && radarWarningEnabled
        val notification = RadarDebugNotificationHint(
            sound = wouldFire,
            voice = wouldFire,
            visual = wouldFire,
            androidAutoHun = wouldFire && androidAutoConnected,
            summary = when {
                !radarWarningEnabled -> "radar warnings disabled"
                inside == null -> "none (not in zone)"
                else -> "sound + voice + visual" + if (androidAutoConnected) " + AA HUN" else ""
            },
        )

        return RadarDebugSnapshot(
            around = around,
            nextOnApproach = next,
            nearestOutOfZone = nearestOut,
            tiers = tiers,
            notification = notification,
            dataStatus = dataStatus,
            corridorNote = corridorNote(zones, dataStatus),
        )
    }

    internal fun corridorNote(
        zones: List<DangerZone>,
        dataStatus: RadarTileDataStatus,
    ): String {
        val speedZones = zones.filter { it.kind == fr.geoking.gaston.aac.DangerZoneKind.SpeedControlArea }
        val withApproaches = speedZones.count { it.approachPaths.isNotEmpty() }
        val without = speedZones.size - withApproaches
        return when {
            dataStatus.lastError != null ->
                "backend tile error: ${dataStatus.lastError} — no local corridor"
            dataStatus.approachCount == 0 && withApproaches == 0 ->
                "no backend approaches in tiles (source=${dataStatus.source}, " +
                    "radars=${dataStatus.radarCount}) — no corridor drawn"
            without > 0 ->
                "$without nearby radar(s) lack backend approaches — no local corridor " +
                    "($withApproaches with approaches, tile approaches=${dataStatus.approachCount})"
            withApproaches > 0 ->
                "$withApproaches radar(s) use backend approach corridors " +
                    "(tile approaches=${dataStatus.approachCount})"
            else -> "no nearby speed-control zones"
        }
    }
}
