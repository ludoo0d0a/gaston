package fr.geoking.gaston.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface IrveFrTileDao {
    @Query("SELECT * FROM irve_fr_tile_entity WHERE cell = :cell AND version = :version LIMIT 1")
    suspend fun get(cell: String, version: String): IrveFrTileEntity?

    @Query(
        """
        SELECT * FROM irve_fr_tile_entity
        WHERE cell = :cell
        ORDER BY fetchedAtMs DESC
        LIMIT 1
        """,
    )
    suspend fun getLatest(cell: String): IrveFrTileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tile: IrveFrTileEntity)

    @Query("DELETE FROM irve_fr_tile_entity WHERE version != :version")
    suspend fun deleteVersionsOtherThan(version: String)

    @Query("DELETE FROM irve_fr_tile_entity")
    suspend fun clear()
}
