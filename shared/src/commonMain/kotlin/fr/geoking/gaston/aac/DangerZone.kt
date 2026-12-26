package fr.geoking.gaston.aac

import fr.geoking.gaston.shared.location.haversineKm
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Road network class used to pick AAC alert distances (AFFTAC-style heuristics).
 * Prefer OSM map-matching via [OsmRoadClassifier]; VMA / thoroughfare are fallbacks.
 */
enum class RoadNetworkClass {
    /** ~4 km alert radius */
    Motorway,
    /** ~2 km alert radius */
    ExtraUrban,
    /** ~300 m alert radius */
    Urban,
}

/**
 * Internal zone kinds — not user-facing labels.
 * UX must speak of "zone de danger" / VMA, never "contrôle ici".
 */
enum class DangerZoneKind {
    SpeedControlArea,
    AccidentProne,
    HeightenedVigilance,
    RoadSafetyMessage,
}

/**
 * Extended danger zone. Alert on entry / presence — never on distance-to-control-pin alone.
 *
 * Geometry:
 * - Unidirectional monitored bearing → approach sector (part of a disk) ahead of the radar
 *   ([DangerZoneTriangle]; radius = [radiusMeters], half-angle 45°).
 * - Bidirectional with a known road-axis bearing → two opposite approach sectors.
 * - Missing direction / bidirectional without axis → AFFTAC circle of [radiusMeters].
 *
 * [centerLatitude]/[centerLongitude] are the radar / control coordinates (circle / sector
 * tip), not an exposed "exact control point" for alert UX.
 *
 * Optional OSM merge fields ([monitoredBearingDegrees], [directionConfidence], …) enrich
 * data.gouv anchors without requiring OSM for coverage.
 */
data class DangerZone(
    val id: String,
    val centerLatitude: Double,
    val centerLongitude: Double,
    val radiusMeters: Double,
    val speedLimitKmH: Int?,
    val kind: DangerZoneKind,
    val source: String,
    val roadClass: RoadNetworkClass,
    val monitoredBearingDegrees: Double? = null,
    val monitoredBidirectional: Boolean = false,
    val directionConfidence: DirectionConfidence = DirectionConfidence.None,
    val osmNodeId: Long? = null,
    val matchedDistanceMeters: Double? = null,
    /**
     * Road-following polygons (one per approach direction, length = [radiusMeters] along the
     * road). When non-empty they replace the sector / circle for map overlays; empty = no road
     * geometry known (sector / circle fallback).
     */
    val corridorRings: List<List<Pair<Double, Double>>> = emptyList(),
    /**
     * True when [corridorRings] is a bearing ribbon (no OSM snap yet). Such zones stay eligible
     * for a later Overpass upgrade.
     */
    val corridorIsSynthetic: Boolean = false,
    /**
     * Approach centerlines ordered **toward** the radar tip (from backend `/v1/radar-roads` or
     * OSM walk). When non-empty, alert hit-testing uses road matching (distance to polyline +
     * heading along the path) instead of a disc / sector.
     */
    val approachPaths: List<List<Pair<Double, Double>>> = emptyList(),
) {
    fun withRoadCorridor(
        rings: List<List<Pair<Double, Double>>>,
        synthetic: Boolean = false,
        paths: List<List<Pair<Double, Double>>> = approachPaths,
    ): DangerZone = copy(
        corridorRings = rings,
        corridorIsSynthetic = synthetic,
        approachPaths = paths,
    )

    /** True when alert hit-testing uses a single approach sector instead of the AFFTAC circle. */
    val usesApproachTrapezoid: Boolean
        get() = monitoredBearingDegrees != null && !monitoredBidirectional

    /** True when hit-testing uses two opposite approach sectors along the road axis. */
    val usesBidirectionalCorridors: Boolean
        get() = monitoredBearingDegrees != null && monitoredBidirectional

    /** True when alert geometry is a road corridor (not a disc). */
    val usesRoadCorridor: Boolean
        get() = approachPaths.isNotEmpty() || corridorRings.isNotEmpty()

    fun contains(latitude: Double, longitude: Double): Boolean {
        if (approachPaths.isNotEmpty()) {
            return approachPaths.any {
                RadarRoadCorridorCalculator.distanceMetersToPath(
                    latitude,
                    longitude,
                    it,
                ) <= RadarRoadCorridorCalculator.MATCH_HALF_WIDTH_METERS
            }
        }
        if (corridorRings.isNotEmpty()) {
            return corridorRings.any { DangerZoneTriangle.pointInRing(latitude, longitude, it) }
        }
        return DangerZoneTriangle.containsSectorOrCircle(
            lat = latitude,
            lon = longitude,
            tipLat = centerLatitude,
            tipLon = centerLongitude,
            radiusMeters = radiusMeters,
            monitoredBearingDegrees = when {
                usesApproachTrapezoid || usesBidirectionalCorridors -> monitoredBearingDegrees
                else -> null
            },
            bidirectional = monitoredBidirectional && monitoredBearingDegrees != null,
        )
    }

    fun distanceMetersFrom(latitude: Double, longitude: Double): Double {
        return haversineKm(latitude, longitude, centerLatitude, centerLongitude) * 1000.0
    }

    /**
     * Same merge rules as [RadarOsmEnricher.applyDirectionToPoi] so the zone matches the drawn
     * polygon: no OSM info keeps the data-source direction; a missing OSM bearing keeps the
     * existing one (e.g. Lufop azimut as road axis).
     */
    fun withOsmDirection(info: OsmDirectionInfo, speedLimitOverride: Int? = null): DangerZone {
        if (info.confidence == DirectionConfidence.None) return this
        return copy(
            speedLimitKmH = speedLimitKmH ?: speedLimitOverride ?: info.osmMaxspeedKmH,
            monitoredBearingDegrees = info.monitoredBearingDegrees ?: monitoredBearingDegrees,
            monitoredBidirectional = info.bidirectional,
            directionConfidence = info.confidence,
            osmNodeId = info.osmNodeId,
            matchedDistanceMeters = info.matchedDistanceMeters,
        )
    }
}

