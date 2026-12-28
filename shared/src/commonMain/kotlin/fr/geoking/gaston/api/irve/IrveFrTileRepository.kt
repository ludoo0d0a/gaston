package fr.geoking.gaston.api.irve

import fr.geoking.gaston.geo.Geohash
import fr.geoking.gaston.shared.location.haversineKm
import kotlinx.serialization.json.Json

/**
 * Fetches IRVE FR tiles around a point, caches by cell+version in [store],
 * returns stations within [radiusKm]. Offline-first on network failure.
 */
class IrveFrTileRepository(
    private val apiClient: GastonIrveFrTilesApiClient,
    private val store: IrveFrTileStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
    }

    data class Bundle(
        val stations: List<IrveFrTileStation>,
        val version: String?,
        val source: String,
        val offline: Boolean = false,
        val lastError: String? = null,
    )

    suspend fun fetchAround(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
    ): Bundle {
        val now = clockMs()
        val cells = Geohash.cellsAround(latitude, longitude, radiusKm).take(80)

        val manifestResult = apiClient.fetchManifest()
        var version: String? = null
        var offline = false
        var lastError: String? = null

        when (manifestResult) {
            is IrveFrManifestFetch.Ok -> version = manifestResult.manifest.version
            is IrveFrManifestFetch.NotModified -> version = manifestResult.version
            is IrveFrManifestFetch.Error -> {
                lastError = "manifest: ${manifestResult.message}"
                offline = true
            }
            IrveFrManifestFetch.Unavailable -> {
                lastError = "irve_fr_tiles_api_unconfigured"
                offline = true
            }
        }

        val split = (manifestResult as? IrveFrManifestFetch.Ok)?.manifest?.split.orEmpty()
        val expanded = expandSplit(cells, split).take(120)

        val stations = mutableListOf<IrveFrTileStation>()
        val seen = mutableSetOf<String>()
        var usedVersion: String? = version

        for (cell in expanded) {
            val cachedForVersion = version?.let { store.get(cell, it) }
            val etag = cachedForVersion?.etag

            if (version != null && !offline) {
                when (val fetch = apiClient.fetchTile(cell, ifNoneMatch = etag)) {
                    is IrveFrTileCellFetch.Ok -> {
                        // version is non-null in this branch (!offline && version != null)
                        val v = fetch.version ?: version!!
                        usedVersion = v
                        store.put(
                            CachedIrveFrTile(
                                cell = cell,
                                version = v,
                                etag = fetch.etag,
                                payloadJson = fetch.rawJson,
                                fetchedAtMs = now,
                            ),
                        )
                        mergeStations(fetch.cell.stations, stations, seen)
                    }
                    is IrveFrTileCellFetch.NotModified -> {
                        if (cachedForVersion != null) {
                            mergeJson(cachedForVersion.payloadJson, stations, seen)
                        }
                    }
                    is IrveFrTileCellFetch.Missing -> Unit
                    is IrveFrTileCellFetch.Error -> {
                        lastError = "tile $cell: ${fetch.message}"
                        val fallback = cachedForVersion ?: store.getLatest(cell)
                        if (fallback != null) {
                            offline = true
                            usedVersion = fallback.version
                            mergeJson(fallback.payloadJson, stations, seen)
                        }
                    }
                    IrveFrTileCellFetch.Unavailable -> {
                        offline = true
                        lastError = "tiles_api_unconfigured"
                    }
                }
            } else {
                val fallback = cachedForVersion ?: store.getLatest(cell)
                if (fallback != null) {
                    usedVersion = fallback.version
                    mergeJson(fallback.payloadJson, stations, seen)
                }
            }
        }

        if (usedVersion != null) {
            store.deleteVersionsOtherThan(usedVersion)
        }

        val filtered = stations.filter { s ->
            haversineKm(latitude, longitude, s.lat, s.lon) <= radiusKm
        }

        return Bundle(
            stations = filtered,
            version = usedVersion,
            source = if (offline) "cache" else "network",
            offline = offline,
            lastError = lastError,
        )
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

    private fun mergeStations(
        incoming: List<IrveFrTileStation>,
        out: MutableList<IrveFrTileStation>,
        seen: MutableSet<String>,
    ) {
        for (s in incoming) {
            if (s.id.isBlank() || s.id in seen) continue
            seen.add(s.id)
            out.add(s)
        }
    }

    private fun mergeJson(
        payloadJson: String,
        out: MutableList<IrveFrTileStation>,
        seen: MutableSet<String>,
    ) {
        runCatching {
            val cell = json.decodeFromString(IrveFrTileCell.serializer(), payloadJson)
            mergeStations(cell.stations, out, seen)
        }
    }
}
