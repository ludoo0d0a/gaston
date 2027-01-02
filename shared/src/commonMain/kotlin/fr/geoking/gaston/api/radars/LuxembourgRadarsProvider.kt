package fr.geoking.gaston.api.radars

import fr.geoking.gaston.parking.ParkingRegion
import fr.geoking.gaston.poi.AbstractPoiProvider
import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiProviderRules
import fr.geoking.gaston.poi.PoiSearchRequest
import fr.geoking.gaston.poi.radiusKmFromMapViewport

class LuxembourgRadarsProvider(
    private val client: LuxembourgRadarsClient,
    private val defaultRadiusKm: Double = 25.0
) : AbstractPoiProvider() {

    override val usageRules: PoiProviderRules = PoiProviderRules(
        countries = setOf("LU")
    )

    override fun supportedCategories(): Set<PoiCategory> = setOf(PoiCategory.Radar)

    /**
     * Only query when the search circle (viewport-derived or [defaultRadiusKm])
     * intersects Luxembourg territory — Metz r=20/25 must not hit geoportail.lu.
     */
    override fun shouldQuery(latitude: Double, longitude: Double, viewport: MapViewport?): Boolean {
        val radius = viewport?.let {
            radiusKmFromMapViewport(latitude, longitude, it).toDouble().coerceIn(2.0, 100.0)
        } ?: defaultRadiusKm
        return ParkingRegion.Luxembourg.intersectsQueryCircle(latitude, longitude, radius)
    }

    override suspend fun search(request: PoiSearchRequest): List<Poi> {
        if (!shouldQuery(request.latitude, request.longitude, request.viewport)) {
            return emptyList()
        }
        val radius = request.viewport?.let {
            radiusKmFromMapViewport(request.latitude, request.longitude, it).toDouble().coerceIn(2.0, 100.0)
        } ?: defaultRadiusKm
        return client.getRadarsNear(request.latitude, request.longitude, radiusKm = radius)
    }

    override suspend fun getGasStations(
        latitude: Double,
        longitude: Double,
        viewport: MapViewport?
    ): List<Poi> {
        return search(PoiSearchRequest(latitude, longitude, viewport, categories = setOf(PoiCategory.Radar)))
    }

    override suspend fun clearCache() {
        client.clearCache()
    }
}
