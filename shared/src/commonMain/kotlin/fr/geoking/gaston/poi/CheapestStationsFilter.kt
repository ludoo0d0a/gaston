package fr.geoking.gaston.poi

import fr.geoking.gaston.shared.datetime.DateTimeUtils
import fr.geoking.gaston.shared.location.approxDistanceKm
import fr.geoking.gaston.shared.location.estimateDrivingMinutes
import fr.geoking.gaston.shared.location.estimateRoadKm
import fr.geoking.gaston.shared.location.isWithinForwardCone
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Immutable inputs for [CheapestStationsFilter.apply].
 * Build once per filter pass from GPS / map center / settings — keep map screens dumb.
 */
data class CheapestFilterContext(
    val mode: CheapestStationsMode,
    val selectedFuelIds: Set<String>,
    val isLuxembourg: Boolean = false,
    val fromLat: Double? = null,
    val fromLon: Double? = null,
    /** Device heading in degrees; null when unknown (ahead-on-route falls back). */
    val headingDegrees: Float? = null,
    val consumptionLper100km: Double = CheapestStationsMode.DEFAULT_CONSUMPTION_L_PER_100KM,
    val fillLiters: Double = CheapestStationsMode.DEFAULT_FILL_LITERS,
    /** Preferred brand lookup keys (lowercase / normalized); empty → MY_BRANDS yields empty. */
    val preferredBrandIds: Set<String> = emptySet(),
    val now: Instant = Clock.System.now(),
)

/**
 * Single entry point for phone cheapest-FAB filtering / ranking.
 * Used by Google Maps, MapLibre, and the bottom sheet from the same [filteredPois] list.
 *
 * Designed for viewport-sized inputs (after [MapVisiblePoiSync] cull) — one pass + sort.
 */
object CheapestStationsFilter {

    fun apply(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        if (!ctx.mode.isActive || pois.isEmpty()) return pois
        return when (ctx.mode) {
            CheapestStationsMode.OFF -> pois
            CheapestStationsMode.TOP_6,
            CheapestStationsMode.TOP_15,
            CheapestStationsMode.TOP_10_UNDER_10_MIN,
            CheapestStationsMode.TOP_10_UNDER_5_MIN ->
                MapPoiFilter.filterCheapest(
                    pois = pois,
                    selectedFuelIds = ctx.selectedFuelIds,
                    isLuxembourg = ctx.isLuxembourg,
                    fromLat = ctx.fromLat,
                    fromLon = ctx.fromLon,
                    limit = ctx.mode.stationLimit ?: MapPoiFilter.CHEAPEST_COUNT,
                    maxDriveMinutes = ctx.mode.maxDriveMinutes,
                )
            CheapestStationsMode.BEST_REAL_COST -> rankBestRealCost(pois, ctx)
            CheapestStationsMode.AHEAD_ON_ROUTE -> filterAheadOnRoute(pois, ctx)
            CheapestStationsMode.OPEN_24H -> filterOpen24h(pois, ctx)
            CheapestStationsMode.OFF_HIGHWAY -> filterOffHighway(pois, ctx)
            CheapestStationsMode.FRESH_IN_STOCK -> filterFreshInStock(pois, ctx)
            CheapestStationsMode.EV_FAST_AVAILABLE -> filterEvFastAvailable(pois, ctx)
            CheapestStationsMode.MY_BRANDS -> filterMyBrands(pois, ctx)
        }
    }

    // —— Plus smart filters ——

    /** Total ≈ fill-up (€) + round-trip drive fuel at station price. */
    internal fun rankBestRealCost(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        val lat = ctx.fromLat
        val lon = ctx.fromLon
        val cons = ctx.consumptionLper100km.coerceAtLeast(0.1)
        val fill = ctx.fillLiters.coerceAtLeast(1.0)
        val scored = ArrayList<Pair<Poi, Double>>(pois.size)
        for (poi in pois) {
            val price = minFuelPrice(poi, ctx.selectedFuelIds) ?: continue
            val roadKm = if (lat != null && lon != null) {
                estimateRoadKm(lat, lon, poi.latitude, poi.longitude)
            } else {
                0.0
            }
            val tripLiters = (roadKm * 2.0) * (cons / 100.0)
            val total = fill * price + tripLiters * price
            scored.add(poi to total)
        }
        scored.sortBy { it.second }
        return scored.take(CheapestStationsMode.DEFAULT_SMART_LIMIT).map { it.first }
    }

