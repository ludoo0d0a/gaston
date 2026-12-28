package fr.geoking.gaston.poi

import fr.geoking.gaston.api.routex.PoiAmenities
import kotlin.time.Instant
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deduplicates POIs that represent the same physical place coming from different sources.
 *
 * Match rule: close enough (distance) OR (fairly close AND similar enough name).
 * When merging, combines the underlying data (fuel prices, details, connector types, etc.)
 * into a single [Poi].
 */
object PoiMerger {
    // Distance threshold for unconditional merge.
    private const val MERGE_DISTANCE_METERS = 50.0
    // Distance threshold for merge with name matching.
    private const val MERGE_DISTANCE_WITH_NAME_METERS = 300.0
    // Distance threshold for merge with same brand.
    private const val MERGE_DISTANCE_WITH_BRAND_METERS = 300.0
    /**
     * FR Auto mode loads Etalab + GasAPI for the same PDV (different ids).
     * Typical geom drift between the two feeds.
     */
    private const val MERGE_DISTANCE_DUAL_FEED_METERS = 250.0
    /**
     * Coarse DataGouv geom vs accurate GasAPI for the same address (e.g. Semécourt ~500 m).
     * Only used when [isFrDualFuelFeedPair] and [sameFuelSiteAddress] both hold.
     */
    private const val MERGE_DISTANCE_DUAL_FEED_ADDRESS_METERS = 800.0
    /**
     * Max distance to inherit brand from a nearby supermarket pump island.
     * Kept tight so a Lidl in the same Zone commerciale (~170 m) cannot stamp
     * Super U Talange when GasAPI is down; adjacent hypermarket pumps (~20 m)
     * still match.
     */
    const val SUPERMARKET_BRAND_ENRICH_METERS = 100.0
    private const val NAME_TOKEN_MIN_LENGTH = 2
    private const val NAME_SIMILARITY_MIN = 0.8

    /**
     * Full pairwise rematch — use after loading stale Room rows or bumping [PoiMergeVersion].
     */
    fun rematchPois(pois: List<Poi>): List<Poi> = mergePois(enrichKnownBrands(pois))

    fun mergePois(pois: List<Poi>): List<Poi> {
        if (pois.isEmpty()) return emptyList()
        // Deterministic iteration order helps keep IDs stable across merges.
        val ordered = pois.sortedBy { it.id }
        val merged = ordered.toMutableList()
        var i = 0
        while (i < merged.size) {
            val current = merged[i]
            var j = i + 1
            while (j < merged.size) {
                val other = merged[j]
                if (isSamePoi(current, other)) {
                    merged[i] = mergeTwo(current, other)
                    merged.removeAt(j)
                    // Don't increment j; list shrank.
                    continue
                }
                j++
            }
            i++
        }
        return merged
    }

    /**
     * Incremental merge: keeps the existing list elements stable and merges incoming elements
     * into the closest matches.
     */
    fun mergeInto(existing: List<Poi>, incoming: List<Poi>): List<Poi> {
        if (incoming.isEmpty()) return existing
        if (existing.isEmpty()) return mergePois(incoming)

        val merged = existing.toMutableList()
        for (poi in incoming) {
            val matchIndex = merged.indexOfFirst { candidate -> isSamePoi(candidate, poi) }
            if (matchIndex >= 0) {
                merged[matchIndex] = mergeTwo(merged[matchIndex], poi)
            } else {
                merged.add(poi)
            }
        }
        return merged
    }

    /**
     * Incremental merge into a map: uses the station ID for fast lookup and falls back to
     * proximity matching.
     */
    fun mergeInto(existing: MutableMap<String, Poi>, incoming: List<Poi>) {
        for (poi in incoming) {
            val match = existing[poi.id] ?: existing.values.find { isSamePoi(it, poi) }
            if (match != null) {
                existing[match.id] = mergeTwo(match, poi)
            } else {
                existing[poi.id] = poi
            }
        }
    }

