package fr.geoking.gaston.persistence

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        StationPriceSampleEntity::class,
        MarketDailyQuoteEntity::class,
        LocalFuelAvgDailyEntity::class,
        FuelPricePredictionEntity::class,
        FuelPricePredictionScoreEntity::class,
        PoiCacheEntity::class,
        NationalFuelPriceEntity::class,
        MaintenanceEventEntity::class,
        ServiceIntervalEntity::class,
        TrafficEventEntity::class,
        RoadCacheRegionEntity::class,
        RoadPolylineEntity::class,
        RadarCorridorEntity::class,
        RadarTileEntity::class,
        IrveFrTileEntity::class,
        SupermarketEnrichRegionEntity::class,
        OsmFuelEnrichRegionEntity::class,
    ],
    version = 19,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun stationPriceSampleDao(): StationPriceSampleDao
    abstract fun marketDailyQuoteDao(): MarketDailyQuoteDao
    abstract fun localFuelAvgDailyDao(): LocalFuelAvgDailyDao
    abstract fun fuelPricePredictionDao(): FuelPricePredictionDao
    abstract fun fuelPricePredictionScoreDao(): FuelPricePredictionScoreDao
    abstract fun poiCacheDao(): PoiCacheDao
    abstract fun nationalFuelPriceDao(): NationalFuelPriceDao
    abstract fun maintenanceEventDao(): MaintenanceEventDao
    abstract fun serviceIntervalDao(): ServiceIntervalDao
    abstract fun trafficEventDao(): TrafficEventDao
    abstract fun roadCacheDao(): RoadCacheDao
    abstract fun radarCorridorDao(): RadarCorridorDao
    abstract fun radarTileDao(): RadarTileDao
    abstract fun irveFrTileDao(): IrveFrTileDao
    abstract fun supermarketEnrichRegionDao(): SupermarketEnrichRegionDao
    abstract fun osmFuelEnrichRegionDao(): OsmFuelEnrichRegionDao
}