    internal fun filterAheadOnRoute(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        val lat = ctx.fromLat
        val lon = ctx.fromLon
        val heading = ctx.headingDegrees?.toDouble()
        val candidates = if (lat != null && lon != null && heading != null) {
            pois.filter { poi ->
                minFuelPrice(poi, ctx.selectedFuelIds) != null &&
                    isWithinForwardCone(
                        fromLat = lat,
                        fromLon = lon,
                        headingDegrees = heading,
                        toLat = poi.latitude,
                        toLon = poi.longitude,
                        halfAngleDeg = CheapestStationsMode.FORWARD_CONE_HALF_ANGLE_DEG,
                    )
            }
        } else {
            // No heading: fall back to cheapest nearby (same as top-N with location).
            pois
        }
        return MapPoiFilter.filterCheapest(
            pois = candidates,
            selectedFuelIds = ctx.selectedFuelIds,
            isLuxembourg = ctx.isLuxembourg,
            fromLat = lat,
            fromLon = lon,
            limit = CheapestStationsMode.DEFAULT_SMART_LIMIT,
        )
    }

    internal fun filterOpen24h(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        val open = pois.filter { isOpen24h(it) && minFuelPrice(it, ctx.selectedFuelIds) != null }
        return MapPoiFilter.filterCheapest(
            pois = open,
            selectedFuelIds = ctx.selectedFuelIds,
            isLuxembourg = ctx.isLuxembourg,
            fromLat = ctx.fromLat,
            fromLon = ctx.fromLon,
            limit = CheapestStationsMode.DEFAULT_SMART_LIMIT,
        )
    }

    internal fun filterOffHighway(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        val off = pois.filter { !isHighwayStation(it) && minFuelPrice(it, ctx.selectedFuelIds) != null }
        return MapPoiFilter.filterCheapest(
            pois = off,
            selectedFuelIds = ctx.selectedFuelIds,
            isLuxembourg = ctx.isLuxembourg,
            fromLat = ctx.fromLat,
            fromLon = ctx.fromLon,
            limit = CheapestStationsMode.DEFAULT_SMART_LIMIT,
        )
    }

    internal fun filterFreshInStock(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        val fresh = pois.filter { isFreshInStock(it, ctx.selectedFuelIds, ctx.now) }
        return MapPoiFilter.filterCheapest(
            pois = fresh,
            selectedFuelIds = ctx.selectedFuelIds,
            isLuxembourg = ctx.isLuxembourg,
            fromLat = ctx.fromLat,
            fromLon = ctx.fromLon,
            limit = CheapestStationsMode.DEFAULT_SMART_LIMIT,
        )
    }

    internal fun filterEvFastAvailable(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        val lat = ctx.fromLat
        val lon = ctx.fromLon
        val scored = ArrayList<Pair<Poi, Double>>(pois.size.coerceAtMost(64))
        for (poi in pois) {
            if (!poi.isElectric) continue
            val power = poi.powerKw ?: continue
            if (power < CheapestStationsMode.EV_MIN_POWER_KW) continue
            val available = poi.irveDetails?.availableConnectors ?: continue
            if (available < CheapestStationsMode.EV_MIN_AVAILABLE_CONNECTORS) continue
            val dist = if (lat != null && lon != null) {
                approxDistanceKm(lat, lon, poi.latitude, poi.longitude)
            } else {
                0.0
            }
            scored.add(poi to dist)
        }
        scored.sortBy { it.second }
        return scored.take(CheapestStationsMode.DEFAULT_SMART_LIMIT).map { it.first }
    }

