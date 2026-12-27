package fr.geoking.gaston.api.overpass

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.poi.radiusKmFromMapViewport
import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.api.routex.PoiAmenities
import fr.geoking.gaston.poi.IrveDetails
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.PoiSearchRequest
import fr.geoking.gaston.poi.RestaurantDetails
import fr.geoking.gaston.shared.platform.getSystemLanguage
import kotlin.math.PI
import kotlin.math.cos

/**
 * [PoiProvider] that fetches amenities (toilets, water, camping, caravan, picnic, etc.) from OpenStreetMap
 * via the [Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API).
 * No API key required. Data © OpenStreetMap contributors, ODbL.
 */
class OverpassProvider(
    private val client: OverpassClient,
    private val radiusKm: Int = 5,
    private val limit: Int = 200
) : PoiProvider {

    companion object {
        /** Same cap as radial queries — zoomed-out viewports must not send huge bboxes. */
        const val MAX_QUERY_RADIUS_KM = 30

        /**
         * Intersects the map viewport bbox with a circle of [maxRadiusKm] around the center.
         * Returns null when the viewport has no explicit bounds (caller uses radius only).
         */
        fun capViewportBbox(
            centerLat: Double,
            centerLng: Double,
            viewport: MapViewport?,
            maxRadiusKm: Int = MAX_QUERY_RADIUS_KM,
        ): MapViewport? {
            val minLat = viewport?.minLat ?: return null
            val maxLat = viewport.maxLat ?: return null
            val minLng = viewport.minLng ?: return null
            val maxLng = viewport.maxLng ?: return null
            val r = maxRadiusKm.coerceIn(1, MAX_QUERY_RADIUS_KM).toDouble()
            val deltaLat = r / 111.0
            val deltaLng = r / (111.0 * cos(centerLat * PI / 180.0)).coerceAtLeast(0.01)
            return viewport.copy(
                minLat = maxOf(minLat, centerLat - deltaLat),
                maxLat = minOf(maxLat, centerLat + deltaLat),
                minLng = maxOf(minLng, centerLng - deltaLng),
                maxLng = minOf(maxLng, centerLng + deltaLng),
            )
        }
    }

    override fun supportedCategories(): Set<PoiCategory> = setOf(
        PoiCategory.Gas,
        PoiCategory.Irve,
        PoiCategory.Toilet,
        PoiCategory.DrinkingWater,
        PoiCategory.Camping,
        PoiCategory.CaravanSite,
        PoiCategory.PicnicSite,
        PoiCategory.TruckStop,
        PoiCategory.RestArea,
        PoiCategory.Restaurant,
        PoiCategory.FastFood,
        PoiCategory.Radar,
        PoiCategory.Parking,
        PoiCategory.Viewpoint,
        PoiCategory.BatterySwap,
        PoiCategory.PostBox,
        PoiCategory.WaterBody,
        PoiCategory.Cafe,
        PoiCategory.Supermarket
    )

    override suspend fun search(request: PoiSearchRequest): List<Poi> {
        val effectiveRadiusKm = request.viewport
            ?.let { radiusKmFromMapViewport(request.latitude, request.longitude, it).coerceIn(1, MAX_QUERY_RADIUS_KM) }
            ?: radiusKm.coerceIn(1, MAX_QUERY_RADIUS_KM)

        val cat = request.categories.ifEmpty { supportedCategories() }
        val wanted = cat.filter { it in supportedCategories() }
            .filterNot { it == PoiCategory.Radar && !FeatureFlag.RADAR }
            .toSet()
        if (wanted.isEmpty()) return emptyList()
        val amenityValues = wanted.mapNotNull { categoryToOsmAmenity(it) }.toSet()
        val tourismValues = wanted.mapNotNull { categoryToOsmTourism(it) }.toSet()
        val highwayValues = wanted.mapNotNull { categoryToOsmHighway(it) }.toSet()
        val naturalValues = wanted.mapNotNull { categoryToOsmNatural(it) }.toSet()
        val shopValues = wanted.mapNotNull { categoryToOsmShop(it) }.flatten().toSet()
        val tagFilters = buildList {
            if (amenityValues.isNotEmpty()) add("amenity" to amenityValues)
            if (tourismValues.isNotEmpty()) add("tourism" to tourismValues)
            if (highwayValues.isNotEmpty()) add("highway" to highwayValues)
            if (naturalValues.isNotEmpty()) add("natural" to naturalValues)
            if (shopValues.isNotEmpty()) add("shop" to shopValues)
            if (PoiCategory.BatterySwap in wanted) {
                // Special case for battery swap stations that might not be tagged with amenity
                add("charging_station:battery_swapping" to setOf("yes"))
            }
            if (PoiCategory.BatterySwap in wanted) {
                add("battery_swap" to setOf("yes"))
            }
        }
        if (tagFilters.isEmpty()) return emptyList()
        val needsWays = PoiCategory.TruckStop in wanted || PoiCategory.RestArea in wanted ||
            PoiCategory.Restaurant in wanted || PoiCategory.FastFood in wanted ||
            PoiCategory.Parking in wanted || PoiCategory.Gas in wanted || PoiCategory.Irve in wanted ||
            PoiCategory.BatterySwap in wanted || PoiCategory.WaterBody in wanted ||
            PoiCategory.Supermarket in wanted || PoiCategory.Cafe in wanted
        // Cap zoomed-out viewport bboxes to the same max radius as the radial query
        // (raw min/max Lat/Lng used to send continent-sized Overpass requests).
        val capped = capViewportBbox(
            centerLat = request.latitude,
            centerLng = request.longitude,
            viewport = request.viewport,
            maxRadiusKm = effectiveRadiusKm,
        )
        val elements = if (needsWays) {
            client.queryNodesAndWaysWithTagFilters(
                latitude = request.latitude,
                longitude = request.longitude,
                radiusKm = effectiveRadiusKm,
                tagFilters = tagFilters,
                limit = limit,
                minLat = capped?.minLat,
                maxLat = capped?.maxLat,
                minLng = capped?.minLng,
                maxLng = capped?.maxLng,
            )
        } else {
            client.queryNodesWithTagFilters(
                latitude = request.latitude,
                longitude = request.longitude,
                radiusKm = effectiveRadiusKm,
                tagFilters = tagFilters,
                limit = limit,
                minLat = capped?.minLat,
                maxLat = capped?.maxLat,
                minLng = capped?.minLng,
                maxLng = capped?.maxLng,
            )
        }
        val lang = getSystemLanguage()

        return elements.mapNotNull { el ->
            val category = PoiCategory.fromOsmTags(el.tags) ?: return@mapNotNull null
            if (category !in wanted) return@mapNotNull null

            val apiCuisine = el.cuisine(lang)
            val cuisine = if (el.tags["cuisine:$lang"] != null) {
                apiCuisine
            } else {
                OverpassTranslator.translate(apiCuisine, lang) ?: apiCuisine
            }

            val apiBrand = el.brand(lang)
            val brand = if (el.tags["brand:$lang"] != null) {
                apiBrand
            } else {
                OverpassTranslator.translate(apiBrand, lang) ?: apiBrand
            }

            val restaurantDetails = when (category) {
                PoiCategory.Restaurant, PoiCategory.FastFood -> RestaurantDetails(
                    openingHours = el.openingHours()?.takeIf { it.isNotBlank() },
                    cuisine = cuisine?.takeIf { it.isNotBlank() },
                    brand = brand?.takeIf { it.isNotBlank() },
                    isFastFood = category == PoiCategory.FastFood
                )
                else -> null
            }

            val irveDetails = if (category == PoiCategory.Irve) {
                val connectorTypes = buildSet {
                    if (el.tags["socket:type2"] != null || el.tags["socket:type2_combo"] != null) add("type_2")
                    if (el.tags["socket:type2_combo"] != null || el.tags["socket:ccs"] != null) add("combo_ccs")
                    if (el.tags["socket:chademo"] != null) add("chademo")
                    if (el.tags["socket:type3"] != null) add("autre")
                    if (el.tags["socket:schuko"] != null) add("ef")
                }
                IrveDetails(
                    connectorTypes = connectorTypes,
                    openingHours = el.openingHours(),
                    totalConnectors = el.tags["capacity"]?.toIntOrNull()
                )
            } else null

            val amenities = PoiAmenities(
                manned24h = el.tags["manned"] == "yes",
                restaurant = el.tags["amenity"] == "restaurant" || el.tags["food"] == "yes",
                shop = el.tags["shop"] != null,
                toilets = el.tags["toilets"] == "yes" || el.tags["amenity"] == "toilets",
                drinkingWater = el.tags["amenity"] == "drinking_water" || el.tags["drinking_water"] == "yes",
                food = el.tags["food"] == "yes",
                wifi = el.tags["internet_access"] != null && el.tags["internet_access"] != "no",
                atm = el.tags["amenity"] == "atm",
                playground = el.tags["leisure"] == "playground",
                open24h = el.tags["opening_hours"] == "24/7",
                openingHoursFuel = el.openingHours()?.let { listOf(it) } ?: emptyList()
            )

            val apiName = if (category == PoiCategory.Radar) {
                val vmaDigits = el.tags["maxspeed"]?.filter { ch -> ch.isDigit() }?.toIntOrNull()
                fr.geoking.gaston.api.radars.RadarDisplayName.format(
                    type = "FIXE",
                    vma = vmaDigits,
                    roadClass = el.tags["highway"]?.takeIf { it != "speed_camera" },
                    legacyName = el.name(lang),
                )
            } else {
                el.name(lang)
            }

            // Radar titles are already localized French labels — do not run OverpassTranslator.
            val name = if (category == PoiCategory.Radar) {
                apiName
            } else if (el.tags["name:$lang"] != null) {
                apiName
            } else {
                OverpassTranslator.translate(apiName, lang) ?: apiName
            }

            val apiOperator = el.operator(lang)
            val operator = if (el.tags["operator:$lang"] != null) {
                apiOperator
            } else {
                OverpassTranslator.translate(apiOperator, lang) ?: apiOperator
            }

            val refId = el.tags["ref:FR:prix-carburants"]
                ?: el.tags["ref:FR:prix_carburants"]
                ?: el.tags["ref:FR:prix"]
                ?: el.tags["ref:FR"]
                ?: el.tags["ref"]?.takeIf { it.length >= 5 && it.all { c -> c.isDigit() } }

            val radarRaw = if (category == PoiCategory.Radar) {
                buildMap<String, String> {
                    el.tags["maxspeed"]?.let { maxspeed ->
                        val digits = maxspeed.filter { ch -> ch.isDigit() }
                        put("vma", digits.ifBlank { maxspeed })
                    }
                    put("type", "FIXE")
                    put("highway", "speed_camera")
                    el.tags["direction"]?.takeIf { it.isNotBlank() }?.let { dir ->
                        put(fr.geoking.gaston.aac.DangerZoneTriangle.RAW_DIRECTION, dir)
                        val info = fr.geoking.gaston.aac.OsmSpeedCameraDirection.resolve(directionTag = dir)
                        if (info.bidirectional) {
                            put(fr.geoking.gaston.aac.DangerZoneTriangle.RAW_BIDIRECTIONAL, "true")
                        } else {
                            info.monitoredBearingDegrees?.let { bearing ->
                                put(
                                    fr.geoking.gaston.aac.DangerZoneTriangle.RAW_MONITORED_BEARING,
                                    bearing.toString(),
                                )
                            }
                        }
                    }
                }
            } else null

            Poi(
                id = "osm:${el.id}",
                name = name?.takeIf { it.isNotBlank() } ?: categoryDisplayName(category, lang),
                address = el.address() ?: "",
                latitude = el.lat,
                longitude = el.lon,
                poiCategory = category,
                brand = brand?.takeIf { it.isNotBlank() },
                powerKw = el.tags["maxpower"]?.toDoubleOrNull() ?: el.tags["socket:type2:output"]?.replace("kW", "")?.trim()?.toDoubleOrNull(),
                operator = operator,
                chargePointCount = el.tags["capacity"]?.toIntOrNull(),
                restaurantDetails = restaurantDetails,
                irveDetails = irveDetails,
                amenities = amenities,
                refId = refId,
                source = "OpenStreetMap",
                rawSourceData = radarRaw
            )
        }
    }

    override suspend fun getGasStations(
        latitude: Double,
        longitude: Double,
        viewport: MapViewport?
    ): List<Poi> = search(
        PoiSearchRequest(
            latitude = latitude,
            longitude = longitude,
            viewport = viewport,
            categories = setOf(PoiCategory.Gas, PoiCategory.Irve, PoiCategory.BatterySwap)
        )
    )

    private fun categoryToOsmAmenity(c: PoiCategory): String? = when (c) {
        PoiCategory.Gas -> "fuel"
        PoiCategory.Irve -> "charging_station"
        PoiCategory.Toilet -> "toilets"
        PoiCategory.DrinkingWater -> "drinking_water"
        PoiCategory.TruckStop -> "truck_stop"
        PoiCategory.Restaurant -> "restaurant"
        PoiCategory.FastFood -> "fast_food"
        PoiCategory.Parking -> "parking"
        PoiCategory.PostBox -> "post_box"
        PoiCategory.Cafe -> "cafe"
        else -> null
    }

    private fun categoryToOsmTourism(c: PoiCategory): String? = when (c) {
        PoiCategory.Camping -> "camp_site"
        PoiCategory.CaravanSite -> "caravan_site"
        PoiCategory.PicnicSite -> "picnic_site"
        PoiCategory.Viewpoint -> "viewpoint"
        else -> null
    }

    private fun categoryToOsmHighway(c: PoiCategory): String? = when (c) {
        PoiCategory.RestArea -> "rest_area"
        PoiCategory.Radar -> "speed_camera"
        else -> null
    }

    private fun categoryToOsmNatural(c: PoiCategory): String? = when (c) {
        PoiCategory.WaterBody -> "water"
        else -> null
    }

    private fun categoryToOsmShop(c: PoiCategory): Set<String>? = when (c) {
        PoiCategory.Supermarket -> setOf("supermarket", "convenience")
        else -> null
    }

    private fun categoryDisplayName(c: PoiCategory, lang: String): String = when (c) {
        PoiCategory.Toilet -> OverpassTranslator.translate("Toilets", lang) ?: "Toilets"
        PoiCategory.DrinkingWater -> OverpassTranslator.translate("Drinking water", lang) ?: "Drinking water"
        PoiCategory.Camping -> OverpassTranslator.translate("Camping", lang) ?: "Camping"
        PoiCategory.CaravanSite -> OverpassTranslator.translate("Caravan site", lang) ?: "Caravan site"
        PoiCategory.PicnicSite -> OverpassTranslator.translate("Picnic site", lang) ?: "Picnic site"
        PoiCategory.TruckStop -> OverpassTranslator.translate("Truck stop", lang) ?: "Truck stop"
        PoiCategory.RestArea -> OverpassTranslator.translate("Rest area", lang) ?: "Rest area"
        PoiCategory.Restaurant -> OverpassTranslator.translate("Restaurant", lang) ?: "Restaurant"
        PoiCategory.FastFood -> OverpassTranslator.translate("Fast food", lang) ?: "Fast food"
        PoiCategory.Radar -> OverpassTranslator.translate("Zone de danger", lang) ?: "Danger zone"
        PoiCategory.Parking -> OverpassTranslator.translate("Parking", lang) ?: "Parking"
        PoiCategory.Viewpoint -> OverpassTranslator.translate("Viewpoint", lang) ?: "Viewpoint"
        PoiCategory.Gas -> OverpassTranslator.translate("Gas station", lang) ?: "Gas station"
        PoiCategory.Irve -> OverpassTranslator.translate("Charging station", lang) ?: "Charging station"
        PoiCategory.BatterySwap -> OverpassTranslator.translate("Battery swap", lang) ?: "Battery swap"
        PoiCategory.PostBox -> OverpassTranslator.translate("Post box", lang) ?: "Post box"
        PoiCategory.WaterBody -> OverpassTranslator.translate("Water body", lang) ?: "Water body"
        PoiCategory.Cafe -> OverpassTranslator.translate("Cafe", lang) ?: "Cafe"
        PoiCategory.Supermarket -> OverpassTranslator.translate("Supermarket", lang) ?: "Supermarket"
        PoiCategory.Weather -> OverpassTranslator.translate("Weather", lang) ?: "Weather"
        PoiCategory.Traffic -> OverpassTranslator.translate("Traffic", lang) ?: "Traffic"
    }
}
