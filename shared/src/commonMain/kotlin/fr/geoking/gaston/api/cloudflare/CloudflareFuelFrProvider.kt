package fr.geoking.gaston.api.cloudflare

import fr.geoking.gaston.api.routex.PoiAmenities
import fr.geoking.gaston.poi.FuelPrice
import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.radiusKmFromMapViewport
import fr.geoking.gaston.shared.location.haversineKm
import io.ktor.client.HttpClient

/**
 * French fuel stations from Cloudflare R2 geohash tiles (brand-enriched).
 * Used when [fr.geoking.gaston.FeatureFlag.CLOUDFLARE_FUEL_FR_API] is on.
 * On network/API error returns empty so callers can fall back to local providers.
 */
class CloudflareFuelFrProvider(
    private val client: HttpClient,
    private val baseUrl: String,
    private val apiKey: String,
    private val radiusKm: Int = 15,
) : PoiProvider {

    private val tilesClient = CloudflareFuelFrClient(client, baseUrl, apiKey)

    override fun supportedCategories(): Set<PoiCategory> = setOf(PoiCategory.Gas)

    override suspend fun getGasStations(
        latitude: Double,
        longitude: Double,
        viewport: MapViewport?,
    ): List<Poi> {
        if (!tilesClient.isConfigured) return emptyList()

        val effectiveRadiusKm = viewport
            ?.let {
                radiusKmFromMapViewport(latitude, longitude, it)
                    .coerceIn(1, 50)
            }
            ?: radiusKm

        val cells = CloudflareFuelFrClient.cellsForViewport(
            latitude = latitude,
            longitude = longitude,
            radiusKm = effectiveRadiusKm.toDouble(),
        )
        if (cells.isEmpty()) return emptyList()

        val byId = linkedMapOf<String, Poi>()
        var anyOk = false
        var hardFailure = false

        for (cell in cells) {
            when (val result = tilesClient.fetchTile(cell)) {
                is FuelFrTileFetch.Ok -> {
                    anyOk = true
                    for (station in result.tile.stations) {
                        val poi = station.toPoi() ?: continue
                        val dist = haversineKm(latitude, longitude, poi.latitude, poi.longitude)
                        if (dist <= effectiveRadiusKm + 1.0) {
                            byId.putIfAbsent(poi.id, poi)
                        }
                    }
                }
                is FuelFrTileFetch.Missing, is FuelFrTileFetch.NotModified -> {
                    // empty / unchanged cell — fine
                }
                is FuelFrTileFetch.Unavailable -> return emptyList()
                is FuelFrTileFetch.Error -> {
                    hardFailure = true
                }
            }
        }

        if (!anyOk && hardFailure) return emptyList()
        return byId.values.toList()
    }
}

internal fun FuelFrStationDto.toPoi(): Poi? {
    if (!lat.isFinite() || !lon.isFinite()) return null
    val fuelPrices = fuels.map { f ->
        FuelPrice(
            fuelName = f.name,
            price = f.price,
            updatedAt = f.updatedAt,
            outOfStock = f.outOfStock,
            shortageType = f.shortageType,
            shortageStart = f.shortageStart,
        )
    }.ifEmpty { null }
    val latestUpdate = fuelPrices?.mapNotNull { it.updatedAt }?.maxOrNull()
    val amenities = if (open24h || isOnHighway || services.isNotEmpty()) {
        PoiAmenities(
            open24h = if (open24h) true else null,
            motorwayIndicator = if (isOnHighway) true else null,
        )
    } else {
        null
    }
    return Poi(
        id = id,
        refId = id,
        name = name.ifBlank { brand ?: "Station" },
        address = address,
        latitude = lat,
        longitude = lon,
        brand = brand,
        isOnHighway = isOnHighway,
        fuelPrices = fuelPrices,
        amenities = amenities,
        source = source ?: "CloudflareFuelFr",
        sourceUpdates = latestUpdate?.let { mapOf("CloudflareFuelFr" to it) },
        poiCategory = PoiCategory.Gas,
    )
}
