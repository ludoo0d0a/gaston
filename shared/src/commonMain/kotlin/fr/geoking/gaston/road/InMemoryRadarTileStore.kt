package fr.geoking.gaston.road

/**
 * Process-memory [RadarTileStore] for unit tests and hosts without Room.
 */
class InMemoryRadarTileStore : RadarTileStore {
    private val byKey = linkedMapOf<String, CachedRadarTile>()

    private fun key(cell: String, version: String) = "$cell|$version"

    override suspend fun get(cell: String, version: String): CachedRadarTile? =
        byKey[key(cell, version)]

    override suspend fun getLatest(cell: String): CachedRadarTile? =
        byKey.values.filter { it.cell == cell }.maxByOrNull { it.fetchedAtMs }

    override suspend fun put(tile: CachedRadarTile) {
        byKey[key(tile.cell, tile.version)] = tile
    }

    override suspend fun deleteVersionsOtherThan(version: String) {
        val remove = byKey.keys.filter { !it.endsWith("|$version") }
        remove.forEach { byKey.remove(it) }
    }

    override suspend fun clear() {
        byKey.clear()
    }
}
