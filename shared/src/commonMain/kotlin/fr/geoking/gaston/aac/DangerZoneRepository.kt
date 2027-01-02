package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.FranceRadarRecord
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.api.radars.LufopOpenSpeedCamClient
import fr.geoking.gaston.api.radars.LuxembourgRadarsClient
import fr.geoking.gaston.api.radars.toDangerZone
import fr.geoking.gaston.api.GastonApiCredentials
import fr.geoking.gaston.parking.ParkingRegion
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
    /**
     * Per-zone enrich memory: confirmed empty (TTL) vs failed (paced retry).
     * See [CorridorEnrichAttemptPolicy].
     */
    private val corridorAttempts = mutableMapOf<String, CorridorEnrichAttemptPolicy.Attempt>()
    /** Guards [cachedZones] / [corridorAttempts] updates (alert loop + map UIs share this repo). */
    private val stateLock = Mutex()
    /**
     * Last hard failure from approach enrichment (unconfigured / 401 / network).
     * Kept while a nearby radar is still affected (failed enrich within
     * [CorridorEnrichAttemptPolicy.FAILURE_RETRY_MS], including the paced wait), so the map /
     * debug UI keep the typed cause from [#457](GAS-32). Cleared when no nearby radar is
     * affected — otherwise a stale "Corridors indisponibles" / store retry would linger in
     * empty areas (GAS-34). Message is sanitized (never contains the API key).
     */
    @Volatile
    var lastCorridorFetchError: String? = null
        private set

    /** Typed cause matching [lastCorridorFetchError], when known. */
    @Volatile
    var lastCorridorFetchKind: RoadGeometryFailureKind? = null
        private set

    /**
     * Soft failure from a country radar feed (Lufop / Luxembourg / FranceRadars).
     * Must never be treated as a Worker tiles / corridor outage (GAS-36).
     */
    @Volatile
    var lastRadarSourceError: String? = null
        private set

    /** Test / clock hook for attempt TTLs. */
    internal var nowMs: () -> Long = { System.currentTimeMillis() }

    /**
     * Returns danger zones near the vehicle, refreshing when the vehicle leaves the cached area.
     * Mixes open-data speed-control areas (as extended zones) with non-radar samples.
     * Road class / radius from VMA; corridors from [roadGeometryRepository] (R2 tiles).
     */
    suspend fun zonesNear(
        latitude: Double,
        longitude: Double,
        radiusKm: Double = 100.0,
        corridorEnrichLimit: Int = CorridorEnrichEligibility.AAC_ENRICH_PER_CALL,
        /**
         * When set (map overlay path), enrich every speed-control zone inside this radius
         * (meters). Null keeps the AAC per-zone prefetch ([CorridorEnrichEligibility]).
         */
        mapQueryRadiusMeters: Double? = null,
    ): List<DangerZone> {
        if (!FeatureFlag.RADAR) {
            stateLock.withLock {
                cachedZones = emptyList()
                cacheCenterLat = Double.NaN
                cacheCenterLon = Double.NaN
                cacheRadiusKm = 0.0
                corridorAttempts.clear()
            }
            return emptyList()
        }

        val needRefresh = cachedZones.isEmpty() ||
            cacheCenterLat.isNaN() ||
            haversineKm(latitude, longitude, cacheCenterLat, cacheCenterLon) > cacheRadiusKm * 0.4

        // Soft-fail text is only meaningful for sources contacted on this query.
        // An AAC 100 km collect near Maizières hits LU (~27 km) and must not leave a
        // sticky "LuxembourgRadars timeout" on a later map/debug query at r=20 km
        // that never touches LU (GAS-39 / #461 gate).
        lastRadarSourceError = null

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
                // Drop attempt marks only for zones that left the cache — never wipe
                // empty/failure memory for radars we still keep (pan blink / re-poll).
                val liveIds = cachedZones.map { it.id }.toSet()
                corridorAttempts.keys.retainAll(liveIds)
            }
        }

        enrichNearbyWithRoadGeometry(
            latitude,
            longitude,
            corridorEnrichLimit,
            mapQueryRadiusMeters,
        )

        return cachedZones.filter { zone ->
            zone.distanceMetersFrom(latitude, longitude) <= radiusKm * 1000.0 + zone.radiusMeters
        }
    }

    /**
     * Road-following polygons (the exact alert hit-test geometry) of the zones within
     * [radiusKm] of the point, for drawing on phone / Android Auto maps.
     *
     * Enrich uses the **same** [radiusKm] circle (GAS-39) and up to
     * [CorridorEnrichEligibility.MAP_ENRICH_PER_CALL] zones per call so a zoomed-out
     * viewport does not keep urban radars without corridors.
     * [RadarCorridorOverlay.synthetic] is true when the ribbon is a bearing fallback (no OSM).
     */
    suspend fun roadCorridorRingsNear(
        latitude: Double,
        longitude: Double,
        radiusKm: Double = 8.0,
    ): List<RadarCorridorOverlay> =
        // Pass the map query radius into collect so national feeds (LU) are only
        // contacted when that area intersects the country — not the 100 km AAC default.
        zonesNear(
            latitude,
            longitude,
            radiusKm = radiusKm,
            corridorEnrichLimit = CorridorEnrichEligibility.MAP_ENRICH_PER_CALL,
            mapQueryRadiusMeters = radiusKm * 1000.0,
        )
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
        // Local collect only — do not expand to the 100 km AAC default (would pull LU from Metz).
        val collectRadiusKm = (matchRadiusMeters / 1000.0 + 5.0).coerceAtLeast(8.0)
        zonesNear(latitude, longitude, radiusKm = collectRadiusKm, corridorEnrichLimit = 0)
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
            corridorAttempts.remove(target.id)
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
    private suspend fun enrichNearbyWithRoadGeometry(
        latitude: Double,
        longitude: Double,
        limit: Int,
        mapQueryRadiusMeters: Double? = null,
    ) {
        val clock = nowMs()
        val pending = stateLock.withLock {
            cachedZones
                .filter {
                    it.kind == DangerZoneKind.SpeedControlArea &&
                        it.approachPaths.isEmpty() &&
                        it.corridorRings.isEmpty() &&
                        !CorridorEnrichAttemptPolicy.isBlocked(corridorAttempts[it.id], clock) &&
                        CorridorEnrichEligibility.isInRange(
                            distanceMeters = it.distanceMetersFrom(latitude, longitude),
                            zoneRadiusMeters = it.radiusMeters,
                            mapQueryRadiusMeters = mapQueryRadiusMeters,
                        )
                }
                .sortedBy { it.distanceMetersFrom(latitude, longitude) }
                .take(limit)
        }
        corridorLog.i {
            "enrich at ($latitude,$longitude): pending=${pending.size} cachedZones=${cachedZones.size}" +
                " mapR=${mapQueryRadiusMeters?.toInt() ?: -1}"
        }
        if (pending.isEmpty()) {
            // Keep #457 typed cause only while a nearby radar is still in the failure window;
            // clear once nothing nearby is affected (empty area / all corridors resolved).
            if (!nearbyRadarAffectedByFailedEnrich(latitude, longitude, clock, mapQueryRadiusMeters)) {
                lastCorridorFetchError = null
                lastCorridorFetchKind = null
            }
            return
        }

        lastCorridorFetchError = null
        lastCorridorFetchKind = null

        val roads = roadGeometryRepository
        var fetchFailed = false
        // One fetch covering all pending zones (and the map query circle when set).
        // Do not filter by zone roadClass — tile approaches already name the road;
        // class mismatch was dropping corridors.
        val coverRadiusM = maxOf(
            mapQueryRadiusMeters ?: 0.0,
            pending.maxOf { zone ->
                zone.distanceMetersFrom(latitude, longitude) + zone.radiusMeters
            },
        )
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

        val stamp = nowMs()
        for (zone in pending) {
            val backendApproaches = polylines.filter { RadarApproachMatching.matchesZone(it, zone) }
            val approachPaths = backendApproaches.map { it.points }
            val rings = if (approachPaths.isNotEmpty()) {
                RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(approachPaths)
            } else {
                emptyList()
            }
            if (rings.isEmpty()) {
                stateLock.withLock {
                    corridorAttempts[zone.id] = if (fetchFailed || roads == null) {
                        // Paced retry while the radar stays nearby — do not remember forever.
                        CorridorEnrichAttemptPolicy.recordFailed(stamp)
                    } else {
                        // Confirmed empty coverage — sticky for EMPTY_TTL_MS.
                        CorridorEnrichAttemptPolicy.recordEmpty(stamp)
                    }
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
                corridorAttempts.remove(zone.id)
            }
            corridorLog.i {
                "zone ${zone.id}: rings=${rings.size} approaches=${approachPaths.size} " +
                    "class=${zone.roadClass} (backend tiles only)"
            }
        }
    }

    /**
     * True when a nearby speed-control zone still lacks a corridor and is blocked by a
     * recent [CorridorEnrichAttemptPolicy.Outcome.Failed] attempt (paced retry window).
     * Permanent auth/config failures are recorded as Failed too, so they stay visible
     * while such a radar remains nearby.
     */
    private suspend fun nearbyRadarAffectedByFailedEnrich(
        latitude: Double,
        longitude: Double,
        clock: Long,
        mapQueryRadiusMeters: Double? = null,
    ): Boolean = stateLock.withLock {
        cachedZones.any { zone ->
            zone.kind == DangerZoneKind.SpeedControlArea &&
                zone.approachPaths.isEmpty() &&
                zone.corridorRings.isEmpty() &&
                CorridorEnrichEligibility.isInRange(
                    distanceMeters = zone.distanceMetersFrom(latitude, longitude),
                    zoneRadiusMeters = zone.radiusMeters,
                    mapQueryRadiusMeters = mapQueryRadiusMeters,
                ) &&
                corridorAttempts[zone.id]?.let { attempt ->
                    attempt.outcome == CorridorEnrichAttemptPolicy.Outcome.Failed &&
                        CorridorEnrichAttemptPolicy.isBlocked(attempt, clock)
                } == true
        }
    }

    /**
     * Collects radar anchors from each country feed independently.
     * National feeds are only contacted when the query circle intersects that
     * country's territory ([ParkingRegion.intersectsQueryCircle]) — Metz must
     * never hit geoportail.lu. A hanging / failing source must not abort the
     * others or prevent Worker tile corridor enrichment (GAS-36).
     */
    private suspend fun collectRecords(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
    ): List<FranceRadarRecord> {
        val records = mutableListOf<FranceRadarRecord>()
        val sourceErrors = mutableListOf<String>()
        val countries = ParkingRegion.countryCodesIntersectingQueryCircle(
            latitude,
            longitude,
            radiusKm,
        )

        runCatching {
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
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            sourceErrors += "Lufop: ${GastonApiCredentials.sanitizeMessage(e.message ?: e::class.simpleName)}"
            corridorLog.w(e) { "Lufop radar source failed — continuing with other feeds" }
        }

        if ("LU" in countries) {
            runCatching {
                val luClient = luxembourgRadarsClient
                if (luClient != null) {
                    luClient.getRecordsNear(latitude, longitude, radiusKm).forEach { lu ->
                        records.add(lu.toFranceRadarRecord())
                    }
                    // Soft-fail detail from the client (timeout / HTTP) — not a corridor outage.
                    luClient.lastFetchError?.let { sourceErrors += it }
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                sourceErrors += "LuxembourgRadars: ${GastonApiCredentials.sanitizeMessage(e.message ?: e::class.simpleName)}"
                corridorLog.w(e) { "Luxembourg radar source failed — continuing with other feeds" }
            }
        }

        if (records.isEmpty() && "FR" in countries) {
            runCatching {
                franceRadarsClient?.getRecordsNear(latitude, longitude, radiusKm)?.let { records.addAll(it) }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                sourceErrors += "FranceRadars: ${GastonApiCredentials.sanitizeMessage(e.message ?: e::class.simpleName)}"
                corridorLog.w(e) { "FranceRadars source failed — continuing" }
            }
        }

        lastRadarSourceError = sourceErrors.lastOrNull()
        return records
    }

    fun clear() {
        cachedZones = emptyList()
        cacheCenterLat = Double.NaN
        cacheCenterLon = Double.NaN
        cacheRadiusKm = 0.0
        corridorAttempts.clear()
        lastCorridorFetchError = null
        lastCorridorFetchKind = null
        lastRadarSourceError = null
    }

    /** For tests / diagnostics: is the mix not 100% radar-derived? */
    fun hasNonRadarZones(zones: List<DangerZone>): Boolean =
        zones.any { it.kind != DangerZoneKind.SpeedControlArea || it.source == StaticNonRadarDangerZones.SOURCE }

    companion object {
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
