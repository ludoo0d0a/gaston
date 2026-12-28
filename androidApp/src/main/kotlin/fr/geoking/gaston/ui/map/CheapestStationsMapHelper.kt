package fr.geoking.gaston.ui.map

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.effectiveFuelBrandFilterIds
import fr.geoking.gaston.effectiveMapEnergyFilterIds
import fr.geoking.gaston.poi.CheapestEnergyScope
import fr.geoking.gaston.poi.CheapestFilterContext
import fr.geoking.gaston.poi.CheapestStationsFilter
import fr.geoking.gaston.poi.CheapestStationsMode
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.ui.components.SearchMode

/** Maps phone [SearchMode] to cheapest FAB energy scope. */
fun SearchMode.toCheapestEnergyScope(): CheapestEnergyScope = when (this) {
    SearchMode.Fuel -> CheapestEnergyScope.Fuel
    SearchMode.EV -> CheapestEnergyScope.Electric
    SearchMode.MyVehicle -> CheapestEnergyScope.Fuel
    SearchMode.Other -> CheapestEnergyScope.Other
}

/**
 * True when the cheapest FAB should be shown for this search mode / POI set.
 * Other / radar stays clean (never shown).
 */
fun shouldShowCheapestFab(
    searchMode: SearchMode,
    mode: CheapestStationsMode,
    basePois: List<Poi>,
): Boolean = when (searchMode) {
    SearchMode.Other -> false
    SearchMode.Fuel, SearchMode.MyVehicle ->
        mode.isActive || basePois.any { !it.fuelPrices.isNullOrEmpty() }
    SearchMode.EV ->
        mode.isActive || basePois.any {
            it.isElectric && (it.powerKw != null || it.irveDetails?.availableConnectors != null)
        }
}

/**
 * Applies the active cheapest mode to viewport POIs — single source for map + bottom sheet.
 */
fun applyCheapestModeForMap(
    basePois: List<Poi>,
    mode: CheapestStationsMode,
    searchMode: SearchMode,
    settings: AppSettings,
    isLuxembourg: Boolean,
    fromLat: Double?,
    fromLon: Double?,
    headingDegrees: Float?,
): List<Poi> {
    val scope = searchMode.toCheapestEnergyScope()
    if (!mode.isActive || !mode.isCompatibleWith(scope)) return basePois
    val fuelIds = settings.effectiveMapEnergyFilterIds() - "electric"
    val brands = settings.mapBrands.ifEmpty { settings.effectiveFuelBrandFilterIds() }
    val consumption = settings.gasConsumptionLper100km?.toDouble()
        ?: CheapestStationsMode.DEFAULT_CONSUMPTION_L_PER_100KM
    return CheapestStationsFilter.apply(
        pois = basePois,
        ctx = CheapestFilterContext(
            mode = mode,
            selectedFuelIds = fuelIds,
            isLuxembourg = isLuxembourg,
            fromLat = fromLat,
            fromLon = fromLon,
            headingDegrees = headingDegrees,
            consumptionLper100km = consumption,
            preferredBrandIds = brands,
        ),
    )
}

/** Resets [mode] when leaving a compatible energy scope (radar isolation). */
fun coerceCheapestModeForScope(
    mode: CheapestStationsMode,
    scope: CheapestEnergyScope,
): CheapestStationsMode =
    if (mode.isCompatibleWith(scope)) mode else CheapestStationsMode.OFF