object DangerZoneDistances {
    const val MOTORWAY_METERS = 4_000.0
    const val EXTRA_URBAN_METERS = 2_000.0
    const val URBAN_METERS = 300.0

    fun radiusMetersFor(roadClass: RoadNetworkClass): Double = when (roadClass) {
        RoadNetworkClass.Motorway -> MOTORWAY_METERS
        RoadNetworkClass.ExtraUrban -> EXTRA_URBAN_METERS
        RoadNetworkClass.Urban -> URBAN_METERS
    }

    /** Map circle radius for a radar / danger-zone amenity POI (from `vma` in rawSourceData). */
    fun radiusMetersForRadarPoiVma(vmaRaw: String?): Double {
        val vma = vmaRaw?.toIntOrNull()?.takeIf { it > 0 }
        return radiusMetersFor(classifyFromSpeedLimitKmH(vma))
    }

    /**
     * Heuristic road class from posted speed limit (VMA) when map-matching is unavailable.
     * ≥110 → motorway, ≥70 → extra-urban, else urban.
     */
    fun classifyFromSpeedLimitKmH(speedLimitKmH: Int?): RoadNetworkClass = when {
        speedLimitKmH != null && speedLimitKmH >= 110 -> RoadNetworkClass.Motorway
        speedLimitKmH != null && speedLimitKmH >= 70 -> RoadNetworkClass.ExtraUrban
        else -> RoadNetworkClass.Urban
    }

    /**
     * Road class from an OSM `highway=*` tag. Returns null for blank/unknown tags.
     * motorway / motorway_link → Motorway; trunk / primary (+ links) → ExtraUrban; else Urban.
     */
    fun fromOsmHighway(tag: String?): RoadNetworkClass? {
        val t = tag?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return null
        return when (t) {
            "motorway", "motorway_link" -> RoadNetworkClass.Motorway
            "trunk", "trunk_link", "primary", "primary_link" -> RoadNetworkClass.ExtraUrban
            else -> RoadNetworkClass.Urban
        }
    }

    /** Rank for picking the strongest highway among several nearby ways (higher = stronger). */
    fun osmHighwayRank(tag: String?): Int = when (fromOsmHighway(tag)) {
        RoadNetworkClass.Motorway -> 3
        RoadNetworkClass.ExtraUrban -> 2
        RoadNetworkClass.Urban -> 1
        null -> 0
    }
}

