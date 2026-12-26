package fr.geoking.gaston.api.datagouv

import fr.geoking.gaston.poi.genericStationName
import fr.geoking.gaston.shared.network.NetworkException
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Safely get results as a list; API may return results as array or single object. */
private fun prixCarburantResultsAsList(obj: JsonObject): List<JsonElement> {
    val results = obj["results"] ?: return emptyList()
    return when (results) {
        is JsonArray -> results
        is JsonObject -> listOf(results)
        else -> emptyList()
    }
}

/**
 * Client for French fuel price open data from the information system behind
 * [prix-carburants.gouv.fr](https://www.prix-carburants.gouv.fr/) (DGCCRF).
 *
 * Programmatic access is via the Explore API on [data.economie.gouv.fr](https://data.economie.gouv.fr),
 * dataset **Prix des carburants en France – Flux instantané v2**
 * (`prix-des-carburants-en-france-flux-instantane-v2`). The feed is refreshed about every 10 minutes.
 * Bulk ZIP mirrors (same system): [donnees.roulez-eco.fr](https://donnees.roulez-eco.fr/opendata/instantane).
 *
 * [data.gouv.fr](https://www.data.gouv.fr) lists and links this dataset but API requests are served from
 * `data.economie.gouv.fr`, not from the prix-carburants website hostname. Licence: Open Licence 2.0 (Etalab).
 */
