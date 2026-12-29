package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.FranceRadarRecord
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.api.radars.LufopOpenSpeedCamClient
import fr.geoking.gaston.api.radars.LuxembourgRadarsClient
import fr.geoking.gaston.api.radars.toDangerZone
import fr.geoking.gaston.api.GastonApiCredentials
import fr.geoking.gaston.road.RoadGeometryFailureKind
import fr.geoking.gaston.road.RoadGeometrySource
import fr.geoking.gaston.road.RoadGeometryUnavailableException
import fr.geoking.gaston.shared.location.haversineKm
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val corridorLog by lazy { co.touchlab.kermit.Logger.withTag("RadarCorridor") }

/**
 * Local zone cache around the vehicle — used by the AAC alert loop (no map POI search).
 *
 * Prefers Lufop + Luxembourg open data; FranceRadars remains a fallback (provider disabled in UI).
 * Road class uses VMA heuristics; approach corridors come from R2 tiles / `/v1/radar-roads`.
 * No live Overpass (per-radar classify, OSM enrich, or 100 km bbox cameras).
 */
class DangerZoneRepository(
    private val franceRadarsClient: FranceRadarsClient? = null,
    private val lufopOpenSpeedCamClient: LufopOpenSpeedCamClient? = null,
    private val luxembourgRadarsClient: LuxembourgRadarsClient? = null,
    /** When set, zones are enriched with backend tile / radar-roads approaches. */
    private val roadGeometryRepository: RoadGeometrySource? = null,
) {
    private var cachedZones: List<DangerZone> = emptyList()
    private var cacheCenterLat: Double = Double.NaN
    private var cacheCenterLon: Double = Double.NaN
    private var cacheRadiusKm: Double = 0.0
    /** Zones already queried for backend approaches (hit or miss) — one try each. */
    private val corridorAttemptedIds = mutableSetOf<String>()
    /** Guards [cachedZones] / [corridorAttemptedIds] updates (alert loop + map UIs share this repo). */
    private val stateLock = Mutex()
    /**
     * Last hard failure from approach enrichment (unconfigured / 401 / network).
     * Cleared on the next enrich attempt. Map UI uses this when rings stay empty.
     * Message is sanitized (never contains the API key).
     */
    @Volatile
    var lastCorridorFetchError: String? = null
        private set

    /** Typed cause matching [lastCorridorFetchError], when known. */
    @Volatile
    var lastCorridorFetchKind: RoadGeometryFailureKind? = null
        private set

    /**
     * Returns danger zones near the vehicle, refreshing when the vehicle leaves the cached area.
     * Mixes open-data speed-control areas (as extended zones) with non-radar samples.
     * Road class / radius from VMA; corridors from [roadGeometryRepository] (R2 tiles).
     */
    suspend fun zonesNear(
        latitude: Double,
        longitude: Double,
        radiusKm: Double = 100.0,
        corridorEnrichLimit: Int = CORRIDOR_ENRICH_PER_CALL,
    ): List<DangerZone> {
        if (!FeatureFlag.RADAR) {
            stateLock.withLock {
                cachedZones = emptyList()
                cacheCenterLat = Double.NaN
                cacheCenterLon = Double.NaN
                cacheRadiusKm = 0.0
                corridorAttemptedIds.clear()
            }
            return emptyList()
        }

        val needRefresh = cachedZones.isEmpty() ||
            cacheCenterLat.isNaN() ||
            haversineKm(latitude, longitude, cacheCenterLat, cacheCenterLon) > cacheRadiusKm * 0.4

        if (needRefresh) {
            val records = collectRecords(latitude, longitude, radiusKm)
            val fromRadars = records.map { it.toDangerZone() }
            val nonRadar = StaticNonRadarDangerZones.near(latitude, longitude, radiusKm)
            val incoming = fromRadars + nonRadar
            stateLock.withLock {
                // GAS-24: merge by id — keep corridors / approaches; empty fetch must not wipe.
                val previous = cachedZones
                cachedZones = DangerZoneCacheMerge.merge(
                    previous = previous,
                    incoming = incoming,
                    latitude = latitude,
                    longitude = longitude,
                    radiusKm = radiusKm,
                )
                if (incoming.isNotEmpty() || previous.isEmpty()) {
                    cacheCenterLat = latitude
                    cacheCenterLon = longitude
                    cacheRadiusKm = radiusKm
                }
                // Drop attempt marks only for zones that left the cache — never re-clear
                // enrichments we just preserved (that caused corridor blink on pan).
                corridorAttemptedIds.retainAll { id -> cachedZones.any { it.id == id } }
            }
        }

        enrichNearbyWithRoadGeometry(latitude, longitude, corridorEnrichLimit)

        return cachedZones.filter { zone ->
            zone.distanceMetersFrom(latitude, longitude) <= radiusKm * 1000.0 + zone.radiusMeters
        }
    }

    /**
     * Road-following polygons (the exact alert hit-test geometry) of the zones within
     * [radiusKm] of the point, for drawing on phone / Android Auto maps. Enriches up to
     * [CORRIDOR_ENRICH_PER_MAP_CALL] more zones per call, so repeated calls fill the map.
     * [RadarCorridorOverlay.synthetic] is true when the ribbon is a bearing fallback (no OSM).
     */
    suspend fun roadCorridorRingsNear(
        latitude: Double,
        longitude: Double,
        radiusKm: Double = 8.0,
    ): List<RadarCorridorOverlay> =
        zonesNear(latitude, longitude, corridorEnrichLimit = CORRIDOR_ENRICH_PER_MAP_CALL)
            .filter { it.distanceMetersFrom(latitude, longitude) <= radiusKm * 1000.0 }
            .flatMap { zone ->
                zone.corridorRings.map { ring ->
                    RadarCorridorOverlay(points = ring, synthetic = zone.corridorIsSynthetic)
                }
            }

    /**
     * Dev helper: drop the corridor on the closest speed-control zone to [latitude]/[longitude],
     * clear approach caches, and re-fetch from backend tiles / `/v1/radar-roads`.
     */
    suspend fun recalculateCorridorNear(
        latitude: Double,
        longitude: Double,
        matchRadiusMeters: Double = CORRIDOR_RECALCULATE_MATCH_METERS,
    ): CorridorRecalculateResult {
        zonesNear(latitude, longitude, corridorEnrichLimit = 0)
        val zoneId = stateLock.withLock {
            val target = cachedZones
                .filter {
                    it.kind == DangerZoneKind.SpeedControlArea &&
                        it.distanceMetersFrom(latitude, longitude) <= matchRadiusMeters
                }
                .minByOrNull { it.distanceMetersFrom(latitude, longitude) }
                ?: return@withLock null
            cachedZones = cachedZones.map {
                if (it.id == target.id) {
                    it.copy(
                        corridorRings = emptyList(),
                        corridorIsSynthetic = false,
                        approachPaths = emptyList(),
                    )
                } else {
                    it
                }
            }
            corridorAttemptedIds.remove(target.id)
            target.id
        } ?: return CorridorRecalculateResult(matched = false)

        runCatching { roadGeometryRepository?.clearCache() }
        enrichNearbyWithRoadGeometry(latitude, longitude, limit = 1)

        val updated = stateLock.withLock { cachedZones.find { it.id == zoneId } }
        return CorridorRecalculateResult(
            matched = true,
            zoneId = zoneId,
            ringCount = updated?.corridorRings?.size ?: 0,
            synthetic = updated?.corridorIsSynthetic == true,
        )
    }

    /**
     * Attaches precomputed backend approach corridors (Worker tiles / `/v1/radar-roads`)
     * to nearby speed-control zones. No client Overpass walk and no synthetic ribbon —
     * if the API has no approach for a radar, that zone stays without a corridor.
     */
    private suspend fun enrichNearbyWithRoadGeometry(latitude: Double, longitude: Double, limit: Int) {
        lastCorridorFetchError = null
        lastCorridorFetchKind = null
        val pending = stateLock.withLock {
            cachedZones
                .filter {
                    it.kind == DangerZoneKind.SpeedControlArea &&
                        it.approachPaths.isEmpty() &&
                        it.corridorRings.isEmpty() &&
                        it.id !in corridorAttemptedIds &&
                        it.distanceMetersFrom(latitude, longitude) <= it.radiusMeters + CORRIDOR_PREFETCH_METERS
                }
                .sortedBy { it.distanceMetersFrom(latitude, longitude) }
                .take(limit)
        }
        corridorLog.i { "enrich at ($latitude,$longitude): pending=${pending.size} cachedZones=${cachedZones.size}" }
        if (pending.isEmpty()) return

        val roads = roadGeometryRepository
        var fetchFailed = false
        // One fetch covering all pending zones. Do not filter by zone roadClass —
        // tile approaches already name the road; class mismatch was dropping corridors.
        val coverRadiusM = pending.maxOf { zone ->
            zone.distanceMetersFrom(latitude, longitude) + zone.radiusMeters
        }
        val polylines = if (roads == null) {
            lastCorridorFetchError = "road_geometry_source_missing"
            lastCorridorFetchKind = RoadGeometryFailureKind.Unconfigured
            fetchFailed = true
            emptyList()
        } else {
            try {
                roads.fetchRoadsAround(
                    latitude,
                    longitude,
                    coverRadiusM,
                    RoadNetworkClass.Urban, // widest; sources no longer class-filter approaches
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: RoadGeometryUnavailableException) {
                val detail = GastonApiCredentials.sanitizeMessage(e.message)
                corridorLog.w(e) { "Approach fetch skipped: $detail kind=${e.kind}" }
                lastCorridorFetchError = detail
                lastCorridorFetchKind = e.kind
                fetchFailed = true
                emptyList()
            } catch (e: Exception) {
                val detail = GastonApiCredentials.sanitizeMessage(
                    e.message ?: e::class.simpleName ?: "approach_fetch_failed",
                )
                corridorLog.w(e) { "Approach fetch skipped: $detail" }
                lastCorridorFetchError = detail
                lastCorridorFetchKind = RoadGeometryUnavailableException.inferKind(detail)
                fetchFailed = true
                emptyList()
            }
        }

        for (zone in pending) {
            val backendApproaches = polylines.filter { RadarApproachMatching.matchesZone(it, zone) }
            val approachPaths = backendApproaches.map { it.points }
            val rings = if (approachPaths.isNotEmpty()) {
                RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(approachPaths)
            } else {
                emptyList()
            }
            if (rings.isEmpty()) {
                // Retry later when the tiles API was down / unconfigured.
                if (!fetchFailed && roads != null) {
                    stateLock.withLock { corridorAttemptedIds.add(zone.id) }
                }
                corridorLog.i {
                    "zone ${zone.id}: no backend approaches — no corridor " +
                        "(polylines=${polylines.size} class=${zone.roadClass} fetchFailed=$fetchFailed)"
                }
                continue
            }
            val enrichedZone = zone
                .withRoadCorridor(rings, synthetic = false, paths = approachPaths)
                .let { z ->
                    if (z.monitoredBearingDegrees != null) z
                    else {
                        val bearings = backendApproaches.mapNotNull { it.approachBearingDeg }
                        when {
                            bearings.size >= 2 -> z.copy(
                                monitoredBearingDegrees = bearings[0],
                                monitoredBidirectional = true,
                                directionConfidence = DirectionConfidence.High,
                            )
                            bearings.size == 1 -> z.copy(
                                monitoredBearingDegrees = bearings[0],
                                monitoredBidirectional = false,
                                directionConfidence = DirectionConfidence.High,
                            )
                            else -> z
                        }
                    }
                }
            stateLock.withLock {
                cachedZones = cachedZones.map {
                    if (it.id == zone.id) enrichedZone else it
                }
                corridorAttemptedIds.add(zone.id)
            }
            corridorLog.i {
                "zone ${zone.id}: rings=${rings.size} approaches=${approachPaths.size} " +
                    "class=${zone.roadClass} (backend tiles only)"
            }
        }
    }

    private suspend fun collectRecords(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
    ): List<FranceRadarRecord> {
        val records = mutableListOf<FranceRadarRecord>()
        lufopOpenSpeedCamClient?.getRecordsNear(latitude, longitude, radiusKm)?.forEach { osc ->
            records.add(
                FranceRadarRecord(
                    id = osc.id,
                    type = osc.type,
                    vma = osc.vma,
                    latitude = osc.latitude,
                    longitude = osc.longitude,
                    monitoredBearingDegrees = osc.azimut,
                    bidirectional = osc.flash?.contains("double", ignoreCase = true) == true,
                )
            )
        }
        luxembourgRadarsClient?.getRecordsNear(latitude, longitude, radiusKm)?.forEach { lu ->
            records.add(lu.toFranceRadarRecord())
        }
        if (records.isEmpty()) {
            franceRadarsClient?.getRecordsNear(latitude, longitude, radiusKm)?.let { records.addAll(it) }
        }
        return records
    }

    fun clear() {
        cachedZones = emptyList()
        cacheCenterLat = Double.NaN
        cacheCenterLon = Double.NaN
        cacheRadiusKm = 0.0
        corridorAttemptedIds.clear()
    }

    /** For tests / diagnostics: is the mix not 100% radar-derived? */
    fun hasNonRadarZones(zones: List<DangerZone>): Boolean =
        zones.any { it.kind != DangerZoneKind.SpeedControlArea || it.source == StaticNonRadarDangerZones.SOURCE }

    companion object {
        private const val CORRIDOR_PREFETCH_METERS = 3_000.0
        private const val CORRIDOR_ENRICH_PER_CALL = 3
        private const val CORRIDOR_ENRICH_PER_MAP_CALL = 6
        private const val CORRIDOR_RECALCULATE_MATCH_METERS = 75.0
    }
}

/** Result of [DangerZoneRepository.recalculateCorridorNear] (dev / diagnostics). */
data class CorridorRecalculateResult(
    val matched: Boolean,
    val zoneId: String? = null,
    val ringCount: Int = 0,
    val synthetic: Boolean = false,
)

/** Map overlay ring: OSM road corridor (blue) or synthetic bearing ribbon (violet). */
data class RadarCorridorOverlay(
    val points: List<Pair<Double, Double>>,
    val synthetic: Boolean = false,
)