    internal fun filterMyBrands(pois: List<Poi>, ctx: CheapestFilterContext): List<Poi> {
        if (ctx.preferredBrandIds.isEmpty()) return emptyList()
        val brands = ctx.preferredBrandIds.map { BrandRegistry.normalizeLookupKey(it) }.toSet()
        val matched = pois.filter { poi ->
            minFuelPrice(poi, ctx.selectedFuelIds) != null && brandMatches(poi, brands)
        }
        return MapPoiFilter.filterCheapest(
            pois = matched,
            selectedFuelIds = ctx.selectedFuelIds,
            isLuxembourg = ctx.isLuxembourg,
            fromLat = ctx.fromLat,
            fromLon = ctx.fromLon,
            limit = CheapestStationsMode.DEFAULT_SMART_LIMIT,
        )
    }

    // —— Predicates (shared / tested) ——

    fun minFuelPrice(poi: Poi, selectedFuelIds: Set<String>): Double? =
        poi.fuelPrices
            ?.asSequence()
            ?.filter {
                !it.outOfStock &&
                    it.price > 0.0 &&
                    MapPoiFilter.fuelNameToId(it.fuelName) in selectedFuelIds
            }
            ?.minOfOrNull { it.price }

    fun isOpen24h(poi: Poi): Boolean {
        val a = poi.amenities ?: return false
        if (a.open24h == true || a.manned24h == true || a.mannedAutomat24h == true) return true
        if (a.automat == true && a.open24h != false) {
            // Automated pump often usable off-hours; only count when explicitly 24h-ish above,
            // so don't treat bare automat as 24h.
        }
        return a.openingHoursFuel.any { line ->
            val n = line.lowercase()
            n.contains("24/7") || n.contains("24h") || n.contains("24 h")
        }
    }

    fun isHighwayStation(poi: Poi): Boolean =
        poi.isOnHighway || poi.amenities?.motorwayIndicator == true

    fun isFreshInStock(poi: Poi, selectedFuelIds: Set<String>, now: Instant): Boolean {
        val prices = poi.fuelPrices ?: return false
        var matched = false
        for (fp in prices) {
            val id = MapPoiFilter.fuelNameToId(fp.fuelName) ?: continue
            if (id !in selectedFuelIds) continue
            if (fp.outOfStock || fp.price <= 0.0) return false
            matched = true
            val updated = fp.updatedAt
            if (updated.isNullOrBlank()) return false
            if (isOlderThanHours(updated, CheapestStationsMode.FRESH_PRICE_MAX_HOURS, now)) return false
        }
        return matched
    }

    fun brandMatches(poi: Poi, normalizedBrandIds: Set<String>): Boolean {
        if (normalizedBrandIds.isEmpty()) return false
        val brand = poi.brand
        val name = poi.name
        val resolved = BrandRegistry.findBrand(name, brand)?.let { BrandRegistry.normalizeLookupKey(it) }
        val raw = brand?.let { BrandRegistry.normalizeLookupKey(it) }
        return normalizedBrandIds.any { id ->
            resolved == id ||
                raw == id ||
                (raw != null && (raw.contains(id) || id.contains(raw))) ||
                (resolved != null && (resolved.contains(id) || id.contains(resolved)))
        }
    }

    private fun isOlderThanHours(dateStr: String, hours: Int, now: Instant): Boolean {
        val instant = DateTimeUtils.parseFlexible(dateStr) ?: return true
        return (now - instant).inWholeHours > hours
    }

    /** Estimated total real cost for tests / UI (fill + round-trip). */
    fun estimateRealTotalCost(
        pricePerLiter: Double,
        roadKmOneWay: Double,
        consumptionLper100km: Double = CheapestStationsMode.DEFAULT_CONSUMPTION_L_PER_100KM,
        fillLiters: Double = CheapestStationsMode.DEFAULT_FILL_LITERS,
    ): Double {
        val tripLiters = (roadKmOneWay * 2.0) * (consumptionLper100km / 100.0)
        return fillLiters * pricePerLiter + tripLiters * pricePerLiter
    }
}
