package fr.geoking.gaston.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RadarTileDao {
    @Query("SELECT * FROM radar_tile_entity WHERE cell = :cell AND version = :version LIMIT 1")
    suspend fun get(cell: String, version: String): RadarTileEntity?

    @Query(
        """
        SELECT * FROM radar_tile_entity
        WHERE cell = :cell
        ORDER BY fetchedAtMs DESC
        LIMIT 1
        """,
    )
    suspend fun getLatest(cell: String): RadarTileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tile: RadarTileEntity)

    @Query("DELETE FROM radar_tile_entity WHERE version != :version")
    suspend fun deleteVersionsOtherThan(version: String)

    @Query("DELETE FROM radar_tile_entity")
    suspend fun clear()
}
