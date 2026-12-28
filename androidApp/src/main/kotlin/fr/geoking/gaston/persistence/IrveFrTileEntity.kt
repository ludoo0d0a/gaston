package fr.geoking.gaston.persistence

import androidx.room.Entity
import androidx.room.Index

/**
 * Cached Worker French IRVE tile JSON, keyed by geohash cell + dataset version.
 * Survives process death — same pattern as [RadarTileEntity].
 */
@Entity(
    tableName = "irve_fr_tile_entity",
    primaryKeys = ["cell", "version"],
    indices = [
        Index(value = ["fetchedAtMs"]),
        Index(value = ["cell"]),
    ],
)
data class IrveFrTileEntity(
    val cell: String,
    val version: String,
    val etag: String?,
    val payloadJson: String,
    val fetchedAtMs: Long,
)