    private fun isSamePoi(a: Poi, b: Poi): Boolean {
        if (a.id == b.id) return true

        // Radar / traffic / weather are exclusive map layers — never collapse them into
        // a fuel/EV pin (or each other). Within 50 m that used to produce Gas markers with
        // Radar in extraCategories, which then leaked through radar-only StationMapFilters.
        if (!categoriesCompatibleForMerge(a, b)) return false

        if (!a.refId.isNullOrBlank() && !b.refId.isNullOrBlank() && a.refId == b.refId) {
            return true
        }

        val dualFeed = isFrDualFuelFeedPair(a, b)
        val dualFeedMax = if (dualFeed && sameFuelSiteAddress(a, b)) {
            MERGE_DISTANCE_DUAL_FEED_ADDRESS_METERS
        } else if (dualFeed) {
            MERGE_DISTANCE_DUAL_FEED_METERS
        } else {
            0.0
        }

        // Fast reject on approximate deltas before doing haversine.
        val maxDist = maxOf(
            MERGE_DISTANCE_WITH_NAME_METERS,
            MERGE_DISTANCE_WITH_BRAND_METERS,
            dualFeedMax,
        )
        val latDeltaMeters = abs(a.latitude - b.latitude) * 111_000.0
        if (latDeltaMeters > maxDist * 1.2) return false

        val lonDeltaMeters =
            abs(a.longitude - b.longitude) * 111_000.0 * cos(((a.latitude + b.latitude) / 2.0) * PI / 180.0)
        if (lonDeltaMeters > maxDist * 1.2) return false

        val distMeters = haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)

        // 1. Unconditional merge if extremely close (within 50m)
        if (distMeters <= MERGE_DISTANCE_METERS) return true

        // 1b. FR Etalab + GasAPI same PDV (different ids): geom drift or coarse DataGouv.
        if (dualFeed && !brandsConflict(a, b)) {
            if (distMeters <= MERGE_DISTANCE_DUAL_FEED_METERS) return true
            if (distMeters <= MERGE_DISTANCE_DUAL_FEED_ADDRESS_METERS && sameFuelSiteAddress(a, b)) {
                return true
            }
        }

        if (distMeters > MERGE_DISTANCE_WITH_NAME_METERS &&
            distMeters > MERGE_DISTANCE_WITH_BRAND_METERS
        ) {
            return false
        }

        // 2. Merge if fairly close (within 300m) AND same brand.
        // Skip for EV charging: national networks (e.g. Chargy) often place distinct hubs
        // within 300m; brand-merge would overwrite connector availability with a neighbor.
        if (distMeters <= MERGE_DISTANCE_WITH_BRAND_METERS &&
            !(a.isChargingStation && b.isChargingStation)
        ) {
            val brandA = BrandRegistry.findBrand(a.name, a.brand)
            val brandB = BrandRegistry.findBrand(b.name, b.brand)
            if (brandA != null && brandA == brandB) return true
        }

        // 3. Complementary gas pair: one has prices, the other has a brand/specific name
        //    OR both have prices but exactly one resolves to a known brand (Etalab sans marque
        //    + GasAPI Lidl both shipping prices).
        if (distMeters <= MERGE_DISTANCE_WITH_NAME_METERS && isComplementaryGasPair(a, b)) {
            return true
        }

        // 4. Merge if fairly close (within 300m) AND name matches (80%)
        if (distMeters <= MERGE_DISTANCE_WITH_NAME_METERS) {
            return namesSimilarEnough(a, b)
        }

