package fr.geoking.gaston.api.irve

/**
 * Offline-first cache for Worker IRVE FR tiles, keyed by **cell + dataset_version**.
 * Implementations must survive process death (Room on Android).
 */
interface IrveFrTileStore {
    suspend fun get(cell: String, version: String): CachedIrveFrTile?
    suspend fun getLatest(cell: String): CachedIrveFrTile?
    suspend fun put(tile: CachedIrveFrTile)
    suspend fun deleteVersionsOtherThan(version: String)
    suspend fun clear()
}

data class CachedIrveFrTile(
    val cell: String,
    val version: String,
    val etag: String?,
    val payloadJson: String,
    val fetchedAtMs: Long,
)

/** Process-local cache (tests / hosts without Room). */
class InMemoryIrveFrTileStore : IrveFrTileStore {
    private val byKey = mutableMapOf<String, CachedIrveFrTile>()
    private val latestByCell = mutableMapOf<String, CachedIrveFrTile>()

    private fun key(cell: String, version: String) = "$cell::$version"

    override suspend fun get(cell: String, version: String): CachedIrveFrTile? =
        byKey[key(cell, version)]

    override suspend fun getLatest(cell: String): CachedIrveFrTile? = latestByCell[cell]

    override suspend fun put(tile: CachedIrveFrTile) {
        byKey[key(tile.cell, tile.version)] = tile
        val prev = latestByCell[tile.cell]
        if (prev == null || tile.fetchedAtMs >= prev.fetchedAtMs) {
            latestByCell[tile.cell] = tile
        }
    }

    override suspend fun deleteVersionsOtherThan(version: String) {
        val remove = byKey.filterValues { it.version != version }.keys
        remove.forEach { byKey.remove(it) }
        latestByCell.entries.removeAll { it.value.version != version }
    }

    override suspend fun clear() {
        byKey.clear()
        latestByCell.clear()
    }
}
