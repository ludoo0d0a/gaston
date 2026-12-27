package fr.geoking.gaston.api.geocoding

import kotlinx.serialization.Serializable

@Serializable
data class GeocodedPlace(
    val label: String,
    val latitude: Double,
    val longitude: Double
)

interface GeocodingClient {
    /**
     * Forward geocoding / place search (default = submitted search semantics).
     *
     * @param biasLatitude when set with [biasLongitude], providers that support it rank or constrain
     *        results near this point (typically the user’s current location).
     */
    suspend fun geocode(
        query: String,
        limit: Int = 1,
        biasLatitude: Double? = null,
        biasLongitude: Double? = null
    ): List<GeocodedPlace>

    /**
     * Live typing / autocomplete suggestions. Implementations that must not hit Nominatim
     * during typing (usage policy) override this — e.g. [DualGeocodingClient] → Photon.
     */
    suspend fun autocomplete(
        query: String,
        limit: Int = 5,
        biasLatitude: Double? = null,
        biasLongitude: Double? = null,
    ): List<GeocodedPlace> = geocode(query, limit, biasLatitude, biasLongitude)

    /**
     * Explicit submit / final place resolution (Enter, route calculate, etc.).
     * May use Nominatim with throttling; [DualGeocodingClient] falls back here when Photon
     * returns too few results.
     */
    suspend fun searchSubmitted(
        query: String,
        limit: Int = 1,
        biasLatitude: Double? = null,
        biasLongitude: Double? = null,
    ): List<GeocodedPlace> = geocode(query, limit, biasLatitude, biasLongitude)
}

