package fr.geoking.gaston.api.geocoding

/**
 * Routes live typing to [PhotonGeocodingClient] (Nominatim-policy compliant autocomplete)
 * and explicit submit / final search to throttled [NominatimGeocodingClient], with Photon
 * as the first pass on submit and Nominatim as fallback when Photon returns too few hits.
 */
class DualGeocodingClient(
    private val photon: PhotonGeocodingClient,
    private val nominatim: NominatimGeocodingClient,
) : GeocodingClient {

    override suspend fun geocode(
        query: String,
        limit: Int,
        biasLatitude: Double?,
        biasLongitude: Double?,
    ): List<GeocodedPlace> = searchSubmitted(query, limit, biasLatitude, biasLongitude)

    override suspend fun autocomplete(
        query: String,
        limit: Int,
        biasLatitude: Double?,
        biasLongitude: Double?,
    ): List<GeocodedPlace> = photon.geocode(
        query = query,
        limit = limit,
        biasLatitude = biasLatitude,
        biasLongitude = biasLongitude,
    )

    override suspend fun searchSubmitted(
        query: String,
        limit: Int,
        biasLatitude: Double?,
        biasLongitude: Double?,
    ): List<GeocodedPlace> {
        val fromPhoton = try {
            photon.geocode(query, limit, biasLatitude, biasLongitude)
        } catch (_: Exception) {
            emptyList()
        }
        if (fromPhoton.size >= limit) return fromPhoton.take(limit)

        val fromNominatim = try {
            nominatim.geocode(query, limit, biasLatitude, biasLongitude)
        } catch (_: Exception) {
            emptyList()
        }
        if (fromNominatim.isEmpty()) return fromPhoton.take(limit)
        return (fromPhoton + fromNominatim)
            .distinctBy { "${it.latitude},${it.longitude},${it.label}" }
            .take(limit)
    }
}