        return false
    }

    private fun isGasStation(p: Poi): Boolean =
        p.poiCategory == PoiCategory.Gas ||
            (p.poiCategory == null && !p.isElectric)

    /** Categories that must stay as their own map layer (never merge with stations). */
    private val exclusiveMapLayerCategories: Set<PoiCategory> = setOf(
        PoiCategory.Radar,
        PoiCategory.Traffic,
        PoiCategory.Weather,
    )

    private val energyStationCategories: Set<PoiCategory> = setOf(
        PoiCategory.Gas,
        PoiCategory.Irve,
        PoiCategory.BatterySwap,
    )

    private fun effectiveMergeCategory(p: Poi): PoiCategory =
        p.poiCategory ?: if (p.isElectric) PoiCategory.Irve else PoiCategory.Gas

    /**
     * True when [a] and [b] may represent the same physical place for merge purposes.
     * Energy stations may merge with each other (and with OSM amenities like parking);
     * dedicated layers (radar / traffic / weather) stay isolated.
     */
    internal fun categoriesCompatibleForMerge(a: Poi, b: Poi): Boolean {
        val ca = effectiveMergeCategory(a)
        val cb = effectiveMergeCategory(b)
        if (ca == cb) return true
        if (ca in exclusiveMapLayerCategories || cb in exclusiveMapLayerCategories) {
            // Two exclusive layers of different kinds also stay separate.
            return false
        }
        if (ca in energyStationCategories && cb in energyStationCategories) return true
        // Station + OSM amenity (parking, toilets, …) may share a site.
        return true
    }

    private fun hasFuelPrices(p: Poi): Boolean = !p.fuelPrices.isNullOrEmpty()

    private fun hasBrandOrSpecificName(p: Poi): Boolean {
        if (BrandRegistry.findBrand(p.name, p.brand) != null) return true
        return p.name.isNotBlank() && !isGenericStationName(p.name)
    }

    /**
     * OSM brand/name without prices + DataGouv prices without brand (or the reverse),
     * within the name-merge radius.
     *
     * Also: both feeds have prices but exactly one has a known brand (common for FR
     * Etalab sans marque + GasAPI with enseigne).
     */
    private fun isComplementaryGasPair(a: Poi, b: Poi): Boolean {
        if (!isGasStation(a) || !isGasStation(b)) return false
        val brandA = BrandRegistry.findBrand(a.name, a.brand)
        val brandB = BrandRegistry.findBrand(b.name, b.brand)
        if (brandA != null && brandB != null && brandA != brandB) return false

        val aPrices = hasFuelPrices(a)
        val bPrices = hasFuelPrices(b)
        if (aPrices != bPrices) {
            return hasBrandOrSpecificName(a) || hasBrandOrSpecificName(b)
        }
        // Both priced (or both empty): merge only when exactly one known brand.
        if (!aPrices) return false
        return (brandA != null) != (brandB != null)
    }

    /** True when one POI is GasAPI and the other is DataGouv/Etalab fuel. */
    private fun isFrDualFuelFeedPair(a: Poi, b: Poi): Boolean {
        if (!isGasStation(a) || !isGasStation(b)) return false
        val aGas = isGasApiSource(a)
        val bGas = isGasApiSource(b)
        val aDg = isDataGouvFuelSource(a)
        val bDg = isDataGouvFuelSource(b)
        return (aGas && bDg) || (bGas && aDg)
    }

    private fun isGasApiSource(p: Poi): Boolean {
        val s = p.source.orEmpty()
        return s.contains("GasAPI", ignoreCase = true) || s.contains("Gas API", ignoreCase = true)
    }

    private fun isDataGouvFuelSource(p: Poi): Boolean {
        val s = p.source.orEmpty()
        return s.contains("DataGouv", ignoreCase = true) ||
            s.contains("Etalab", ignoreCase = true)
    }

    private fun brandsConflict(a: Poi, b: Poi): Boolean {
        val brandA = BrandRegistry.findBrand(a.name, a.brand) ?: return false
        val brandB = BrandRegistry.findBrand(b.name, b.brand) ?: return false
        return !brandA.equals(brandB, ignoreCase = true)
    }

    /** Same French postcode + at least one shared street token (ignores city / generic words). */
    private fun sameFuelSiteAddress(a: Poi, b: Poi): Boolean {
        val postA = extractPostcode(a.postcode) ?: extractPostcode(a.address)
        val postB = extractPostcode(b.postcode) ?: extractPostcode(b.address)
        if (postA == null || postB == null || postA != postB) return false
        val tokensA = streetTokens(a.address)
        val tokensB = streetTokens(b.address)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        return tokensA.intersect(tokensB).isNotEmpty()
    }

    private fun extractPostcode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("""\b(\d{5})\b""").find(raw) ?: return null
        return match.groupValues[1]
    }

    private fun streetTokens(address: String?): Set<String> {
        if (address.isNullOrBlank()) return emptySet()
        val stop = setOf(
            "rue", "avenue", "av", "bd", "boulevard", "route", "rte", "chemin", "impasse",
            "place", "allee", "allée", "voie", "za", "zac", "zi", "cedex", "france",
        )
        return normalizeNameForMatch(address)
            .split(' ')
            .map { it.trim() }
            .filter { it.length >= NAME_TOKEN_MIN_LENGTH && it !in stop && !it.all { ch -> ch.isDigit() } }
            .filter { !it.matches(Regex("""\d{5}""")) }
            .toSet()
    }

    /** True when [candidate] is a better source of map coordinates than [current]. */
    private fun preferCoordsFrom(candidate: Poi, current: Poi): Boolean {
        val candOsm = candidate.source?.contains("OpenStreetMap", ignoreCase = true) == true || candidate.id.startsWith("osm:")
        val currOsm = current.source?.contains("OpenStreetMap", ignoreCase = true) == true || current.id.startsWith("osm:")
        if (candOsm && !currOsm) return true
        if (!candOsm && currOsm) return false

        val brandCand = BrandRegistry.findBrand(candidate.name, candidate.brand)
        val brandCurr = BrandRegistry.findBrand(current.name, current.brand)
        if (brandCand != null && brandCurr == null) return true
        if (brandCand == null && brandCurr != null) return false

        val candGeneric = candidate.name.isBlank() || isGenericStationName(candidate.name)
        val currGeneric = current.name.isBlank() || isGenericStationName(current.name)
        if (!candGeneric && currGeneric) return true
        if (candGeneric && !currGeneric) return false

        return false
    }

    private fun namesSimilarEnough(a: Poi, b: Poi): Boolean {
        val na = normalizeNameForMatch(buildMatchName(a))
        val nb = normalizeNameForMatch(buildMatchName(b))
        if (na.isBlank() || nb.isBlank()) return false

        val tokensA = tokenSet(na)
        val tokensB = tokenSet(nb)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false

        val intersection = tokensA.intersect(tokensB)
        if (intersection.isEmpty()) return false
        // Similarity based on overlap vs the larger token set.
        val similarity = intersection.size.toDouble() / maxOf(tokensA.size, tokensB.size).toDouble()
        return similarity >= NAME_SIMILARITY_MIN
    }

    private fun buildMatchName(p: Poi): String {
        // Prefer siteName when available, but still include name.
        val site = p.siteName?.takeIf { it.isNotBlank() }
        return if (site != null) "$site ${p.name}" else p.name
    }

    private fun tokenSet(normalized: String): Set<String> {
        return normalized
            .split(' ')
            .map { it.trim() }
            .filter { it.length >= NAME_TOKEN_MIN_LENGTH }
            .toSet()
    }

    private fun normalizeNameForMatch(s: String): String {
        var out = s.lowercase()

        // Lightweight diacritics folding (common French letters).
        // (Avoids non-common APIs from KMP commonMain like java.text.Normalizer.)
        out = out
            .replace('à', 'a')
            .replace('á', 'a')
            .replace('â', 'a')
            .replace('ä', 'a')
            .replace('ã', 'a')
            .replace('å', 'a')
            .replace('ç', 'c')
            .replace('è', 'e')
            .replace('é', 'e')
            .replace('ê', 'e')
            .replace('ë', 'e')
            .replace('ì', 'i')
            .replace('í', 'i')
            .replace('î', 'i')
            .replace('ï', 'i')
            .replace('ñ', 'n')
            .replace('ò', 'o')
            .replace('ó', 'o')
            .replace('ô', 'o')
            .replace('ö', 'o')
            .replace('õ', 'o')
            .replace('ù', 'u')
            .replace('ú', 'u')
            .replace('û', 'u')
            .replace('ü', 'u')
            .replace('ý', 'y')
            .replace('ÿ', 'y')
            .replace('œ', 'o')
            .replace('æ', 'a')

        out = out.replace(Regex("[^a-z0-9\\s]"), " ")
        out = out.replace(Regex("\\s+"), " ").trim()
        return out
    }

    private fun mergeTwo(existing: Poi, incoming: Poi): Poi {
        val mergedIsElectric = existing.isElectric || incoming.isElectric

        // Priority to Gas/Irve for visual identity (branding, icon).
        // If any merged POI is a station, the primary category MUST be Gas or Irve.
        val mergedPoiCategory = when {
            existing.poiCategory == PoiCategory.Gas || incoming.poiCategory == PoiCategory.Gas -> PoiCategory.Gas
            existing.poiCategory == PoiCategory.Irve || incoming.poiCategory == PoiCategory.Irve -> PoiCategory.Irve
            else -> existing.poiCategory ?: incoming.poiCategory ?: if (mergedIsElectric) PoiCategory.Irve else PoiCategory.Gas
        }

        // All other categories (from both POIs and their extras) are collected into extraCategories.
        val mergedExtraCategories = (
            (existing.extraCategories + (existing.poiCategory?.let { setOf(it) } ?: emptySet())) +
            (incoming.extraCategories + (incoming.poiCategory?.let { setOf(it) } ?: emptySet()))
        ).filter { it != mergedPoiCategory }.toSet()

        val mergedFuelPrices = mergeFuelPrices(existing.fuelPrices, incoming.fuelPrices)

        // Prices not updated since 4 weeks are considered definitely closed.
        val staleClosed = mergedFuelPrices != null && mergedFuelPrices.isNotEmpty() &&
            mergedFuelPrices.all { it.updatedAt != null && isStale(it.updatedAt, weeks = 4) }

        val mergedIsClosed = existing.isClosed || incoming.isClosed || staleClosed
        val mergedIrveDetails = mergeIrveDetails(existing.irveDetails, incoming.irveDetails)
        val mergedAmenities = mergeAmenities(existing.amenities, incoming.amenities)
        val mergedRestaurantDetails = mergeRestaurantDetails(existing.restaurantDetails, incoming.restaurantDetails)

        val mergedSources = mergeSources(existing.source, incoming.source)
        val mergedSourceUpdates = mergeSourceUpdates(existing.sourceUpdates, incoming.sourceUpdates)
        val mergedRawSourceData = mergeRawSourceData(existing.rawSourceData, incoming.rawSourceData)

        val brandExisting = BrandRegistry.findBrand(existing.name, existing.brand)
        val brandIncoming = BrandRegistry.findBrand(incoming.name, incoming.brand)

        val mergedBrand = when {
            isBetterBrand(brandIncoming, brandExisting) -> brandIncoming
            else -> brandExisting ?: existing.brand
        }

        val useIncomingCoords = preferCoordsFrom(incoming, existing)
        val mergedName = if (isBetterName(incoming.name, existing.name)) incoming.name else existing.name
        val mergedRefId = preferNonBlank(existing.refId, incoming.refId)

        return existing.copy(
            // Prefer coordinates from the branded / specific-name source (often OSM).
            latitude = if (useIncomingCoords) incoming.latitude else existing.latitude,
            longitude = if (useIncomingCoords) incoming.longitude else existing.longitude,
            isElectric = mergedIsElectric,
            poiCategory = mergedPoiCategory,
            extraCategories = mergedExtraCategories,
            fuelPrices = mergedFuelPrices,
            isClosed = mergedIsClosed,
            irveDetails = mergedIrveDetails,
            amenities = mergedAmenities,
            restaurantDetails = mergedRestaurantDetails,
            name = mergedName,
            address = if (existing.address.isNotBlank()) existing.address else incoming.address,
            siteName = preferNonBlank(existing.siteName, incoming.siteName),
            brand = mergedBrand,
            addressLocal = preferNonBlank(existing.addressLocal, incoming.addressLocal),
            postcode = preferNonBlank(existing.postcode, incoming.postcode),
            countryLocal = preferNonBlank(existing.countryLocal, incoming.countryLocal),
            townLocal = preferNonBlank(existing.townLocal, incoming.townLocal),
            powerKw = existing.powerKw ?: incoming.powerKw,
            operator = existing.operator ?: incoming.operator,
            isOnHighway = existing.isOnHighway || incoming.isOnHighway,
            chargePointCount = mergeMaxOrNull(existing.chargePointCount, incoming.chargePointCount),
            refId = mergedRefId,
            source = mergedSources,
            sourceUpdates = mergedSourceUpdates,
            rawSourceData = mergedRawSourceData,
        )
    }

    private fun preferNonBlank(a: String?, b: String?): String? {
        return a?.takeIf { it.isNotBlank() } ?: b?.takeIf { it.isNotBlank() }
    }

    private fun isBetterName(candidate: String, current: String): Boolean {
        if (candidate.isBlank()) return false
        if (current.isBlank()) return true
        if (candidate.equals(current, ignoreCase = true)) return false

        val candLower = candidate.lowercase()
        val currLower = current.lowercase()

        // 1. Generic labels to avoid
        val candGeneric = isGenericStationName(candidate) || candLower == "route" || candLower == "autoroute"
        val currGeneric = isGenericStationName(current) || currLower == "route" || currLower == "autoroute"
        if (currGeneric && !candGeneric) return true
        if (candGeneric && !currGeneric) return false

        // 2. Brand presence: Prefer names that contain a known brand
        val brandCand = BrandRegistry.findBrand(candidate, null)
        val brandCurr = BrandRegistry.findBrand(current, null)
        if (brandCand != null && brandCurr == null) return true
        if (brandCand == null && brandCurr != null) return false

        // 3. Length heuristic: longer names are often more descriptive
        return candLower.length > currLower.length
    }

    private fun isBetterBrand(candidate: String?, current: String?): Boolean {
        if (candidate.isNullOrBlank()) return false
        if (current.isNullOrBlank()) return true

        // If they resolve to the same normalized brand name, no one is "better"
        if (candidate.equals(current, ignoreCase = true)) return false

        val hasIconCandidate = BrandRegistry.hasIcon(candidate)
        val hasIconCurrent = BrandRegistry.hasIcon(current)

        // 1. Priority to brands with icons
        if (hasIconCandidate && !hasIconCurrent) return true
        if (!hasIconCandidate && hasIconCurrent) return false

        val candLower = candidate.lowercase()
        val currLower = current.lowercase()

        // 2. Generic labels to avoid
        val generic = setOf("station", "independant", "independant (gms)", "sans enseigne", "autoroute", "route")
        if (currLower in generic && candLower !in generic) return true
        if (candLower in generic && currLower !in generic) return false

        // 3. Length heuristic: if current is short and candidate is longer, it might be more descriptive
        if (currLower.length < 3 && candLower.length >= 3) return true

        return false
    }

    private fun mergeMaxOrNull(a: Int?, b: Int?): Int? {
        return when {
            a == null && b == null -> null
            a == null -> b
            b == null -> a
            else -> maxOf(a, b)
        }
    }

    private fun mergeSources(a: String?, b: String?): String? {
        val parts = listOfNotNull(a, b)
            .map { s -> s.split("+").map { part -> part.trim() }.filter { part -> part.isNotBlank() } }
            .flatten()
            .distinct()
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" + ")
    }

    private fun mergeSourceUpdates(a: Map<String, String>?, b: Map<String, String>?): Map<String, String>? {
        if (a == null) return b
        if (b == null) return a
        val merged = a.toMutableMap()
        for ((source, timestamp) in b) {
            val existing = merged[source]
            if (existing == null || timestamp > existing) {
                merged[source] = timestamp
            }
        }
        return merged.takeIf { it.isNotEmpty() }
    }

    private fun mergeRawSourceData(a: Map<String, String>?, b: Map<String, String>?): Map<String, String>? {
        if (a == null) return b
        if (b == null) return a
        val merged = a.toMutableMap()
        for ((source, raw) in b) {
            val existing = merged[source]
            if (existing == null || existing.isBlank()) {
                merged[source] = raw
            }
        }
        return merged.takeIf { it.isNotEmpty() }
    }

    private fun mergeFuelPrices(a: List<FuelPrice>?, b: List<FuelPrice>?): List<FuelPrice>? {
        if (a == null || a.isEmpty()) return b
        if (b == null || b.isEmpty()) return a

        val merged = mutableMapOf<String, FuelPrice>()
        for (fp in a) merged[fp.fuelName] = fp
        for (fp in b) {
            val existing = merged[fp.fuelName]
            merged[fp.fuelName] = if (existing == null) fp else mergeFuelPrice(existing, fp)
        }
        return merged.values.toList()
    }

    private fun mergeFuelPrice(a: FuelPrice, b: FuelPrice): FuelPrice {
        val chooseB = when {
            a.updatedAt != null && b.updatedAt != null -> b.updatedAt >= a.updatedAt
            a.updatedAt == null && b.updatedAt != null -> true
            a.updatedAt != null && b.updatedAt == null -> false
            else -> false
        }
        val picked = if (chooseB) b else a
        val other = if (chooseB) a else b
        val shortageType = picked.shortageType ?: other.shortageType
        val shortageStart = picked.shortageStart ?: other.shortageStart
        return picked.copy(
            outOfStock = a.outOfStock || b.outOfStock,
            price = picked.price,
            shortageType = shortageType,
            shortageStart = shortageStart
        )
    }

    private fun mergeIrveDetails(a: IrveDetails?, b: IrveDetails?): IrveDetails? {
        if (a == null) return b
        if (b == null) return a
        val totalA = a.totalConnectors
        val totalB = b.totalConnectors
        // Prefer the side with more connectors so a small co-located source cannot wipe a hub.
        // Tie or missing totals: prefer incoming (b), then fall back to a.
        val preferB = when {
            totalA != null && totalB != null -> totalB >= totalA
            totalB != null -> true
            else -> false
        }
        val availableConnectors =
            if (preferB) b.availableConnectors ?: a.availableConnectors
            else a.availableConnectors ?: b.availableConnectors
        val totalConnectors =
            if (preferB) b.totalConnectors ?: a.totalConnectors
            else a.totalConnectors ?: b.totalConnectors
        return a.copy(
            connectorTypes = a.connectorTypes + b.connectorTypes,
            availableConnectors = availableConnectors,
            totalConnectors = totalConnectors,
            tarification = b.tarification ?: a.tarification,
            gratuit = b.gratuit ?: a.gratuit,
            openingHours = b.openingHours ?: a.openingHours,
            reservation = b.reservation ?: a.reservation,
            paymentActe = b.paymentActe ?: a.paymentActe,
            paymentCb = b.paymentCb ?: a.paymentCb,
            paymentAutre = b.paymentAutre ?: a.paymentAutre,
            conditionAcces = b.conditionAcces ?: a.conditionAcces,
            // Keep other fields from whichever is non-null.
        )
    }

    /**
     * Copy amenities (and blank refId) from [donor] onto [base] without changing
     * name, brand, or coordinates — used for on-demand OSM fuel detail enrich.
     */
    fun enrichAmenitiesFrom(base: Poi, donor: Poi): Poi {
        val mergedAmenities = mergeAmenities(base.amenities, donor.amenities)
        val mergedRef = base.refId?.takeIf { it.isNotBlank() } ?: donor.refId?.takeIf { it.isNotBlank() }
        if (mergedAmenities == base.amenities && mergedRef == base.refId) return base
        return base.copy(
            amenities = mergedAmenities,
            refId = mergedRef,
        )
    }

    private fun mergeAmenities(a: PoiAmenities?, b: PoiAmenities?): PoiAmenities? {
        if (a == null) return b
        if (b == null) return a
        return PoiAmenities(
            manned24h = mergeBool(a.manned24h, b.manned24h),
            mannedAutomat24h = mergeBool(a.mannedAutomat24h, b.mannedAutomat24h),
            automat = mergeBool(a.automat, b.automat),
            motorwayIndicator = mergeBool(a.motorwayIndicator, b.motorwayIndicator),
            restaurant = mergeBool(a.restaurant, b.restaurant),
            shop = mergeBool(a.shop, b.shop),
            snackbar = mergeBool(a.snackbar, b.snackbar),
            carWash = mergeBool(a.carWash, b.carWash),
            showers = mergeBool(a.showers, b.showers),
            adBluePump = mergeBool(a.adBluePump, b.adBluePump),
            r4tNetwork = mergeBool(a.r4tNetwork, b.r4tNetwork),
            carVignette = mergeBool(a.carVignette, b.carVignette),
            highspeedDiesel = mergeBool(a.highspeedDiesel, b.highspeedDiesel),
            truckIndicator = mergeBool(a.truckIndicator, b.truckIndicator),
            truckParking = mergeBool(a.truckParking, b.truckParking),
            truckDiesel = mergeBool(a.truckDiesel, b.truckDiesel),
            truckLane = mergeBool(a.truckLane, b.truckLane),
            dieselBio = mergeBool(a.dieselBio, b.dieselBio),
            hvo100 = mergeBool(a.hvo100, b.hvo100),
            lng = mergeBool(a.lng, b.lng),
            lpg = mergeBool(a.lpg, b.lpg),
            cng = mergeBool(a.cng, b.cng),
            adBlueCanister = mergeBool(a.adBlueCanister, b.adBlueCanister),
            toilets = mergeBool(a.toilets, b.toilets),
            drinkingWater = mergeBool(a.drinkingWater, b.drinkingWater),
            food = mergeBool(a.food, b.food),
            wifi = mergeBool(a.wifi, b.wifi),
            atm = mergeBool(a.atm, b.atm),
            playground = mergeBool(a.playground, b.playground),
            monOpenFuel = a.monOpenFuel ?: b.monOpenFuel,
            monCloseFuel = a.monCloseFuel ?: b.monCloseFuel,
            tueOpenFuel = a.tueOpenFuel ?: b.tueOpenFuel,
            tueCloseFuel = a.tueCloseFuel ?: b.tueCloseFuel,
            wedOpenFuel = a.wedOpenFuel ?: b.wedOpenFuel,
            wedCloseFuel = a.wedCloseFuel ?: b.wedCloseFuel,
            thuOpenFuel = a.thuOpenFuel ?: b.thuOpenFuel,
            thuCloseFuel = a.thuCloseFuel ?: b.thuCloseFuel,
            friOpenFuel = a.friOpenFuel ?: b.friOpenFuel,
            friCloseFuel = a.friCloseFuel ?: b.friCloseFuel,
            satOpenFuel = a.satOpenFuel ?: b.satOpenFuel,
            satCloseFuel = a.satCloseFuel ?: b.satCloseFuel,
            sunOpenFuel = a.sunOpenFuel ?: b.sunOpenFuel,
            sunCloseFuel = a.sunCloseFuel ?: b.sunCloseFuel,
            open24h = a.open24h ?: b.open24h,
            openingHoursFuel = (a.openingHoursFuel + b.openingHoursFuel).distinct()
        )
    }

    private fun mergeBool(a: Boolean?, b: Boolean?): Boolean? {
        return when {
            a == true || b == true -> true
            a == false || b == false -> false
            else -> null
        }
    }

    private fun mergeRestaurantDetails(a: RestaurantDetails?, b: RestaurantDetails?): RestaurantDetails? {
        if (a == null) return b
        if (b == null) return a
        return a.copy(
            openingHours = a.openingHours ?: b.openingHours,
            cuisine = a.cuisine ?: b.cuisine,
            brand = a.brand ?: b.brand,
            isFastFood = a.isFastFood || b.isFastFood
        )
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0 // meters
        val rad = PI / 180.0
        val dLat = (lat2 - lat1) * rad
        val dLon = (lon2 - lon1) * rad
        val a = sin(dLat / 2).pow(2) + cos(lat1 * rad) * cos(lat2 * rad) * sin(dLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }

    private fun isStale(updatedAt: String, weeks: Int): Boolean {
        return try {
            val now = kotlin.time.Clock.System.now()
            val updatedInstant = fr.geoking.gaston.shared.datetime.DateTimeUtils.parseFlexible(updatedAt) ?: return false
            val diff = now - updatedInstant
            diff.inWholeDays > (weeks * 7)
        } catch (e: Exception) {
            false
        }
    }

    fun enrichBrandsFromSupermarkets(pois: List<Poi>, supermarkets: List<Poi>): List<Poi> {
        if (supermarkets.isEmpty()) return pois
        return pois.map { poi ->
            if (poi.poiCategory == PoiCategory.Gas && hasNoBrand(poi)) {
                val nearby = mutableListOf<Pair<Poi, Double>>()
                for (supermarket in supermarkets) {
                    val distM = haversineMeters(
                        poi.latitude, poi.longitude,
                        supermarket.latitude, supermarket.longitude,
                    )
                    if (distM <= SUPERMARKET_BRAND_ENRICH_METERS) {
                        nearby.add(supermarket to distM)
                    }
                }
                if (nearby.isEmpty()) return@map poi

                // Several distinct GMS brands in the same commercial park → skip
                // (e.g. Lidl + Super U in Zone commerciale du Triangle).
                val distinctBrands = nearby.mapNotNull { (market, _) ->
                    BrandRegistry.findBrand(market.name, market.brand)
                }.map { it.lowercase() }.toSet()
                if (distinctBrands.size > 1) return@map poi

                val closestSupermarket = nearby.minBy { it.second }.first
                val brandName = closestSupermarket.brand?.takeIf { it.isNotBlank() }
                    ?: closestSupermarket.name.takeIf { it.isNotBlank() }
                if (brandName != null) {
                    poi.copy(
                        brand = brandName,
                        name = if (isGenericStationName(poi.name)) brandName else poi.name,
                        siteName = when {
                            poi.siteName.isNullOrBlank() -> poi.siteName
                            isGenericStationName(poi.siteName) -> brandName
                            else -> poi.siteName
                        },
                    )
                } else {
                    poi
                }
            } else {
                poi
            }
        }
    }

    /**
     * Sync fill of [Poi.brand] from name / site / operator / address via [BrandRegistry].
     * Cheap and offline — run on every emission so map/widget logos appear immediately
     * without waiting for supermarket Overpass enrich.
     */
    fun enrichKnownBrands(pois: List<Poi>): List<Poi> {
        if (pois.isEmpty()) return pois
        var changed = false
        val out = pois.map { poi ->
            if (!isEnergyStation(poi) || !brandMissingOrGeneric(poi)) return@map poi
            val haystack = listOfNotNull(poi.name, poi.siteName, poi.operator, poi.address)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val detected = BrandRegistry.findBrand(haystack, poi.brand) ?: return@map poi
            if (detected.equals(poi.brand, ignoreCase = true)) return@map poi
            changed = true
            poi.copy(brand = detected)
        }
        return if (changed) out else pois
    }

    fun hasNoBrand(poi: Poi): Boolean {
        if (poi.poiCategory != PoiCategory.Gas) return false
        return brandMissingOrGeneric(poi)
    }

    private fun isEnergyStation(poi: Poi): Boolean {
        val cat = poi.poiCategory
        return cat == PoiCategory.Gas ||
            cat == PoiCategory.Irve ||
            cat == PoiCategory.BatterySwap ||
            poi.isElectric ||
            (cat == null && !poi.fuelPrices.isNullOrEmpty())
    }

    private fun brandMissingOrGeneric(poi: Poi): Boolean {
        val brand = poi.brand?.trim()?.lowercase()
        val generic = setOf("station", "independant", "independant (gms)", "sans enseigne", "autoroute", "route")
        return brand.isNullOrBlank() || brand in generic
    }
}

