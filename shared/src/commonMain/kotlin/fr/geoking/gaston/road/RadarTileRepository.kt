package fr.geoking.gaston.road

import fr.geoking.gaston.api.radars.GastonRadarTilesApiClient
import fr.geoking.gaston.api.radars.RadarRoadsApproach
import fr.geoking.gaston.api.radars.RadarTileCell
import fr.geoking.gaston.api.radars.RadarTileRadar
import fr.geoking.gaston.api.radars.TileCellFetch
import fr.geoking.gaston.api.radars.TileManifestFetch
import fr.geoking.gaston.geo.Geohash
import fr.geoking.gaston.shared.location.haversineKm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlin.math.min

/**
 * Fetches radar tiles around the user (and optional route-ahead points), caches by
 * cell+version in [store], assembles ≤[maxRadars] closest radars. Offline-first:
 * on network failure returns last good cached tiles and updates [status].
 */
class RadarTileRepository(
    private val apiClient: GastonRadarTilesApiClient,
    private val store: RadarTileStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxRadars: Int = DEFAULT_MAX_RADARS,
) {
    companion object {
        const val DEFAULT_MAX_RADARS = 200
        private val json = Json { ignoreUnknownKeys = true }
    }

    private val _status = MutableStateFlow(RadarTileDataStatus())
    val status: StateFlow<RadarTileDataStatus> = _status.asStateFlow()

    data class Bundle(
        val radars: List<RadarTileRadar>,
        val approaches: List<RadarRoadsApproach>,
        val version: String?,
        val source: String,
    )

    suspend fun fetchAround(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
        routeAhead: List<Pair<Double, Double>> = emptyList(),
    ): Bundle {
        val now = clockMs()
        val cells = Geohash.cellsAround(latitude, longitude, radiusKm, routeAhead = routeAhead)
            .take(80)

        val manifestResult = apiClient.fetchManifest()
        var version: String? = null
        var offline = false
        var lastError: String? = null
        var lastFailureKind: RoadGeometryFailureKind? = null

        when (manifestResult) {
            is TileManifestFetch.Ok -> version = manifestResult.manifest.version
            is TileManifestFetch.NotModified -> version = manifestResult.version
            is TileManifestFetch.Error -> {
                lastError = if (manifestResult.kind == RoadGeometryFailureKind.MalformedKey) {
                    "api_key_malformed"
                } else {
                    "manifest: HTTP ${manifestResult.status ?: "?"}: ${manifestResult.message}"
                }
                lastFailureKind = manifestResult.kind
                offline = true
            }
            TileManifestFetch.Unavailable -> {
                lastError = "tiles_api_unconfigured"
                lastFailureKind = RoadGeometryFailureKind.Unconfigured
                offline = true
            }
        }

        val split = (manifestResult as? TileManifestFetch.Ok)?.manifest?.split.orEmpty()
        val expanded = expandSplit(cells, split).take(120)

        var fromNetwork = 0
        var fromCache = 0
        var notModified = 0
        var missingNoCache = 0
        var missingWithStale = 0
        val radars = mutableListOf<RadarTileRadar>()
        val approaches = mutableListOf<RadarRoadsApproach>()
        val seenRadar = mutableSetOf<String>()
        val seenApproach = mutableSetOf<String>()
        var oldestFetch: Long? = null
        var usedVersion: String? = version

        for (cell in expanded) {
            val cachedForVersion = version?.let { store.get(cell, it) }
            val etag = cachedForVersion?.etag

            if (version != null && !offline) {
                when (val fetch = apiClient.fetchTile(cell, ifNoneMatch = etag)) {
                    is TileCellFetch.Ok -> {
                        fromNetwork++
                        val v = fetch.version ?: version
                        usedVersion = v
                        store.put(
                            CachedRadarTile(
                                cell = cell,
                                version = v!!,
                                etag = fetch.etag,
                                payloadJson = fetch.rawJson,
                                fetchedAtMs = now,
                            ),
                        )
                        mergeTile(fetch.cell, radars, approaches, seenRadar, seenApproach)
                        oldestFetch = minOfNullable(oldestFetch, now)
                    }
                    is TileCellFetch.NotModified -> {
                        notModified++
                        fromCache++
                        if (cachedForVersion != null) {
                            mergeJson(cachedForVersion.payloadJson, radars, approaches, seenRadar, seenApproach)
                            oldestFetch = minOfNullable(oldestFetch, cachedForVersion.fetchedAtMs)
                        }
                    }
                    is TileCellFetch.Missing -> {
                        // 404: keep last-good Room tile (any version). Do not treat as a
                        // confirmed empty cell when we previously had approaches — otherwise
                        // a hash-diff orphan / missing stable key wipes corridors and the
                        // enrich path sticky-marks Empty for 6h (GAS-39).
                        // Do not flip [offline] mid-loop — sibling cells may still 200.
                        val fallback = cachedForVersion ?: store.getLatest(cell)
                        if (fallback != null) {
                            missingWithStale++
                            fromCache++
                            usedVersion = fallback.version
                            mergeJson(fallback.payloadJson, radars, approaches, seenRadar, seenApproach)
                            oldestFetch = minOfNullable(oldestFetch, fallback.fetchedAtMs)
                        } else {
                            missingNoCache++
                        }
                    }
                    is TileCellFetch.Error -> {
                        lastError = if (fetch.kind == RoadGeometryFailureKind.MalformedKey) {
                            "api_key_malformed"
                        } else {
                            "tile $cell: HTTP ${fetch.status ?: "?"}: ${fetch.message}"
                        }
                        lastFailureKind = fetch.kind
                        val fallback = cachedForVersion ?: store.getLatest(cell)
                        if (fallback != null) {
                            fromCache++
                            offline = true
                            usedVersion = fallback.version
                            mergeJson(fallback.payloadJson, radars, approaches, seenRadar, seenApproach)
                            oldestFetch = minOfNullable(oldestFetch, fallback.fetchedAtMs)
                        }
                    }
                    TileCellFetch.Unavailable -> {
                        offline = true
                        lastError = "tiles_api_unconfigured"
                        lastFailureKind = RoadGeometryFailureKind.Unconfigured
                    }
                }
            } else {
                val fallback = cachedForVersion ?: store.getLatest(cell)
                if (fallback != null) {
                    fromCache++
                    usedVersion = fallback.version
                    mergeJson(fallback.payloadJson, radars, approaches, seenRadar, seenApproach)
                    oldestFetch = minOfNullable(oldestFetch, fallback.fetchedAtMs)
                }
            }
        }

        // Only drop older Room versions once every requested cell answered from the
        // current manifest (network or 304). Wiping after a partial/all-404 pass
        // deletes the only recovery path for cells still served from stale (GAS-39).
        val gotCurrentVersionData = fromNetwork + notModified > 0
        if (version != null && gotCurrentVersionData && missingWithStale == 0) {
            runCatching { store.deleteVersionsOtherThan(version) }
        }

        // All cells 404'd with no Room fallback — surface a typed miss so enrich
        // records Failed (30s retry) instead of sticky Empty (6h).
        if (
            expanded.isNotEmpty() &&
            fromNetwork == 0 &&
            fromCache == 0 &&
            notModified == 0 &&
            missingNoCache > 0 &&
            lastError == null
        ) {
            lastError = "tiles_all_missing"
            lastFailureKind = RoadGeometryFailureKind.Network
            offline = true
        } else if (missingWithStale > 0 && fromNetwork == 0 && lastError == null) {
            lastError = "tiles_404_using_stale_cache"
            lastFailureKind = RoadGeometryFailureKind.Network
            offline = true
        }

        val selected = selectClosest(radars, latitude, longitude, maxRadars)
        val selectedIds = selected.map { it.id }.toSet()
        val selectedApproaches = approaches.filter { it.radarId in selectedIds }
        val source = when {
            fromNetwork > 0 && fromCache == 0 && !offline -> "r2-tiles"
            fromNetwork > 0 -> "r2-tiles+cache"
            fromCache > 0 -> "room-cache"
            else -> "empty"
        }

        _status.value = RadarTileDataStatus(
            datasetVersion = usedVersion,
            source = source,
            cacheAgeMs = oldestFetch?.let { now - it },
            lastFetchAtMs = now,
            cellsRequested = expanded.size,
            cellsFromNetwork = fromNetwork,
            cellsFromCache = fromCache,
            cellsNotModified = notModified,
            radarCount = selected.size,
            approachCount = selectedApproaches.size,
            offline = offline,
            lastError = lastError,
            lastFailureKind = lastFailureKind,
        )

        return Bundle(
            radars = selected,
            approaches = selectedApproaches,
            version = usedVersion,
            source = source,
        )
    }

    suspend fun clearCache() {
        store.clear()
        _status.value = RadarTileDataStatus()
    }

    private fun expandSplit(
        cells: List<String>,
        split: Map<String, List<String>>,
    ): List<String> {
        if (split.isEmpty()) return cells
        val out = linkedSetOf<String>()
        for (c in cells) {
            val kids = split[c]
            if (!kids.isNullOrEmpty()) out.addAll(kids) else out.add(c)
        }
        return out.toList()
    }

    private fun mergeTile(
        tile: RadarTileCell,
        radars: MutableList<RadarTileRadar>,
        approaches: MutableList<RadarRoadsApproach>,
        seenRadar: MutableSet<String>,
        seenApproach: MutableSet<String>,
    ) {
        for (r in tile.radars) {
            if (r.id.isBlank() || r.id in seenRadar) continue
            seenRadar.add(r.id)
            radars.add(r)
        }
        for (a in tile.approaches) {
            if (a.id.isBlank() || a.id in seenApproach) continue
            seenApproach.add(a.id)
            approaches.add(a)
        }
    }

    private fun mergeJson(
        payloadJson: String,
        radars: MutableList<RadarTileRadar>,
        approaches: MutableList<RadarRoadsApproach>,
        seenRadar: MutableSet<String>,
        seenApproach: MutableSet<String>,
    ) {
        val tile = runCatching {
            json.decodeFromString(RadarTileCell.serializer(), payloadJson)
        }.getOrNull() ?: return
        mergeTile(tile, radars, approaches, seenRadar, seenApproach)
    }

    private fun selectClosest(
        radars: List<RadarTileRadar>,
        lat: Double,
        lon: Double,
        limit: Int,
    ): List<RadarTileRadar> {
        if (radars.size <= limit) {
            return radars.sortedBy { haversineKm(lat, lon, it.lat, it.lon) }
        }
        return radars
            .sortedBy { haversineKm(lat, lon, it.lat, it.lon) }
            .take(min(limit, radars.size))
    }

    private fun minOfNullable(a: Long?, b: Long): Long = if (a == null) b else min(a, b)
}
