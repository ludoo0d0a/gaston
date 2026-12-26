package fr.geoking.gaston.road

import fr.geoking.gaston.persistence.RadarTileDao
import fr.geoking.gaston.persistence.RadarTileEntity

class RoomRadarTileStore(
    private val dao: RadarTileDao,
) : RadarTileStore {
    override suspend fun get(cell: String, version: String): CachedRadarTile? =
        dao.get(cell, version)?.toCached()

    override suspend fun getLatest(cell: String): CachedRadarTile? =
        dao.getLatest(cell)?.toCached()

    override suspend fun put(tile: CachedRadarTile) {
        dao.insert(
            RadarTileEntity(
                cell = tile.cell,
                version = tile.version,
                etag = tile.etag,
                payloadJson = tile.payloadJson,
                fetchedAtMs = tile.fetchedAtMs,
            ),
        )
    }

    override suspend fun deleteVersionsOtherThan(version: String) {
        dao.deleteVersionsOtherThan(version)
    }

    override suspend fun clear() {
        dao.clear()
    }

    private fun RadarTileEntity.toCached() = CachedRadarTile(
        cell = cell,
        version = version,
        etag = etag,
        payloadJson = payloadJson,
        fetchedAtMs = fetchedAtMs,
    )
}