/**
 * Converts a fixed speed-control dataset point into an extended [DangerZone].
 * Without a monitored bearing the geometry is an AFFTAC circle; with a unidirectional
 * bearing it becomes an approach sector. Alert UX must not treat the center as a
 * precise control location marker.
 */
object DangerZoneFactory {
    fun fromSpeedControlPoint(
        id: String,
        latitude: Double,
        longitude: Double,
        speedLimitKmH: Int?,
        source: String,
        csvType: String? = null,
        roadClassOverride: RoadNetworkClass? = null,
    ): DangerZone {
        val roadClass = roadClassOverride
            ?: DangerZoneDistances.classifyFromSpeedLimitKmH(speedLimitKmH)
        val kind = mapCsvTypeToKind(csvType)
        return DangerZone(
            id = id,
            centerLatitude = latitude,
            centerLongitude = longitude,
            radiusMeters = DangerZoneDistances.radiusMetersFor(roadClass),
            speedLimitKmH = speedLimitKmH?.takeIf { it > 0 },
            kind = kind,
            source = source,
            roadClass = roadClass,
        )
    }

    /**
     * Maps open-data CSV radar types to zone kinds without implying "control here" in UX.
     * Non-speed types become heightened vigilance areas.
     */
    fun mapCsvTypeToKind(csvType: String?): DangerZoneKind {
        val t = csvType?.uppercase()?.trim().orEmpty()
        return when {
            t.contains("FEU") || t.contains("FEUX") || t.contains("ETFR") ->
                DangerZoneKind.HeightenedVigilance
            t.contains("ETPN") || t.contains("PASSAGE") ->
                DangerZoneKind.HeightenedVigilance
            t.contains("CHANTIER") || t.contains("TRAVAUX") ->
                DangerZoneKind.HeightenedVigilance
            t.isEmpty() ||
                t.contains("FIXE") ||
                t.contains("ETD") ||
                t.contains("ETF") ||
                t.contains("ETT") ||
                t.contains("ETU") ||
                t.contains("ETVM") ||
                t.contains("DISCRIMINANT") ||
                t.contains("TRONCON") ||
                t.contains("TRONÇON") ||
                t.contains("MOBILE") ||
                t.contains("VITESSE") -> DangerZoneKind.SpeedControlArea
            else -> DangerZoneKind.SpeedControlArea
        }
    }

    fun accidentProne(
        id: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        speedLimitKmH: Int? = null,
        source: String,
        roadClass: RoadNetworkClass = DangerZoneDistances.classifyFromSpeedLimitKmH(speedLimitKmH),
    ): DangerZone = DangerZone(
        id = id,
        centerLatitude = latitude,
        centerLongitude = longitude,
        radiusMeters = radiusMeters,
        speedLimitKmH = speedLimitKmH,
        kind = DangerZoneKind.AccidentProne,
        source = source,
        roadClass = roadClass,
    )
}

/**
 * Pure evaluation: is the vehicle inside a zone (optionally ahead on trajectory)?
 */
data class DangerZoneEvaluation(
    val zoneId: String,
    val isInside: Boolean,
    val distanceToCenterMeters: Double,
    val isAhead: Boolean,
    val speedLimitKmH: Int?,
    val currentSpeedKmH: Double,
    val isOverspeed: Boolean,
    val kind: DangerZoneKind,
)

object DangerZoneEvaluator {
    const val DEFAULT_TOLERANCE_ANGLE_DEGREES = 40.0
    const val MONITOR_DIRECTION_TOLERANCE_DEGREES = OsmSpeedCameraDirection.MONITOR_TOLERANCE_DEGREES

    private fun toRadians(degrees: Double): Double = degrees * PI / 180.0
    private fun toDegrees(radians: Double): Double = radians * 180.0 / PI

