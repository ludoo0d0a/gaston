package fr.geoking.gaston.poi

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.FuelCard
import fr.geoking.gaston.effectiveProviders
import fr.geoking.gaston.isOtherModeActive
import fr.geoking.gaston.wantsElectricProviders

/**
 * Categories served by dedicated network feeds (not Overpass OSM amenity tags).
 * Overpass must not be pulled solely for these — radar uses Lufop/LU (+ R2 tiles),
 * weather uses Open-Meteo, traffic uses TrafficProviderFactory.
 */
val DEDICATED_LAYER_CATEGORIES: Set<PoiCategory> = setOf(
    PoiCategory.Radar,
    PoiCategory.Weather,
    PoiCategory.Traffic,
)

/** Energy station categories (fuel / IRVE / swap). */
val STATION_POI_CATEGORIES: Set<PoiCategory> = setOf(
    PoiCategory.Gas,
    PoiCategory.Irve,
    PoiCategory.BatterySwap,
)

/**
 * Decision result for one map/search request: which categories and providers to hit.
 *
 * Built only from settings (mode, amenities, energy, feature flags, country list) —
 * callers must not widen the plan with hardcoded Gas/Irve when Other/radar mode is active.
 */
data class PoiFetchPlan(
    val categories: Set<PoiCategory>,
    val providers: Set<PoiProviderType>,
) {
    val wantsStations: Boolean
        get() = categories.any { it in STATION_POI_CATEGORIES }

    val wantsEvAvailability: Boolean
        get() = PoiCategory.Irve in categories || PoiCategory.BatterySwap in categories

    val wantsRadar: Boolean
        get() = PoiCategory.Radar in categories

    val wantsWeather: Boolean
        get() = PoiCategory.Weather in categories
}

/**
 * Categories each provider should fetch for this plan (intersection with supported).
 * Empty map values are omitted — no network call for that provider.
 */
fun PoiFetchPlan.categoriesByProvider(
    supportedCategories: (PoiProviderType) -> Set<PoiCategory>,
): Map<PoiProviderType, Set<PoiCategory>> =
    providers.mapNotNull { type ->
        val cats = categories.intersect(supportedCategories(type))
        if (cats.isEmpty()) null else type to cats
    }.toMap()

/**
 * Single entry point: which categories + providers to call for the current settings.
 *
 * @param countryCodes ISO codes for Auto provider selection (ignored in Manual / Other).
 * @param extraCategories optional request hints (e.g. forced weather). Ignored in Other mode
 *   for station categories so dashboard/map callers cannot leak Gas/Irve into radar/parking.
 * @param selectedProvidersOverride when non-null, used instead of [AppSettings.effectiveProviders]
 *   (tests / bulk-file policy already applied by caller).
 */
fun AppSettings.resolvePoiFetchPlan(
    countryCodes: List<String> = emptyList(),
    extraCategories: Set<PoiCategory> = emptySet(),
    selectedProvidersOverride: Set<PoiProviderType>? = null,
): PoiFetchPlan {
    val categories = resolveCategoriesToFetch(this, extraCategories)
    val baseProviders = selectedProvidersOverride ?: effectiveProviders(countryCodes)
    val withLayers = injectDedicatedLayerProviders(baseProviders, categories)
    val providers = filterProvidersForCategories(withLayers, categories)
        .let { filtered ->
            // Routex card still needs its feed when the vehicle filter is on for stations.
            if (
                !isOtherModeActive() &&
                wantsStations(categories) &&
                useVehicleFilter &&
                fuelCard == FuelCard.Routex
            ) {
                filtered + setOf(PoiProviderType.Routex, PoiProviderType.Overpass)
            } else {
                filtered
            }
        }
    return PoiFetchPlan(categories = categories, providers = providers)
}

private fun wantsStations(categories: Set<PoiCategory>): Boolean =
    categories.any { it in STATION_POI_CATEGORIES }

/**
 * Adds radar / weather feeds when those amenities are requested, without pulling station APIs.
 */
fun injectDedicatedLayerProviders(
    providers: Set<PoiProviderType>,
    categories: Set<PoiCategory>,
): Set<PoiProviderType> {
    var result = providers
    if (FeatureFlag.RADAR && PoiCategory.Radar in categories) {
        // Active map radar feeds only. FranceRadars stays opt-in via Sources.
        result = result + setOf(
            PoiProviderType.LufopOpenSpeedCam,
            PoiProviderType.LuxembourgRadars,
        )
    }
    if (FeatureFlag.METEO && PoiCategory.Weather in categories) {
        result = result + PoiProviderType.OpenMeteoWeather
    }
    return result
}

/**
 * Keeps only providers that can serve at least one requested category.
 *
 * Rules:
 * - Radar → dedicated radar feeds only (never Overpass solely for Radar).
 * - Weather → Open-Meteo only.
 * - Traffic → excluded here (TrafficProviderFactory).
 * - OSM amenities → Overpass.
 * - Gas / Irve / Swap → fuel / electric / swap providers (incl. Overpass when selected).
 */
fun filterProvidersForCategories(
    providers: Set<PoiProviderType>,
    categories: Set<PoiCategory>,
): Set<PoiProviderType> {
    if (categories.isEmpty()) return emptySet()

    val needFuel = PoiCategory.Gas in categories
    val needElectric = PoiCategory.Irve in categories || PoiCategory.BatterySwap in categories
    val needRadar = PoiCategory.Radar in categories
    val needWeather = PoiCategory.Weather in categories
    val needOsmAmenity = categories.any { it !in STATION_POI_CATEGORIES && it !in DEDICATED_LAYER_CATEGORIES }

    return providers.filter { type ->
        when {
            type.providesTraffic -> false // traffic overlays are not station PoiProviders
            type.providesRadar -> needRadar && FeatureFlag.RADAR
            type == PoiProviderType.OpenMeteoWeather -> needWeather && FeatureFlag.METEO
            type == PoiProviderType.Overpass ->
                needOsmAmenity || needFuel || needElectric
            type.providesFuel && needFuel -> true
            (type.providesElectric || type.providesSwap) && needElectric -> true
            else -> false
        }
    }.toSet()
}

/** True when EV connector availability clients should run for the current map mode. */
fun AppSettings.wantsEvAvailabilityFetch(): Boolean =
    !isOtherModeActive() && wantsElectricProviders()
