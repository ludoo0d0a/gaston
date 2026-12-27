package fr.geoking.gaston.api.overpass

import fr.geoking.gaston.shared.network.NetworkException
import fr.geoking.gaston.shared.network.RateLimitTracker
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.cos
import kotlin.math.PI

internal const val OVERPASS_USER_AGENT = "gaston-App (contact@geoking.fr)"

/**
 * Client for the [Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API) (OpenStreetMap).
 * Queries nodes/ways by OSM tags (e.g. amenity=toilets, amenity=drinking_water).
 * No API key required. Use responsibly (public instances enforce slots + cool-down;
 * this client serializes calls, spaces them, rotates distinct-operator mirrors on
 * failure, and honors HTTP 429 without flooding).
 */
open class OverpassClient(
    private val client: HttpClient,
    private val baseUrl: String = DEFAULT_INTERPRETER_URL,
    /** Minimum gap between Overpass network calls (anti-flood). 0 disables spacing. */
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    /**
     * Overpass interpreter URLs to try (preferred first). On 429 / 5xx / timeout /
     * disguised HTML or remark errors the failing host is cooled down and the next
     * URL is attempted under the same mutex.
     */
    interpreterUrls: List<String> = DEFAULT_INTERPRETER_URLS,
) {
    companion object {
        const val DEFAULT_INTERPRETER_URL = "https://overpass-api.de/api/interpreter"

        /**
         * Distinct-operator public mirrors (not three FOSSGIS hosts of the same fleet).
         * Sticky [preferredUrl] keeps the last healthy mirror first.
         */
        val DEFAULT_INTERPRETER_URLS: List<String> = listOf(
            DEFAULT_INTERPRETER_URL,
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
        )

        /** Stay under ~1 req/s on shared public instances (fair-use). */
        const val DEFAULT_MIN_INTERVAL_MS = 1_000L

        /** Timeout / network / 5xx: skip that host for a few minutes. */
        const val DEFAULT_SERVER_ERROR_COOLDOWN_MS = 180_000L

        /** Rate-limit (429): longer cooldown so we do not rotate-hammer mirrors. */
        const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 600_000L

        @Deprecated("Use DEFAULT_SERVER_ERROR_COOLDOWN_MS", ReplaceWith("DEFAULT_SERVER_ERROR_COOLDOWN_MS"))
        const val DEFAULT_5XX_COOLDOWN_MS = DEFAULT_SERVER_ERROR_COOLDOWN_MS

        /** True when an HTTP 200 body is an HTML error page, not Overpass JSON. */
        fun isHtmlErrorBody(body: String): Boolean {
            val trimmed = body.trimStart()
            if (trimmed.isEmpty()) return false
            val head = trimmed.take(64).lowercase()
            return head.startsWith("<!doctype") ||
                head.startsWith("<html") ||
                head.startsWith("<head") ||
                head.startsWith("<body")
        }

        /**
         * True when Overpass returned JSON with a timeout / memory / runtime `remark`
         * (often still HTTP 200). Those must not be treated as empty successes.
         */
        fun hasErrorRemark(body: String): Boolean {
            val remark = extractRemark(body) ?: return false
            val lower = remark.lowercase()
            return "error" in lower ||
                "timeout" in lower ||
                "timed out" in lower ||
                "out of memory" in lower ||
                "memory" in lower && "limit" in lower ||
                "runtime error" in lower ||
                "too many" in lower
        }

        private fun extractRemark(body: String): String? {
            val trimmed = body.trimStart()
            if (!trimmed.startsWith("{")) return null
            // Lightweight scan — avoid full parse on huge payloads just to read remark.
            val key = Regex(""""remark"\s*:\s*"((?:\\.|[^"\\])*)"""")
            return key.find(trimmed)?.groupValues?.getOrNull(1)
                ?.replace("\\n", "\n")
                ?.replace("\\\"", "\"")
        }
    }

    private val urls: List<String> = buildList {
        add(baseUrl)
        for (u in interpreterUrls) {
            if (u !in this) add(u)
        }
    }.ifEmpty { listOf(DEFAULT_INTERPRETER_URL) }

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var lastRequestEndMs: Long = 0L
    /** Sticky preferred mirror after a successful response (session-local). */
    private var preferredUrl: String = urls.first()

    /**
     * Fetch POI nodes matching the given OSM amenity tag values in the bounding box.
     * @param latitude Center latitude
     * @param longitude Center longitude
     * @param radiusKm Search radius in km
     * @param amenityValues OSM "amenity" tag values, e.g. "toilets", "drinking_water"
     * @param limit Max elements (Overpass may return more; we trim)
     */
    suspend fun queryNodes(
        latitude: Double,
        longitude: Double,
        radiusKm: Int = 5,
        amenityValues: Set<String>,
        limit: Int = 100
    ): List<OverpassElement> = queryNodesWithTagFilters(
        latitude, longitude, radiusKm,
        listOf("amenity" to amenityValues),
        limit
    )

    /**
     * Fetch POI nodes matching multiple OSM tag key/value filters (e.g. amenity + tourism).
     * Builds a union of node[key=value] for each (key, values) pair.
     */
    suspend fun queryNodesWithTagFilters(
        latitude: Double,
        longitude: Double,
        radiusKm: Int = 5,
        tagFilters: List<Pair<String, Set<String>>>,
        limit: Int = 100,
        minLat: Double? = null,
        maxLat: Double? = null,
        minLng: Double? = null,
        maxLng: Double? = null
    ): List<OverpassElement> {
        val flat = tagFilters.map { (key, values) -> values.map { v -> key to v } }.flatten()
        if (flat.isEmpty()) return emptyList()
        val bbox = if (minLat != null && maxLat != null && minLng != null && maxLng != null) {
            "$minLat,$minLng,$maxLat,$maxLng"
        } else {
            val deltaLat = radiusKm / 111.0
            val deltaLng = radiusKm / (111.0 * cos(latitude * PI / 180)).coerceAtLeast(0.01)
            val south = latitude - deltaLat
            val north = latitude + deltaLat
            val west = longitude - deltaLng
            val east = longitude + deltaLng
            "$south,$west,$north,$east"
        }
        val unionParts = flat.joinToString("\n") { (key, value) ->
            """  node["$key"="$value"]($bbox);"""
        }
        val query = """
            [out:json][timeout:25];
            (
            $unionParts
            );
            out body qt ${limit.coerceIn(1, 500)};
        """.trimIndent()
        return parseElements(executeQuery(query), nodesOnly = true)
    }

    /**
     * Fetch POI nodes and ways matching the given tag filters (e.g. amenity=truck_stop, highway=rest_area).
     * Ways are returned with a representative point (center). Use for categories that are often mapped as ways.
     */
    open suspend fun queryNodesAndWaysWithTagFilters(
        latitude: Double,
        longitude: Double,
        radiusKm: Int = 5,
        tagFilters: List<Pair<String, Set<String>>>,
        limit: Int = 100,
        minLat: Double? = null,
        maxLat: Double? = null,
        minLng: Double? = null,
        maxLng: Double? = null
    ): List<OverpassElement> {
        val flat = tagFilters.map { (key, values) -> values.map { v -> key to v } }.flatten()
        if (flat.isEmpty()) return emptyList()
        val bbox = if (minLat != null && maxLat != null && minLng != null && maxLng != null) {
            "$minLat,$minLng,$maxLat,$maxLng"
        } else {
            val deltaLat = radiusKm / 111.0
            val deltaLng = radiusKm / (111.0 * cos(latitude * PI / 180)).coerceAtLeast(0.01)
            val south = latitude - deltaLat
            val north = latitude + deltaLat
            val west = longitude - deltaLng
            val east = longitude + deltaLng
            "$south,$west,$north,$east"
        }
        val unionParts = flat.joinToString("\n") { (key, value) ->
            """  node["$key"="$value"]($bbox);  way["$key"="$value"]($bbox);"""
        }
        val query = """
            [out:json][timeout:25];
            (
            $unionParts
            );
            out center qt ${limit.coerceIn(1, 500)};
        """.trimIndent()
        return parseElements(executeQuery(query), nodesOnly = false)
    }

    /**
     * Fetch highway ways near a point for road-class map-matching (no full geometry).
     * Uses Overpass `around:` + `out center tags` so ways include a representative center.
     */
    open suspend fun queryHighwayWaysAround(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int = 40,
        limit: Int = 50,
    ): List<OverpassElement> {
        val r = radiusMeters.coerceIn(10, 200)
        val query = """
            [out:json][timeout:15];
            way(around:$r,$latitude,$longitude)["highway"];
            out center tags qt ${limit.coerceIn(1, 100)};
        """.trimIndent()
        return parseElements(executeQuery(query), nodesOnly = false)
    }

    /**
     * Fetch drivable road ways with line geometry (lat/lon points) in a bounding box.
     * Excludes non-drivable paths such as footways, cycleways, steps, etc.
     */
    open suspend fun queryDrivableRoadWaysInBbox(
        minLat: Double,
        minLon: Double,
        maxLat: Double,
        maxLon: Double,
        limit: Int = 500,
    ): List<OverpassWayGeom> {
        if (minLat >= maxLat || minLon >= maxLon || limit <= 0) return emptyList()
        val bbox = "$minLat,$minLon,$maxLat,$maxLon"
        val query = """
            [out:json][timeout:25];
            way["highway"]["highway"!~"^(footway|pedestrian|steps|path|cycleway|bridleway|proposed|construction|corridor|platform|raceway|bus_stop)$"]($bbox);
            out geom qt ${limit.coerceIn(1, 1000)};
        """.trimIndent()
        val jsonText = executeQuery(query)
        return parseWayGeometries(jsonText)
    }

    /**
     * Road ways (with geometry) within [radiusMeters] of a point, restricted to
     * [highwayRegex] (OSM `highway=*`). Unlike a bbox query, the radial filter plus the class
     * filter keep long (km) corridors from being cut by the result limit in dense areas.
     */
    open suspend fun queryRoadWaysAround(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int,
        highwayRegex: String,
        limit: Int = 400,
    ): List<OverpassWayGeom> {
        if (radiusMeters <= 0 || limit <= 0) return emptyList()
        val query = """
            [out:json][timeout:25];
            way(around:$radiusMeters,$latitude,$longitude)["highway"~"^($highwayRegex)$"];
            out geom qt ${limit.coerceIn(1, 1000)};
        """.trimIndent()
        return parseWayGeometries(executeQuery(query))
    }

    private fun parseWayGeometries(body: String): List<OverpassWayGeom> {
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["elements"]?.jsonArray ?: return emptyList()
        val ways = mutableListOf<OverpassWayGeom>()
        for (el in arr) {
            val obj = el.jsonObject
            val type = obj["type"]?.jsonPrimitive?.content ?: continue
            if (type != "way") continue
            val id = obj["id"]?.jsonPrimitive?.content?.toLongOrNull() ?: continue
            val tags = (obj["tags"] as? JsonObject)?.mapValues { (_, v) ->
                (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
            } ?: emptyMap()
            val geometry = obj["geometry"]?.jsonArray?.mapNotNull { pt ->
                val p = pt.jsonObject
                val lat = p["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                val lon = p["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                lat to lon
            }.orEmpty()
            if (geometry.size >= 2) {
                ways.add(OverpassWayGeom(id = id, tags = tags, points = geometry))
            }
        }
        return ways
    }

    /**
     * Speed cameras in a bbox plus enforcement relations (from/to node coords when available).
     * Also returns nearby highway ways with lightweight geometry endpoints for forward/backward.
     */
    open suspend fun querySpeedCamerasInBbox(
        minLat: Double,
        minLon: Double,
        maxLat: Double,
        maxLon: Double,
        limit: Int = 300,
    ): SpeedCameraOverpassBundle {
        if (minLat >= maxLat || minLon >= maxLon || limit <= 0) return SpeedCameraOverpassBundle()
        val bbox = "$minLat,$minLon,$maxLat,$maxLon"
        val query = """
            [out:json][timeout:25];
            (
              node["highway"="speed_camera"]($bbox);
            )->.cams;
            .cams out body;
            rel(bn.cams)["type"="enforcement"]->.enf;
            .enf out;
            node(r.enf)->.enfnodes;
            .enfnodes out body;
            way(around.cams:40)["highway"]->.ways;
            .ways out geom qt ${limit.coerceIn(1, 200)};
        """.trimIndent()
        return parseSpeedCameraBundle(executeQuery(query), limit)
    }

    /**
     * Public Overpass instances reject generic OkHttp/Ktor User-Agents with HTTP 406
     * (Apache "Not Acceptable"). Identify the app like Nominatim requests.
     *
     * Serializes requests, spaces them by [minIntervalMs], rotates across [urls] on
     * HTTP 429 / 5xx / network failure / disguised HTML or remark errors (host cooldown
     * via [RateLimitTracker]), and fails fast when every mirror is cooling down.
     */
    protected suspend fun executeQuery(query: String): String {
        val ordered = orderedUrls()
        if (ordered.none { !RateLimitTracker.isRateLimited(it) }) {
            val host = RateLimitTracker.extractHost(preferredUrl)
            throw NetworkException(429, RateLimitTracker.cooldownMessage(host))
        }
        return mutex.withLock {
            var lastError: NetworkException? = null
            for (url in orderedUrls()) {
                if (RateLimitTracker.isRateLimited(url)) continue
                maybeDelayForMinInterval()
                val response = try {
                    client.submitForm(
                        url = url,
                        formParameters = Parameters.build {
                            append("data", query)
                        }
                    ) {
                        header(HttpHeaders.UserAgent, OVERPASS_USER_AGENT)
                        header(HttpHeaders.Accept, "*/*")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    RateLimitTracker.recordRateLimit(
                        url,
                        defaultCooldownMs = DEFAULT_SERVER_ERROR_COOLDOWN_MS,
                        responseBody = e.message,
                    )
                    lastError = NetworkException(
                        503,
                        "Overpass network error on ${RateLimitTracker.extractHost(url)}: ${e.message}",
                    )
                    null
                }.also {
                    lastRequestEndMs = System.currentTimeMillis()
                }
                if (response == null) continue
                val body = response.bodyAsText()
                val code = response.status.value
                if (code == 200) {
                    when {
                        isHtmlErrorBody(body) -> {
                            RateLimitTracker.recordRateLimit(
                                url,
                                defaultCooldownMs = DEFAULT_SERVER_ERROR_COOLDOWN_MS,
                                responseBody = body.take(500),
                            )
                            lastError = NetworkException(
                                502,
                                "Overpass returned HTML error page: ${body.take(200)}",
                            )
                        }
                        hasErrorRemark(body) -> {
                            RateLimitTracker.recordRateLimit(
                                url,
                                defaultCooldownMs = DEFAULT_SERVER_ERROR_COOLDOWN_MS,
                                responseBody = body.take(500),
                            )
                            lastError = NetworkException(
                                504,
                                "Overpass remark error: ${extractRemark(body) ?: body.take(200)}",
                            )
                        }
                        else -> {
                            preferredUrl = url
                            return@withLock body
                        }
                    }
                    continue
                }
                val retryAfter = response.headers[HttpHeaders.RetryAfter]
                when (code) {
                    429 -> {
                        RateLimitTracker.recordRateLimit(
                            url,
                            retryAfterHeader = retryAfter,
                            defaultCooldownMs = DEFAULT_RATE_LIMIT_COOLDOWN_MS,
                            responseBody = body,
                        )
                        lastError = NetworkException(code, "Overpass API error: ${body.take(500)}")
                    }
                    502, 503, 504 -> {
                        RateLimitTracker.recordRateLimit(
                            url,
                            retryAfterHeader = retryAfter,
                            defaultCooldownMs = DEFAULT_SERVER_ERROR_COOLDOWN_MS,
                            responseBody = body,
                        )
                        lastError = NetworkException(code, "Overpass API error: ${body.take(500)}")
                    }
                    else -> {
                        throw NetworkException(code, "Overpass API error: ${body.take(500)}")
                    }
                }
            }
            throw lastError
                ?: NetworkException(429, RateLimitTracker.cooldownMessage(preferredUrl))
        }
    }

    /** Preferred mirror first, then the rest of [urls] (deduped). */
    private fun orderedUrls(): List<String> = buildList {
        add(preferredUrl)
        for (u in urls) {
            if (u !in this) add(u)
        }
    }

    private suspend fun maybeDelayForMinInterval() {
        if (minIntervalMs <= 0L || lastRequestEndMs <= 0L) return
        val waitMs = lastRequestEndMs + minIntervalMs - System.currentTimeMillis()
        if (waitMs > 0L) delay(waitMs)
    }

    private fun parseSpeedCameraBundle(body: String, limit: Int): SpeedCameraOverpassBundle {
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["elements"]?.jsonArray ?: return SpeedCameraOverpassBundle()
        val nodes = mutableMapOf<Long, OverpassElement>()
        val cameras = mutableListOf<OverpassElement>()
        val ways = mutableListOf<OverpassWayGeom>()
        val relations = mutableListOf<OverpassEnforcementRelation>()

        for (el in arr) {
            val obj = el.jsonObject
            val type = obj["type"]?.jsonPrimitive?.content ?: continue
            val id = obj["id"]?.jsonPrimitive?.content?.toLongOrNull() ?: continue
            val tags = (obj["tags"] as? JsonObject)?.mapValues { (_, v) ->
                (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
            } ?: emptyMap()
            when (type) {
                "node" -> {
                    val lat = obj["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: continue
                    val lon = obj["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: continue
                    val node = OverpassElement(id = id, lat = lat, lon = lon, tags = tags)
                    nodes[id] = node
                    if (tags["highway"] == "speed_camera") {
                        cameras.add(node)
                    }
                }
                "way" -> {
                    val geometry = obj["geometry"]?.jsonArray?.mapNotNull { pt ->
                        val p = pt.jsonObject
                        val lat = p["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                        val lon = p["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                        lat to lon
                    }.orEmpty()
                    if (geometry.size >= 2) {
                        ways.add(OverpassWayGeom(id = id, tags = tags, points = geometry))
                    }
                }
                "relation" -> {
                    if (tags["type"] != "enforcement") continue
                    val members = obj["members"]?.jsonArray?.mapNotNull { m ->
                        val mo = m.jsonObject
                        val role = mo["role"]?.jsonPrimitive?.content.orEmpty()
                        val ref = mo["ref"]?.jsonPrimitive?.content?.toLongOrNull() ?: return@mapNotNull null
                        val mType = mo["type"]?.jsonPrimitive?.content.orEmpty()
                        OverpassRelationMember(type = mType, ref = ref, role = role)
                    }.orEmpty()
                    relations.add(OverpassEnforcementRelation(id = id, tags = tags, members = members))
                }
            }
        }

        return SpeedCameraOverpassBundle(
            cameras = cameras.take(limit),
            nodesById = nodes,
            ways = ways,
            enforcementRelations = relations,
        )
    }

    private fun parseElements(body: String, nodesOnly: Boolean = true): List<OverpassElement> {
        val root = json.parseToJsonElement(body).jsonObject
        val elements = root["elements"] ?: return emptyList()
        val arr = elements.jsonArray
        return arr.mapNotNull { el ->
            val obj = el.jsonObject
            val type = obj["type"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.content?.toLongOrNull() ?: return@mapNotNull null
            val tags = (obj["tags"] as? JsonObject)?.mapValues { (_, v) -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "" } ?: emptyMap()
            when (type) {
                "node" -> {
                    val lat = obj["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                    val lon = obj["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
                    OverpassElement(id = id, lat = lat, lon = lon, tags = tags)
                }
                "way" -> if (nodesOnly) null else {
                    val center = obj["center"]?.jsonObject
                    val lat = center?.get("lat")?.jsonPrimitive?.content?.toDoubleOrNull()
                    val lon = center?.get("lon")?.jsonPrimitive?.content?.toDoubleOrNull()
                    val (wayLat, wayLon) = when {
                        lat != null && lon != null -> lat to lon
                        else -> obj["bounds"]?.jsonObject?.let { b ->
                            val minLat = b["minlat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@let null
                            val maxLat = b["maxlat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@let null
                            val minLon = b["minlon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@let null
                            val maxLon = b["maxlon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@let null
                            (minLat + maxLat) / 2.0 to (minLon + maxLon) / 2.0
                        } ?: return@mapNotNull null
                    }
                    OverpassElement(id = id, lat = wayLat, lon = wayLon, tags = tags)
                }
                else -> null
            }
        }
    }
}

data class OverpassRelationMember(
    val type: String,
    val ref: Long,
    val role: String,
)

data class OverpassEnforcementRelation(
    val id: Long,
    val tags: Map<String, String>,
    val members: List<OverpassRelationMember>,
)

data class OverpassWayGeom(
    val id: Long,
    val tags: Map<String, String>,
    val points: List<Pair<Double, Double>>,
) {
    fun bearingDegrees(): Double? {
        if (points.size < 2) return null
        val (lat1, lon1) = points.first()
        val (lat2, lon2) = points.last()
        return fr.geoking.gaston.aac.DangerZoneEvaluator.calculateBearing(lat1, lon1, lat2, lon2)
    }

    fun center(): Pair<Double, Double> {
        val lat = points.map { it.first }.average()
        val lon = points.map { it.second }.average()
        return lat to lon
    }
}

data class SpeedCameraOverpassBundle(
    val cameras: List<OverpassElement> = emptyList(),
    val nodesById: Map<Long, OverpassElement> = emptyMap(),
    val ways: List<OverpassWayGeom> = emptyList(),
    val enforcementRelations: List<OverpassEnforcementRelation> = emptyList(),
)

data class OverpassElement(
    val id: Long,
    val lat: Double,
    val lon: Double,
    val tags: Map<String, String>
) {
    fun amenity(): String? = tags["amenity"]
    fun tourism(): String? = tags["tourism"]
    fun highway(): String? = tags["highway"]
    fun name(lang: String? = null): String? = lang?.let { tags["name:$it"] } ?: tags["name"]
    fun street(): String? = tags["addr:street"] ?: tags["street"]
    fun address(): String? {
        val st = street()
        val house = tags["addr:housenumber"] ?: tags["housenumber"]
        val postcode = tags["addr:postcode"] ?: tags["postcode"]
        val city = tags["addr:city"] ?: tags["addr:place"] ?: tags["city"] ?: tags["place"]
        val suburb = tags["addr:suburb"] ?: tags["suburb"]

        val streetPart = st?.let { house?.let { h -> "$h $it" } ?: it }
        val cityPart = listOfNotNull(postcode, city).joinToString(" ").ifBlank { null }

        return listOfNotNull(streetPart, suburb, cityPart)
            .filter { it.isNotBlank() }
            .joinToString(", ")
            .ifBlank { tags["address"] }
    }
    fun openingHours(): String? = tags["opening_hours"]
    fun cuisine(lang: String? = null): String? = lang?.let { tags["cuisine:$it"] } ?: tags["cuisine"]
    fun brand(lang: String? = null): String? = lang?.let { tags["brand:$it"] } ?: tags["brand"]
    fun operator(lang: String? = null): String? = lang?.let { tags["operator:$it"] } ?: tags["operator"]
}
