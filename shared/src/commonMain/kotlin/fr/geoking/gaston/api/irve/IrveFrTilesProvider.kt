package fr.geoking.gaston.api.irve

import fr.geoking.gaston.poi.IrveDetails
import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.radiusKmFromMapViewport

/**
 * French IRVE stations from Gaston Cloudflare R2 geohash tiles.
 * Used when [fr.geoking.gaston.FeatureFlag.IRVE_FR_CLOUDFLARE_TILES] is ON.
 */
class IrveFrTilesProvider(
    private val repository: IrveFrTileRepository,
    private val radiusKm: Int = 15,
    private val limit: Int = 500,
) : PoiProvider {

    override fun supportedCategories(): Set<PoiCategory> = setOf(PoiCategory.Irve)

    override suspend fun getGasStations(
        latitude: Double,
        longitude: Double,
        viewport: MapViewport?,
    ): List<Poi> {
        val effectiveRadiusKm = viewport
            ?.let {
                radiusKmFromMapViewport(latitude, longitude, it)
                    .coerceIn(1, 50)
            }
            ?: radiusKm

        val bundle = repository.fetchAround(
            latitude = latitude,
            longitude = longitude,
            radiusKm = effectiveRadiusKm.toDouble(),
        )
        return bundle.stations
            .asSequence()
            .map { it.toPoi() }
            .take(limit)
            .toList()
    }

    override suspend fun clearCache() {
        // Tile store clear is owned by DI / Room; provider is stateless beyond repo.
    }
}

internal fun IrveFrTileStation.toPoi(): Poi {
    val powerLabel = powerKwMax?.let { " • ${it.toInt()} kW" }.orEmpty()
    val displayName = (name?.takeIf { it.isNotBlank() } ?: brand ?: "Station IRVE") + powerLabel
    return Poi(
        id = id,
        name = displayName,
        address = address.orEmpty(),
        latitude = lat,
        longitude = lon,
        brand = brand,
        isElectric = true,
        poiCategory = PoiCategory.Irve,
        powerKw = powerKwMax,
        operator = operator,
        isOnHighway = isOnHighway,
        chargePointCount = chargePointCount,
        fuelPrices = null,
        irveDetails = IrveDetails(
            connectorTypes = connectors.toSet(),
            pdcIds = pdcIds.toSet(),
            totalConnectors = chargePointCount,
        ),
        source = source?.let { "Cloudflare IRVE ($it)" } ?: "Cloudflare IRVE",
    )
}
