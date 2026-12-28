package fr.geoking.gaston.poi

import fr.geoking.gaston.FeatureFlag

/**
 * France-local static IRVE feeds replaced by Cloudflare R2 tiles when
 * [FeatureFlag.IRVE_FR_CLOUDFLARE_TILES] is ON.
 *
 * [PoiProviderType.OpenChargeMap] is also suppressed in France-only scope
 * (it remains for LU/GB/… when those countries are in the same selection).
 *
 * Live availability overlays (QualiCharge dynamique via BorneAvailability) stay
 * independent of this set — they are not station-list providers in this policy.
 */
val FR_LOCAL_IRVE_PROVIDERS: Set<PoiProviderType> = setOf(
    PoiProviderType.DataGouvElec,
    PoiProviderType.QualiCharge,
    PoiProviderType.Gireve,
)

/** @deprecated Use [FR_LOCAL_IRVE_PROVIDERS]; kept for test/docs clarity. */
val FR_STATIC_IRVE_PROVIDERS: Set<PoiProviderType> =
    FR_LOCAL_IRVE_PROVIDERS + PoiProviderType.OpenChargeMap

/**
 * Rewrites the selected provider set for the IRVE FR Cloudflare tiles flag.
 *
 * - Flag OFF (default): strip [PoiProviderType.IrveFrCloudflareTiles] so zero CF IRVE calls.
 * - Flag ON + France in scope: replace [FR_LOCAL_IRVE_PROVIDERS] with
 *   [PoiProviderType.IrveFrCloudflareTiles]; drop OpenChargeMap when scope is France-only.
 *   Atlante / Freshmile / EcoMovement stay.
 * - Flag ON + France out of scope: strip CF tiles provider (no leak into other countries).
 *
 * @param countryCodes ISO codes currently in scope (empty = treat as FR-capable / manual).
 */
fun Set<PoiProviderType>.applyIrveFrCloudflareTilesFlag(
    enabled: Boolean = FeatureFlag.IRVE_FR_CLOUDFLARE_TILES,
    countryCodes: List<String> = emptyList(),
): Set<PoiProviderType> {
    if (!enabled) {
        return filterNot { it == PoiProviderType.IrveFrCloudflareTiles }.toSet()
    }
    val normalized = countryCodes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }
    val franceInScope = normalized.isEmpty() || "FR" in normalized
    if (!franceInScope) {
        return filterNot { it == PoiProviderType.IrveFrCloudflareTiles }.toSet()
    }
    val touchesFrIrve =
        any { it in FR_LOCAL_IRVE_PROVIDERS } ||
            contains(PoiProviderType.IrveFrCloudflareTiles) ||
            contains(PoiProviderType.OpenChargeMap) ||
            any { it.providesElectric }
    if (!touchesFrIrve) return this

    var next = (this - FR_LOCAL_IRVE_PROVIDERS) + PoiProviderType.IrveFrCloudflareTiles
    val franceOnly = normalized.isEmpty() || normalized.all { it == "FR" }
    if (franceOnly) {
        next = next - PoiProviderType.OpenChargeMap
    }
    return next
}

/** Auto-mode FR electric set when the Cloudflare tiles flag is ON. */
fun franceElectricProvidersForCloudflareTiles(): Set<PoiProviderType> = setOf(
    PoiProviderType.IrveFrCloudflareTiles,
    PoiProviderType.Atlante,
    PoiProviderType.Freshmile,
    PoiProviderType.EcoMovement,
)

/** Auto-mode FR electric set when the Cloudflare tiles flag is OFF (direct providers). */
fun franceElectricProvidersDirect(): Set<PoiProviderType> = setOf(
    PoiProviderType.QualiCharge,
    PoiProviderType.Atlante,
    PoiProviderType.Freshmile,
    PoiProviderType.OpenChargeMap,
    PoiProviderType.EcoMovement,
    PoiProviderType.DataGouvElec,
)