class DataGouvPrixCarburantClient(
    private val client: HttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Fetches gas stations (points de vente) within [radiusKm] of (latitude, longitude).
     * Uses the Explore API records endpoint with a distance filter.
     */
    /**
     * Fetches a single gas station by its ID (point de vente ID).
     */
    suspend fun getStationById(id: String): DataGouvPrixCarburantStation? {
        val where = "id=${id.encodeURLParameter()}"
        val url = "$baseUrl/records?where=$where&limit=1"

        val response = client.get(url)
        val body = response.bodyAsText()
        if (response.status.value != 200) {
            throw NetworkException(response.status.value, "Prix carburants API error: $body")
        }
        return parseRecords(body).firstOrNull()
    }

    suspend fun getStations(
        latitude: Double,
        longitude: Double,
        radiusKm: Int = 10,
        limit: Int = 100
    ): List<DataGouvPrixCarburantStation> {
        val effectiveLimit = limit.coerceIn(1, 100)
        val where = "within_distance(geom, geom'POINT($longitude $latitude)', ${radiusKm}km)"
        val encodedWhere = where.encodeURLParameter()
        val url = "$baseUrl/records?where=$encodedWhere&limit=$effectiveLimit"

        val response = client.get(url)
        val body = response.bodyAsText()
        if (response.status.value != 200) {
            throw NetworkException(response.status.value, "Prix carburants API error: $body")
        }
        return parseRecords(body)
    }

    internal fun parseRecords(body: String): List<DataGouvPrixCarburantStation> {
        val element = json.parseToJsonElement(body)
        val obj = element.jsonObject
        val results = prixCarburantResultsAsList(obj)
        val stations = mutableMapOf<String, DataGouvPrixCarburantStation>()
        for (item in results) {
            val record = item as? JsonObject ?: continue
            parseStationFromRecord(record)?.let { station ->
                stations[station.id] = stations[station.id]?.let { existing ->
                    existing.copy(
                        fuels = (existing.fuels + station.fuels).distinctBy { it.name }
                    )
                } ?: station
            }
        }
        return stations.values.toList()
    }

    internal fun parseStationFromRecord(record: JsonObject): DataGouvPrixCarburantStation? {
        val id = record["id"]?.jsonPrimitive?.contentOrNull
            ?: record["id_"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val (lat, lng) = parseGeo(record) ?: return null
        val adresse = record["adresse"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val ville = record["ville"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val cp = record["cp"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val address = listOf(adresse, cp, ville).filter { it.isNotBlank() }.joinToString(", ")
        val pop = record["pop"]?.jsonPrimitive?.contentOrNull
        // pop A/R is highway vs road — never invent a fake marque ("Autoroute"/"Route"):
        // that blocked GasAPI brand merge and supermarket enrich for months in Room.
        val brand = record["marque"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
        val name = record["nom"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: record["name"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: brand
            ?: genericStationName(ville.takeIf { it.isNotBlank() })
        val fuels = parseFuels(record)
        val isOnHighway = pop == "A"
        return DataGouvPrixCarburantStation(
            id = id,
            name = name.ifBlank { genericStationName(ville.takeIf { it.isNotBlank() }) },
            address = address.ifBlank { "$cp $ville" },
            latitude = lat,
            longitude = lng,
            brand = brand,
            fuels = fuels,
            isOnHighway = isOnHighway
        )
    }

    private data class RuptureInfo(
        val type: String? = null,
        val start: String? = null
    )

    /** Matches API values `definitive` / `définitive` (accented). */
    private fun isDefinitiveShortage(type: String?): Boolean {
        if (type.isNullOrBlank()) return false
        val n = type.lowercase()
        return n.contains("def") || n.contains("déf")
    }

    private fun parseRuptures(record: JsonObject): Map<String, RuptureInfo> {
        val ruptures = mutableMapOf<String, RuptureInfo>()

        val tempValue = record["carburants_rupture_temporaire"]?.jsonPrimitive?.contentOrNull
        if (!tempValue.isNullOrBlank()) {
            tempValue.split(";").forEach { name ->
                if (name.isNotBlank()) {
                    ruptures[name.trim().lowercase()] = RuptureInfo(type = "temporaire")
                }
            }
        }

        val defValue = record["carburants_rupture_definitive"]?.jsonPrimitive?.contentOrNull
        if (!defValue.isNullOrBlank()) {
            defValue.split(";").forEach { name ->
                if (name.isNotBlank()) {
                    ruptures[name.trim().lowercase()] = RuptureInfo(type = "définitive")
                }
            }
        }

        val ruptureElement = record["rupture"]
        val ruptureArray = try {
            when {
                ruptureElement is kotlinx.serialization.json.JsonPrimitive && ruptureElement.content.startsWith("[") ->
                    json.parseToJsonElement(ruptureElement.content).jsonArray
                ruptureElement is JsonArray -> ruptureElement
                else -> null
            }
        } catch (e: Exception) {
            null
        }

        if (ruptureArray != null) {
            for (item in ruptureArray) {
                val obj = item as? JsonObject ?: continue
                val nom = obj["nom"]?.jsonPrimitive?.contentOrNull
                    ?: obj["@nom"]?.jsonPrimitive?.contentOrNull
                    ?: obj["name"]?.jsonPrimitive?.contentOrNull
                    ?: continue
                val fin = obj["fin"]?.jsonPrimitive?.contentOrNull
                    ?: obj["@fin"]?.jsonPrimitive?.contentOrNull
                val debut = obj["debut"]?.jsonPrimitive?.contentOrNull
                    ?: obj["@debut"]?.jsonPrimitive?.contentOrNull
                    ?: obj["start"]?.jsonPrimitive?.contentOrNull
                val type = obj["type"]?.jsonPrimitive?.contentOrNull
                    ?: obj["@type"]?.jsonPrimitive?.contentOrNull
                if (fin.isNullOrBlank()) {
                    val key = nom.trim().lowercase()
                    val existing = ruptures[key]
                    ruptures[key] = RuptureInfo(
                        type = type ?: existing?.type,
                        start = debut ?: existing?.start
                    )
                }
            }
        }

        listOf(
            "gazole" to "Gazole",
            "sp95" to "SP95",
            "sp98" to "SP98",
            "e10" to "E10",
            "e85" to "E85",
            "gplc" to "GPLc"
        ).forEach { (prefix, fuelName) ->
            val ruptureType = record["${prefix}_rupture_type"]?.jsonPrimitive?.contentOrNull
            val ruptureDebut = record["${prefix}_rupture_debut"]?.jsonPrimitive?.contentOrNull
            if (!ruptureType.isNullOrBlank() || !ruptureDebut.isNullOrBlank()) {
                val key = fuelName.lowercase()
                val existing = ruptures[key]
                ruptures[key] = RuptureInfo(
                    type = ruptureType ?: existing?.type,
                    start = ruptureDebut ?: existing?.start
                )
            }
        }

        return ruptures
    }

    internal fun parseGeo(record: JsonObject): Pair<Double, Double>? {
        val latRaw = record["latitude"]?.jsonPrimitive?.contentOrNull
        val lngRaw = record["longitude"]?.jsonPrimitive?.contentOrNull
        if (latRaw != null && lngRaw != null) {
            val lat = parseEconomyDegree(latRaw)
            val lng = parseEconomyDegree(lngRaw)
            if (lat != null && lng != null) return Pair(lat, lng)
        }
        val geo = record["geom"]?.jsonObject
            ?: record["geolocation"]?.jsonObject
            ?: record["coordonnees_geo"]?.jsonObject
        if (geo != null) {
            val coords = geo["coordinates"]?.jsonArray
            if (coords != null && coords.size >= 2) {
                val lng2 = coords[0].jsonPrimitive.contentOrNull?.toDoubleOrNull()
                val lat2 = coords[1].jsonPrimitive.contentOrNull?.toDoubleOrNull()
                if (lat2 != null && lng2 != null) return Pair(lat2, lng2)
            }
            val latVal = geo["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            val lonVal = geo["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                ?: geo["lng"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            if (latVal != null && lonVal != null) return Pair(latVal, lonVal)
        }
        return null
    }

    /**
     * data.economie.gouv.fr sometimes returns latitude/longitude as fixed-point integers
     * scaled by 1e5 (e.g. 4886205 → 48.86205) instead of decimal degrees.
     */
    private fun parseEconomyDegree(raw: String): Double? {
        val d = raw.toDoubleOrNull() ?: return null
        return if (kotlin.math.abs(d) > 1000.0) d / 100_000.0 else d
    }

    private fun parseFuels(record: JsonObject): List<DataGouvPrixCarburantFuelPrice> {
        val ruptures = parseRuptures(record)
        val list = mutableListOf<DataGouvPrixCarburantFuelPrice>()
        val prixElement = record["prix"]
        val prixArray = try {
            when {
                prixElement is kotlinx.serialization.json.JsonPrimitive && prixElement.content.startsWith("[") ->
                    json.parseToJsonElement(prixElement.content).jsonArray
                prixElement is JsonArray -> prixElement
                else -> null
            }
        } catch (e: Exception) {
            null
        }

        if (prixArray != null) {
            for (p in prixArray) {
                val obj = p as? JsonObject ?: continue
                val nom = obj["nom"]?.jsonPrimitive?.contentOrNull
                    ?: obj["@nom"]?.jsonPrimitive?.contentOrNull
                    ?: obj["name"]?.jsonPrimitive?.contentOrNull
                    ?: continue
                val raw = obj["valeur"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                    ?: obj["@valeur"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                    ?: obj["value"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                val maj = obj["maj"]?.jsonPrimitive?.contentOrNull
                    ?: obj["@maj"]?.jsonPrimitive?.contentOrNull
                val normKey = nom.trim().lowercase()
                val ruptureInfo = ruptures[normKey]
                val isRupture = normKey in ruptures
                if (raw != null) {
                    list.add(DataGouvPrixCarburantFuelPrice(
                        name = nom,
                        priceEur = raw,
                        updatedAt = maj,
                        outOfStock = isRupture,
                        shortageType = ruptureInfo?.type,
                        shortageStart = ruptureInfo?.start
                    ))
                }
            }
        }

        // data.economie.gouv.fr Explore v2.1 (flux instantané v2) provides individual fuel fields
        listOf(
            "gazole" to "Gazole",
            "sp95" to "SP95",
            "sp98" to "SP98",
            "e10" to "E10",
            "e85" to "E85",
            "gplc" to "GPLc"
        ).forEach { (fieldPrefix, fuelName) ->
            val price = record["${fieldPrefix}_prix"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            val maj = record["${fieldPrefix}_maj"]?.jsonPrimitive?.contentOrNull
            val normKey = fuelName.lowercase()
            val ruptureInfo = ruptures[normKey]
            val isRupture = normKey in ruptures
            if (price != null && list.none { it.name.equals(fuelName, ignoreCase = true) }) {
                list.add(DataGouvPrixCarburantFuelPrice(
                    name = fuelName,
                    priceEur = price,
                    updatedAt = maj,
                    outOfStock = isRupture,
                    shortageType = ruptureInfo?.type,
                    shortageStart = ruptureInfo?.start
                ))
            }
        }

        val singleNom = record["prix_nom"]?.jsonPrimitive?.contentOrNull
        val singleVal = record["prix_valeur"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
        val singleMaj = record["prix_maj"]?.jsonPrimitive?.contentOrNull
        if (singleNom != null && singleVal != null) {
            val exists = list.any { it.name == singleNom }
            if (!exists) {
                val normKey = singleNom.trim().lowercase()
                val ruptureInfo = ruptures[normKey]
                val isRupture = normKey in ruptures
                list.add(DataGouvPrixCarburantFuelPrice(
                    name = singleNom,
                    priceEur = singleVal,
                    updatedAt = singleMaj,
                    outOfStock = isRupture,
                    shortageType = ruptureInfo?.type,
                    shortageStart = ruptureInfo?.start
                ))
            }
        }

        // Synthesize temporary shortages even when the feed has no price row.
        // Skip definitive ruptures without a price: those are permanently discontinued
        // fuels (often years old, e.g. SP95 since 2022) and should not appear as OOS.
        val knownFuelNames = mapOf(
            "gazole" to "Gazole",
            "sp95" to "SP95",
            "sp98" to "SP98",
            "e10" to "E10",
            "e85" to "E85",
            "gplc" to "GPLc",
            "gpl" to "GPLc"
        )
        for ((key, ruptureInfo) in ruptures) {
            if (isDefinitiveShortage(ruptureInfo.type)) continue
            val displayName = knownFuelNames[key] ?: key.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            if (list.none { it.name.equals(displayName, ignoreCase = true) || it.name.trim().lowercase() == key }) {
                list.add(
                    DataGouvPrixCarburantFuelPrice(
                        name = displayName,
                        priceEur = 0.0,
                        updatedAt = null,
                        outOfStock = true,
                        shortageType = ruptureInfo.type,
                        shortageStart = ruptureInfo.start
                    )
                )
            }
        }

        return list
    }

    /**
     * Fetches national fuel price averages for France.
     * Uses a broad query (no location filter) and aggregates results by fuel type.
     * Note: data.economie.gouv.fr does not provide a direct 'national average' record in this dataset,
     * so we sample a large number of records to estimate it.
     */
    suspend fun getNationalAverages(limit: Int = 100): Map<String, Double> {
        val url = "$baseUrl/records?limit=$limit"
        val response = client.get(url)
        val body = response.bodyAsText()
        if (response.status.value != 200) {
            throw NetworkException(response.status.value, "Prix carburants API error: $body")
        }

        val stations = parseRecords(body)
        val fuelPrices = mutableMapOf<String, MutableList<Double>>()
        for (station in stations) {
            for (fuel in station.fuels) {
                fuelPrices.getOrPut(fuel.name.lowercase()) { mutableListOf() }.add(fuel.priceEur)
            }
        }

        return fuelPrices.mapValues { it.value.average() }
    }

    companion object {
        const val DEFAULT_BASE_URL =
            "https://data.economie.gouv.fr/api/explore/v2.1/catalog/datasets/prix-des-carburants-en-france-flux-instantane-v2"
    }
}

@Serializable
data class DataGouvPrixCarburantStation(
    val id: String,
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val brand: String? = null,
    val fuels: List<DataGouvPrixCarburantFuelPrice> = emptyList(),
    val isOnHighway: Boolean = false
)

@Serializable
data class DataGouvPrixCarburantFuelPrice(
    val name: String,
    val priceEur: Double,
    val updatedAt: String? = null,
    val outOfStock: Boolean = false,
    val shortageType: String? = null,
    val shortageStart: String? = null
)
