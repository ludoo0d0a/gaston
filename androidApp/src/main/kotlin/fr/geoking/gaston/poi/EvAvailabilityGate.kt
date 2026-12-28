package fr.geoking.gaston.poi

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.api.belib.BorneAvailabilityProvider
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory

/**
 * Returns an EV availability client only when the current mode actually shows chargers.
 * Radar / weather / parking Other modes must not trigger Belib / QualiCharge / … network calls.
 */
fun BorneAvailabilityProviderFactory.getProviderIfStationsWanted(
    settings: AppSettings,
    latitude: Double,
    longitude: Double,
): BorneAvailabilityProvider? {
    if (!settings.wantsEvAvailabilityFetch()) return null
    return getProvider(latitude, longitude)
}
