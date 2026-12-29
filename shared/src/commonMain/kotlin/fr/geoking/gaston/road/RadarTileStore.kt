package fr.geoking.gaston.road

/**
 * Offline-first cache for Worker radar tiles, keyed by **cell + dataset_version**.
 * Implementations must survive process death (Room on Android).
 */
interface RadarTileStore {
    suspend fun get(cell: String, version: String): CachedRadarTile?
    /** Any cached version of [cell] (offline fallback when network/manifest fails). */
    suspend fun getLatest(cell: String): CachedRadarTile?
    suspend fun put(tile: CachedRadarTile)
    suspend fun deleteVersionsOtherThan(version: String)
    suspend fun clear()
}

data class CachedRadarTile(
    val cell: String,
    val version: String,
    val etag: String?,
    val payloadJson: String,
    val fetchedAtMs: Long,
)

data class RadarTileDataStatus(
    val datasetVersion: String? = null,
    val source: String = "none",
    val cacheAgeMs: Long? = null,
    val lastFetchAtMs: Long? = null,
    val cellsRequested: Int = 0,
    val cellsFromNetwork: Int = 0,
    val cellsFromCache: Int = 0,
    val cellsNotModified: Int = 0,
    val radarCount: Int = 0,
    val approachCount: Int = 0,
    val offline: Boolean = false,
    val lastError: String? = null,
    /** Typed cause when [lastError] is set — preserved for corridor unavailable UX. */
    val lastFailureKind: RoadGeometryFailureKind? = null,
)
