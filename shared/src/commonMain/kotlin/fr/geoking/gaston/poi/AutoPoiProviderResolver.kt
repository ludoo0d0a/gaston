package fr.geoking.gaston.poi

import fr.geoking.gaston.FeatureFlag

/**
 * Auto-mode provider selection for multiple countries.
 *
 * Goal: pick a sensible default provider set for all detected countries (e.g. cross-border)
 * while keeping the user's manual selection as a fallback when no countries are supported.
 */
fun autoProvidersForCountries(
    countryCodes: List<String>,
    wantFuel: Boolean,
    wantElectric: Boolean,
    fallbackManual: Set<PoiProviderType>
): Set<PoiProviderType> {
    if (countryCodes.isEmpty()) return fallbackManual

    val resolved = mutableSetOf<PoiProviderType>()

    countryCodes.forEach { countryCode ->
        val iso = countryCode.trim().uppercase()

        val fuelProvider = if (wantFuel) {
            when (iso) {
                "FR" -> {
                    if (FeatureFlag.CLOUDFLARE_FUEL_FR_API) {
                        PoiProviderType.CloudflareFuelFr
                    } else {
                        resolved.add(PoiProviderType.GasApi)
                        PoiProviderType.Etalab
                    }
                }
                "GB", "UK" -> PoiProviderType.UkCma
                "IT" -> PoiProviderType.ItalyMimit
                "SI" -> PoiProviderType.SloveniaGorivaSi
                "NO" -> PoiProviderType.NorwayDrivstoffAppen
                "SE" -> PoiProviderType.SwedenDrivstoffAppen
                "PT" -> PoiProviderType.PortugalDgeg
                "NL" -> PoiProviderType.NetherlandsAnwb
                "DK" -> PoiProviderType.DenmarkFuelpricesDk
                "HR" -> PoiProviderType.CroatiaMzoe
                "FI" -> PoiProviderType.FinlandPolttoaine
                "GR" -> PoiProviderType.GreeceFuelGr
                "IE" -> PoiProviderType.IrelandPickAPump
                "MD" -> PoiProviderType.MoldovaAnre
                "RO" -> PoiProviderType.RomaniaPeco
                "RS" -> PoiProviderType.SerbiaNis
                "MX" -> PoiProviderType.MexicoCre
                "AR" -> PoiProviderType.ArgentinaEnergia
                "ES" -> PoiProviderType.SpainMinetur
                "DE" -> PoiProviderType.GermanyTankerkoenig
                "AT" -> PoiProviderType.AustriaEControl
                "BE" -> PoiProviderType.BelgiumOfficial
                "CH" -> PoiProviderType.SwitzerlandComparis
                "AU" -> PoiProviderType.AustraliaPetrolSpy
                "US" -> PoiProviderType.UsaEia
                "LU" -> {
                    resolved.add(PoiProviderType.NetherlandsAnwb)
                    PoiProviderType.OpenVanCamp
                }
                else -> null
            }
        } else null

        val electricProvider = if (wantElectric) {
            when (iso) {
                "FR" -> {
                    if (FeatureFlag.IRVE_FR_CLOUDFLARE_TILES) {
                        resolved.addAll(franceElectricProvidersForCloudflareTiles())
                        null
                    } else {
                        resolved.addAll(franceElectricProvidersDirect() - PoiProviderType.DataGouvElec)
                        PoiProviderType.DataGouvElec
                    }
                }
                "LU" -> {
                    resolved.add(PoiProviderType.OpenChargeMap)
                    resolved.add(PoiProviderType.EcoMovement)
                    PoiProviderType.Chargy
                }
                "GB", "UK" -> {
                    resolved.add(PoiProviderType.OpenChargeMap)
                    resolved.add(PoiProviderType.Fastned)
                    resolved.add(PoiProviderType.EcoMovement)
                    PoiProviderType.CharGyUk
                }
                else -> {
                    // Eco-Movement carries live EVSE status for DE, NL, AT, … when key is set.
                    if (iso in setOf("IT", "ES", "PT")) {
                        resolved.add(PoiProviderType.Atlante)
                    }
                    resolved.add(PoiProviderType.Freshmile)
                    resolved.add(PoiProviderType.EcoMovement)
                    PoiProviderType.OpenChargeMap
                }
            }
        } else null

        if (fuelProvider != null) resolved.add(fuelProvider)
        if (electricProvider != null) resolved.add(electricProvider)

        // Sensible cross-border fallback for fuel when we don't have a dedicated provider.
        if (wantFuel && fuelProvider == null) resolved.add(PoiProviderType.Fuelo)
    }

    // If we failed to resolve anything (shouldn't happen), fall back to manual selection.
    return resolved.ifEmpty { fallbackManual }
        .applyIrveFrCloudflareTilesFlag(countryCodes = countryCodes)
}
