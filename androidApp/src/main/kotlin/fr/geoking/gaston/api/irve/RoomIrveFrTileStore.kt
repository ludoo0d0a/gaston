package fr.geoking.gaston.api.irve

import fr.geoking.gaston.persistence.IrveFrTileDao
import fr.geoking.gaston.persistence.IrveFrTileEntity

class RoomIrveFrTileStore(
    private val dao: IrveFrTileDao,
) : IrveFrTileStore {
    override suspend fun get(cell: String, version: String): CachedIrveFrTile? =
        dao.get(cell, version)?.toCached()

    override suspend fun getLatest(cell: String): CachedIrveFrTile? =
        dao.getLatest(cell)?.toCached()

    override suspend fun put(tile: CachedIrveFrTile) {
        dao.insert(
            IrveFrTileEntity(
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

    private fun IrveFrTileEntity.toCached() = CachedIrveFrTile(
        cell = cell,
        version = version,
        etag = etag,
        payloadJson = payloadJson,
        fetchedAtMs = fetchedAtMs,
    )
}
