package fr.geoking.gaston.aac

/**
 * Detailed evaluation for the radar debug screen: in-zone or not and why.
 */
enum class ZoneMatchRejectReason {
    NotMoving,
    NoBearing,
    OffRoad,
    HeadingMismatch,
    OppositeDirection,
    OutsideGeometry,
}

data class DangerZoneExplain(
    val evaluation: DangerZoneEvaluation,
    val rejectReason: ZoneMatchRejectReason?,
    val detail: String?,
    val offRoadMeters: Double?,
    val headingDeltaDeg: Double?,
    /** Approach / km-reminder / near / none */
    val tierLabel: String?,
)

object DangerZoneExplainer {
    fun explain(
        vehLat: Double,
        vehLon: Double,
        vehSpeedKmH: Double,
        vehBearing: Double?,
        zone: DangerZone,
        toleranceAngleDegrees: Double = DangerZoneEvaluator.DEFAULT_TOLERANCE_ANGLE_DEGREES,
    ): DangerZoneExplain {
        val evaluation = DangerZoneEvaluator.evaluate(
            vehLat = vehLat,
            vehLon = vehLon,
            vehSpeedKmH = vehSpeedKmH,
            vehBearing = vehBearing,
            zone = zone,
            toleranceAngleDegrees = toleranceAngleDegrees,
        )
        if (evaluation.isInside) {
            val tier = tierFor(evaluation.distanceToCenterMeters, zone.radiusMeters)
            return DangerZoneExplain(
                evaluation = evaluation,
                rejectReason = null,
                detail = "in corridor ($tier)",
                offRoadMeters = nearestOffRoad(vehLat, vehLon, zone),
                headingDeltaDeg = headingDelta(vehLat, vehLon, vehBearing, zone),
                tierLabel = tier,
            )
        }

        val isMoving = vehSpeedKmH > 0.0
        if (!isMoving) {
            return DangerZoneExplain(
                evaluation = evaluation,
                rejectReason = ZoneMatchRejectReason.NotMoving,
                detail = "speed ≤ 0 — no alert without motion",
                offRoadMeters = nearestOffRoad(vehLat, vehLon, zone),
                headingDeltaDeg = null,
                tierLabel = null,
            )
        }
        if (vehBearing == null) {
            return DangerZoneExplain(
                evaluation = evaluation,
                rejectReason = ZoneMatchRejectReason.NoBearing,
                detail = "missing heading",
                offRoadMeters = nearestOffRoad(vehLat, vehLon, zone),
                headingDeltaDeg = null,
                tierLabel = null,
            )
        }

        if (zone.approachPaths.isNotEmpty()) {
            var bestOff: Double? = null
            var bestHeadingDelta: Double? = null
            var opposite = false
            var headingMismatch = false
            for (path in zone.approachPaths) {
                val off = RadarRoadCorridorCalculator.distanceMetersToPath(vehLat, vehLon, path)
                bestOff = if (bestOff == null) off else minOf(bestOff!!, off)
                val along = RadarRoadCorridorCalculator.headingTowardTipAlongPath(vehLat, vehLon, path)
                if (along != null) {
                    val delta = DangerZoneEvaluator.angleDifference(vehBearing, along)
                    bestHeadingDelta = if (bestHeadingDelta == null) delta else minOf(bestHeadingDelta!!, delta)
                    if (off <= RadarRoadCorridorCalculator.MATCH_HALF_WIDTH_METERS) {
                        if (delta > toleranceAngleDegrees) {
                            if (delta >= 120.0) opposite = true else headingMismatch = true
                        }
                    }
                }
            }
            val off = bestOff ?: Double.POSITIVE_INFINITY
            if (off > RadarRoadCorridorCalculator.MATCH_HALF_WIDTH_METERS) {
                return DangerZoneExplain(
                    evaluation = evaluation,
                    rejectReason = ZoneMatchRejectReason.OffRoad,
                    detail = "off-road ${off.toInt()} m (match width ±${RadarRoadCorridorCalculator.MATCH_HALF_WIDTH_METERS.toInt()} m)",
                    offRoadMeters = off,
                    headingDeltaDeg = bestHeadingDelta,
                    tierLabel = null,
                )
            }
            if (opposite || (!zone.monitoredBidirectional && zone.monitoredBearingDegrees != null &&
                    bestHeadingDelta != null &&
                    bestHeadingDelta > DangerZoneEvaluator.MONITOR_DIRECTION_TOLERANCE_DEGREES)
            ) {
                return DangerZoneExplain(
                    evaluation = evaluation,
                    rejectReason = ZoneMatchRejectReason.OppositeDirection,
                    detail = "opposite / wrong direction (Δ heading ${bestHeadingDelta?.toInt()}°)",
                    offRoadMeters = off,
                    headingDeltaDeg = bestHeadingDelta,
                    tierLabel = null,
                )
            }
            if (headingMismatch) {
                return DangerZoneExplain(
                    evaluation = evaluation,
                    rejectReason = ZoneMatchRejectReason.HeadingMismatch,
                    detail = "heading Δ ${bestHeadingDelta?.toInt()}° > ${toleranceAngleDegrees.toInt()}°",
                    offRoadMeters = off,
                    headingDeltaDeg = bestHeadingDelta,
                    tierLabel = null,
                )
            }
        }

        return DangerZoneExplain(
            evaluation = evaluation,
            rejectReason = ZoneMatchRejectReason.OutsideGeometry,
            detail = "outside danger-zone geometry",
            offRoadMeters = nearestOffRoad(vehLat, vehLon, zone),
            headingDeltaDeg = headingDelta(vehLat, vehLon, vehBearing, zone),
            tierLabel = null,
        )
    }

    private fun tierFor(distanceMeters: Double, zoneRadiusMeters: Double): String {
        return when {
            distanceMeters <= DangerZoneTriangle.NEAR_ALERT_METERS -> "near (≤${DangerZoneTriangle.NEAR_ALERT_METERS.toInt()} m)"
            distanceMeters <= 1000.0 -> "≤1 km"
            distanceMeters <= zoneRadiusMeters -> "approach (${distanceMeters.toInt()} m / ${zoneRadiusMeters.toInt()} m)"
            else -> "outside"
        }
    }

    private fun nearestOffRoad(lat: Double, lon: Double, zone: DangerZone): Double? {
        if (zone.approachPaths.isEmpty()) return null
        return zone.approachPaths.minOfOrNull {
            RadarRoadCorridorCalculator.distanceMetersToPath(lat, lon, it)
        }
    }

    private fun headingDelta(
        lat: Double,
        lon: Double,
        vehBearing: Double?,
        zone: DangerZone,
    ): Double? {
        if (vehBearing == null || zone.approachPaths.isEmpty()) return null
        return zone.approachPaths.mapNotNull { path ->
            val along = RadarRoadCorridorCalculator.headingTowardTipAlongPath(lat, lon, path) ?: return@mapNotNull null
            DangerZoneEvaluator.angleDifference(vehBearing, along)
        }.minOrNull()
    }
}
