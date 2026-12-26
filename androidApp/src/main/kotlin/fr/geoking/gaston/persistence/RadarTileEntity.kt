package fr.geoking.gaston.persistence

import androidx.room.Entity
import androidx.room.Index

/**
 * Cached Worker radar tile JSON, keyed by geohash cell + dataset version.
 * Survives process death — see docs/radar-tiles.md.
 */
@Entity(
    tableName = "radar_tile_entity",
    primaryKeys = ["cell", "version"],
    indices = [
        Index(value = ["fetchedAtMs"]),
        Index(value = ["cell"]),
    ],
)
data class RadarTileEntity(
    val cell: String,
    val version: String,
    val etag: String?,
    val payloadJson: String,
    val fetchedAtMs: Long,
)