    fun calculateBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val lat1Rad = toRadians(lat1)
        val lat2Rad = toRadians(lat2)
        val dLonRad = toRadians(lon2 - lon1)
        val y = sin(dLonRad) * cos(lat2Rad)
        val x = cos(lat1Rad) * sin(lat2Rad) - sin(lat1Rad) * cos(lat2Rad) * cos(dLonRad)
        var bearing = toDegrees(atan2(y, x))
        bearing = (bearing + 360.0) % 360.0
        return bearing
    }

    fun angleDifference(bearing1: Double, bearing2: Double): Double {
        return abs((bearing1 - bearing2 + 540.0) % 360.0 - 180.0)
    }

    fun evaluate(
        vehLat: Double,
        vehLon: Double,
        vehSpeedKmH: Double,
        vehBearing: Double?,
        zone: DangerZone,
        toleranceAngleDegrees: Double = DEFAULT_TOLERANCE_ANGLE_DEGREES,
    ): DangerZoneEvaluation {
        val distanceMeters = zone.distanceMetersFrom(vehLat, vehLon)
        val bearingToCenter = calculateBearing(vehLat, vehLon, zone.centerLatitude, zone.centerLongitude)
        // Alert only while moving with a known heading toward the zone.
        // Missing bearing / speed≤0 (startup, GPS idle) must not fire on proximity alone.
        val isMoving = vehSpeedKmH > 0.0
        val isAhead = if (vehBearing != null && isMoving) {
            angleDifference(vehBearing, bearingToCenter) <= toleranceAngleDegrees
        } else {
            false
        }

        val alertActive = if (zone.approachPaths.isNotEmpty()) {
            // Road matching: on an approach polyline + heading toward the tip.
            // Parallel / crossing roads and opposite direction fail here.
            isMoving && matchesAnyApproachPath(vehLat, vehLon, vehBearing, zone, toleranceAngleDegrees)
        } else {
            val geometricallyInside = zone.contains(vehLat, vehLon)
            // Proximity alone is never enough — require motion + heading toward the zone.
            var active = geometricallyInside && isAhead
            // Monitored direction filter: vehicle direction vs radar direction tolerance (30°).
            if (active && zone.monitoredBearingDegrees != null) {
                if (!OsmSpeedCameraDirection.isVehicleCompatible(
                        vehBearing = vehBearing,
                        monitoredBearingDegrees = zone.monitoredBearingDegrees,
                        bidirectional = zone.monitoredBidirectional,
                        toleranceDegrees = MONITOR_DIRECTION_TOLERANCE_DEGREES,
                    )
                ) {
                    active = false
                }
            }
            active
        }

        val speedLimit = zone.speedLimitKmH
        val isOverspeed = speedLimit != null && vehSpeedKmH > speedLimit

        return DangerZoneEvaluation(
            zoneId = zone.id,
            isInside = alertActive,
            distanceToCenterMeters = distanceMeters,
            isAhead = isAhead,
            speedLimitKmH = speedLimit,
            currentSpeedKmH = vehSpeedKmH,
            isOverspeed = isOverspeed,
            kind = zone.kind,
        )
    }

    /**
     * True when the vehicle is on one of [DangerZone.approachPaths] with heading toward the tip.
     * For unidirectional zones, only paths whose local heading agrees with the monitored approach
     * (travel toward radar ≈ monitored bearing) are accepted — opposite travel is rejected.
     */
    fun matchesAnyApproachPath(
        vehLat: Double,
        vehLon: Double,
        vehBearing: Double?,
        zone: DangerZone,
        headingToleranceDegrees: Double = DEFAULT_TOLERANCE_ANGLE_DEGREES,
    ): Boolean {
        if (vehBearing == null) return false
        for (path in zone.approachPaths) {
            if (!RadarRoadCorridorCalculator.matchesApproachPath(
                    lat = vehLat,
                    lon = vehLon,
                    vehBearing = vehBearing,
                    path = path,
                    headingToleranceDegrees = headingToleranceDegrees,
                )
            ) {
                continue
            }
            if (!zone.monitoredBidirectional && zone.monitoredBearingDegrees != null) {
                // Uni: path travel toward tip must match monitored enforcement direction.
                val along = RadarRoadCorridorCalculator.headingTowardTipAlongPath(vehLat, vehLon, path)
                    ?: continue
                if (angleDifference(along, zone.monitoredBearingDegrees) > MONITOR_DIRECTION_TOLERANCE_DEGREES) {
                    continue
                }
            }
            return true
        }
        return false
    }
}
