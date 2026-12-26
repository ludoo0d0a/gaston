package fr.geoking.gaston.poi

import android.util.Log
import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.StationMapFilters
import fr.geoking.gaston.effectiveProviders
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.isOtherModeActive
import fr.geoking.gaston.VehicleType
import fr.geoking.gaston.feature.network.BulkFileNetworkAccess
import fr.geoking.gaston.parking.ParkingRegion
import fr.geoking.gaston.api.openvan.OpenVanCampClient
import fr.geoking.gaston.api.openvan.OpenVanCampProvider
import fr.geoking.gaston.persistence.OsmFuelEnrichRegionDao
import fr.geoking.gaston.persistence.OsmFuelEnrichRegionEntity
import fr.geoking.gaston.persistence.PoiCacheDao
import fr.geoking.gaston.persistence.PoiCacheEntity
import fr.geoking.gaston.persistence.SupermarketEnrichRegionDao
import fr.geoking.gaston.persistence.SupermarketEnrichRegionEntity
import fr.geoking.gaston.api.gas.GasApiAmenities
import fr.geoking.gaston.poi.PoiMerger
import fr.geoking.gaston.repository.StationPriceHistoryRepository
import fr.geoking.gaston.shared.location.haversineKm
import fr.geoking.gaston.shared.location.approxDistanceKm
import fr.geoking.gaston.shared.logging.ProviderTraceEntry
import fr.geoking.gaston.shared.logging.ProviderTracePhase
import fr.geoking.gaston.shared.logging.ProviderTraceStore
import fr.geoking.gaston.shared.network.NetworkService
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.awaitAll

/**
 * Delegates to the currently selected [PoiProvider] (Routex, DataGouv fuel, …). Etalab / GasApi stay wired for tests;
 * user selection is sanitized to DataGouv in [SettingsManager].
 * based on [SettingsManager.settings].selectedPoiProvider.
 */
class SelectorPoiProvider(
    private val routex: PoiProvider,
    private val dataGouvPrixCarburant: PoiProvider,
    private val gasApi: PoiProvider,
    private val dataGouv: PoiProvider,
    private val ukCma: PoiProvider,
    private val italyMimit: PoiProvider,
    private val sloveniaGorivaSi: PoiProvider,
    private val norwayDrivstoffAppen: PoiProvider,
    private val swedenDrivstoffAppen: PoiProvider,
    private val portugalDgeg: PoiProvider,
    private val netherlandsAnwb: PoiProvider,
    private val denmarkFuelpricesDk: PoiProvider,
    private val fuelo: PoiProvider,
    private val australiaNswFuelCheck: PoiProvider,
    private val australiaFuelWatch: PoiProvider,
    private val australiaPetrolSpy: PoiProvider,
    private val switzerlandComparis: PoiProvider,
    private val croatiaMzoe: PoiProvider,
    private val finlandPolttoaine: PoiProvider,
    private val greeceFuelGr: PoiProvider,
    private val irelandPickAPump: PoiProvider,
    private val moldovaAnre: PoiProvider,
    private val romaniaPeco: PoiProvider,
    private val serbiaNis: PoiProvider,
    private val mexicoCre: PoiProvider,
    private val argentinaEnergia: PoiProvider,
    private val dataGouvElec: PoiProvider,
    private val qualiCharge: PoiProvider,
    private val gireve: PoiProvider,
    private val atlante: PoiProvider,
    private val freshmile: PoiProvider,
    private val openChargeMap: PoiProvider,
    private val chargy: PoiProvider,
    private val charGyUk: PoiProvider,
    private val fastned: PoiProvider,
    private val dkv: PoiProvider,
    private val ecoMovement: PoiProvider,
    private val openVanCamp: PoiProvider,
    private val spainMinetur: PoiProvider,
    private val germanyTankerkoenig: PoiProvider,
    private val austriaEControl: PoiProvider,
    private val belgiumOfficial: PoiProvider,
    private val usaEia: PoiProvider,
    private val franceRadars: PoiProvider,
    private val lufopOpenSpeedCam: PoiProvider,
    private val luxembourgRadars: PoiProvider,
    private val openMeteoWeather: PoiProvider,
    private val openVanCampClient: OpenVanCampClient,
    private val overpass: PoiProvider,
    private val dataGouvCamping: PoiProvider?,
    private val poiCacheDao: PoiCacheDao,
    private val supermarketEnrichRegionDao: SupermarketEnrichRegionDao,
    private val osmFuelEnrichRegionDao: OsmFuelEnrichRegionDao,
    private val settingsManager: SettingsManager,
    private val networkService: NetworkService,
    private val historyRepo: StationPriceHistoryRepository? = null,
    /** When true (no Lufop API key), inject Overpass for Radar amenity fetches. */
    private val useOsmRadarsFallback: Boolean = false,
    /** OSM direction enrich for Lufop/LU map radar pins (triangles / sense). */
    private val radarOsmEnricher: fr.geoking.gaston.aac.RadarOsmEnricher? = null,
) : PoiProvider, CoroutineScope {

    override val coroutineContext = SupervisorJob() + Dispatchers.IO

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val hybridProvider by lazy { HybridPoiProvider(dataGouv, dataGouvElec) }

    private val cachedPois = mutableMapOf<String, Poi>()
    private val poiSeenAtMs = mutableMapOf<String, Long>()
    private val loadedRegions = mutableListOf<LoadedPoiRegion>()
    /** Overpass supermarchés fetched only for brand enrich — never shown unless amenity is on. */
    private val supermarketEnrichCache = mutableMapOf<String, Poi>()
    private val supermarketEnrichRegions = mutableListOf<LoadedPoiRegion>()
    /** Overpass amenity=fuel zone cache for on-demand gas detail enrich (one query per geo zone). */
    private val osmFuelEnrichCache = mutableMapOf<String, Poi>()
    private val osmFuelEnrichRegions = mutableListOf<LoadedPoiRegion>()
    private var lastCacheKey: String? = null
    private var lastCleanupAtMs: Long = 0
    private val cacheLock = Any()
    private val flowMutex = Mutex()
    private val supermarketEnrichFetchMutex = Mutex()
    private val supermarketEnrichInFlight = mutableMapOf<String, Deferred<List<Poi>>>()
    private val osmFuelEnrichFetchMutex = Mutex()
    private val osmFuelEnrichInFlight = mutableMapOf<String, Deferred<List<Poi>>>()
    @Volatile private var mergeVersionChecked = false

    /**
     * One-shot: when [PoiMergeVersion] advances, drop Room + memory POI caches so
     * stale brands / unmerged dual-feed rows do not survive for [POI_CACHE_DISK_RETENTION_MS].
     */
    private suspend fun invalidateCachesIfMergeVersionBumped() {
        if (mergeVersionChecked) return
        mergeVersionChecked = true
        if (!settingsManager.needsPoiMergeVersionBump()) return
        Log.i(
            "SelectorPoiProvider",
            "POI merge version → ${PoiMergeVersion.CURRENT}; clearing memory + Room poi caches",
        )
        clearCache()
        settingsManager.markPoiMergeVersionCurrent()
    }

    private fun getCountryCodes(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        hasViewport: Boolean
    ): List<String> {
        return if (hasViewport) {
            val latDelta = radiusKm / 111.0
            val lonDelta = radiusKm / (111.0 * cos(latitude * PI / 180.0))
            val latMin = latitude - latDelta
            val latMax = latitude + latDelta
            val lonMin = longitude - lonDelta
            val lonMax = longitude + lonDelta

            val allIn = ParkingRegion.allInViewport(latMin, latMax, lonMin, lonMax)

            // If any region fully contains this viewport, pick the most specific one.
            val containing = allIn.firstOrNull { r ->
                latMin >= r.latMin && latMax <= r.latMax &&
                        lonMin >= r.lonMin && lonMax <= r.lonMax
            }
            if (containing != null) return listOf(containing.countryCode)

            allIn.map { it.countryCode }
        } else {
            listOfNotNull(ParkingRegion.containing(latitude, longitude)?.countryCode)
        }
    }

    /** Drops bulk-file providers when Settings → Wi‑Fi only is on and the device is not on Wi‑Fi. */
    private fun applyBulkFileNetworkPolicy(providers: Set<PoiProviderType>): Set<PoiProviderType> {
        val settings = settingsManager.settings.value
        val networkType = networkService.status.value.networkType
        if (BulkFileNetworkAccess.allowFetch(settings, networkType)) return providers
        return providers.filterNot { it.isBulkFileDownload }.toSet()
    }

    private fun resolveEffectiveProviders(
        settings: AppSettings,
        isoCountries: List<String>,
    ): Set<PoiProviderType> {
        val raw = try {
            settings.effectiveProviders(countryCodes = isoCountries)
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to resolve providers from settings", e)
            settings.selectedPoiProviders
        }
        return applyBulkFileNetworkPolicy(raw)
    }

    /**
     * When the danger-zone / speed_camera amenity is requested, always query
     * [PoiProviderType.LufopOpenSpeedCam], [PoiProviderType.LuxembourgRadars], and
     * Overpass `highway=speed_camera` (map pins). [radarOsmEnricher] still refines Lufop direction.
     */
    private fun withRadarProvidersForAmenity(
        providers: Set<PoiProviderType>,
        categories: Set<PoiCategory>,
        isoCountries: List<String>,
        latitude: Double,
        longitude: Double,
    ): Set<PoiProviderType> {
        if (!FeatureFlag.RADAR || PoiCategory.Radar !in categories) return providers
        // Active map radar feeds (+ Overpass OSM). FranceRadars stays opt-in via Sources.
        val radarSources = setOf(
            PoiProviderType.LufopOpenSpeedCam,
            PoiProviderType.LuxembourgRadars,
            PoiProviderType.Overpass,
        )
        return applyBulkFileNetworkPolicy(providers + radarSources)
    }

    /** When the weather amenity is requested, always query Open-Meteo weather grid. */
    private fun withWeatherProvidersForAmenity(
        providers: Set<PoiProviderType>,
        categories: Set<PoiCategory>,
    ): Set<PoiProviderType> {
        if (PoiCategory.Weather !in categories) return providers
        return applyBulkFileNetworkPolicy(providers + PoiProviderType.OpenMeteoWeather)
    }

    /**
     * Categories each provider should fetch for this search.
     * Radar amenity queries both Lufop and Overpass; [RadarPoiMerger] dedupes pins.
     */
    private fun buildProviderCategories(
        providersToFetch: Set<PoiProviderType>,
        categoriesToFetch: Set<PoiCategory>,
        coverage: PoiCoverageResult,
    ): Map<PoiProviderType, Set<PoiCategory>> {
        return providersToFetch.associateWith { providerType ->
            if (coverage.geoCovered) {
                if (providerType in coverage.missingProviders) {
                    categoriesToFetch.intersect(getProvider(providerType).supportedCategories())
                } else {
                    coverage.missingCategories.intersect(getProvider(providerType).supportedCategories())
                }
            } else {
                categoriesToFetch.intersect(getProvider(providerType).supportedCategories())
            }
        }.filterValues { it.isNotEmpty() }
    }

    private fun getProvider(type: PoiProviderType): PoiProvider = when (type) {
        PoiProviderType.Routex -> routex
        PoiProviderType.Etalab -> dataGouvPrixCarburant
        PoiProviderType.GasApi -> gasApi
        PoiProviderType.DataGouvPrixQuotidien -> dataGouv
        PoiProviderType.UkCma -> ukCma
        PoiProviderType.ItalyMimit -> italyMimit
        PoiProviderType.SloveniaGorivaSi -> sloveniaGorivaSi
        PoiProviderType.NorwayDrivstoffAppen -> norwayDrivstoffAppen
        PoiProviderType.SwedenDrivstoffAppen -> swedenDrivstoffAppen
        PoiProviderType.PortugalDgeg -> portugalDgeg
        PoiProviderType.NetherlandsAnwb -> netherlandsAnwb
        PoiProviderType.DenmarkFuelpricesDk -> denmarkFuelpricesDk
        PoiProviderType.Fuelo -> fuelo
        PoiProviderType.AustraliaNswFuelCheck -> australiaNswFuelCheck
        PoiProviderType.AustraliaFuelWatch -> australiaFuelWatch
        PoiProviderType.AustraliaPetrolSpy -> australiaPetrolSpy
        PoiProviderType.SwitzerlandComparis -> switzerlandComparis
        PoiProviderType.CroatiaMzoe -> croatiaMzoe
        PoiProviderType.FinlandPolttoaine -> finlandPolttoaine
        PoiProviderType.GreeceFuelGr -> greeceFuelGr
        PoiProviderType.IrelandPickAPump -> irelandPickAPump
        PoiProviderType.MoldovaAnre -> moldovaAnre
        PoiProviderType.RomaniaPeco -> romaniaPeco
        PoiProviderType.SerbiaNis -> serbiaNis
        PoiProviderType.MexicoCre -> mexicoCre
        PoiProviderType.ArgentinaEnergia -> argentinaEnergia
        PoiProviderType.DataGouvElec -> dataGouvElec
        PoiProviderType.QualiCharge -> qualiCharge
        PoiProviderType.Gireve -> gireve
        PoiProviderType.Atlante -> atlante
        PoiProviderType.Freshmile -> freshmile
        PoiProviderType.OpenChargeMap -> openChargeMap
        PoiProviderType.Chargy -> chargy
        PoiProviderType.CharGyUk -> charGyUk
        PoiProviderType.Fastned -> fastned
        PoiProviderType.Dkv -> dkv
        PoiProviderType.EcoMovement -> ecoMovement
        PoiProviderType.OpenVanCamp -> openVanCamp
        PoiProviderType.SpainMinetur -> spainMinetur
        PoiProviderType.GermanyTankerkoenig -> germanyTankerkoenig
        PoiProviderType.AustriaEControl -> austriaEControl
        PoiProviderType.BelgiumOfficial -> belgiumOfficial
        PoiProviderType.UsaEia -> usaEia
        PoiProviderType.FranceRadars -> franceRadars
        PoiProviderType.LufopOpenSpeedCam -> lufopOpenSpeedCam
        PoiProviderType.LuxembourgRadars -> luxembourgRadars
        PoiProviderType.OpenMeteoWeather -> openMeteoWeather
        PoiProviderType.TipiBisonFute,
        PoiProviderType.TomTomTraffic,
        PoiProviderType.CitaTraffic ->
            error("Traffic overlay $type is not a station PoiProvider")
        PoiProviderType.Overpass -> overpass
        PoiProviderType.Hybrid -> hybridProvider
    }

    private fun runCacheEviction(nowMs: Long) {
        val regionCutoff = nowMs - POI_CACHE_DISK_RETENTION_MS
        loadedRegions.removeAll { it.loadedAtMs < regionCutoff }
        if (poiSeenAtMs.isNotEmpty()) {
            val expiredPoiIds = poiSeenAtMs
                .mapNotNull { (id, seenAt) ->
                    val poi = cachedPois[id] ?: return@mapNotNull id
                    if (isPoiCacheEntryExpired(poi, seenAt, nowMs)) id else null
                }
                .toSet()
            if (expiredPoiIds.isNotEmpty()) {
                poiSeenAtMs.keys.removeAll(expiredPoiIds)
                expiredPoiIds.forEach { cachedPois.remove(it) }
            }
        }
    }

    private fun readCoverageAndCache(
        request: PoiSearchRequest,
        requiredRadiusKm: Int,
        providers: Set<PoiProviderType>,
        categoriesToFetch: Set<PoiCategory>,
        nowMs: Long,
    ): Pair<PoiCoverageResult, List<Poi>?> {
        runCacheEviction(nowMs)
        val coverage = computePoiCoverage(
            regions = loadedRegions,
            centerLat = request.latitude,
            centerLng = request.longitude,
            requiredRadiusKm = requiredRadiusKm,
            providers = providers,
            categoriesToFetch = categoriesToFetch,
            nowMs = nowMs,
        )
        if (coverage.fullyCovered) {
            // Stale "covered" regions from empty Lufop/Overpass runs must not block radar refetch.
            val needsRadar = PoiCategory.Radar in categoriesToFetch
            val hasRadarPin = hasCategoryPinsInRadius(
                cachedPois.values,
                PoiCategory.Radar,
                request.latitude,
                request.longitude,
                requiredRadiusKm,
            )
            if (needsRadar && !hasRadarPin) {
                val radarProviders = setOf(
                    PoiProviderType.LufopOpenSpeedCam,
                    PoiProviderType.LuxembourgRadars,
                    PoiProviderType.Overpass,
                ).intersect(providers)
                return PoiCoverageResult(
                    coveringRegion = coverage.coveringRegion,
                    missingProviders = coverage.missingProviders + radarProviders,
                    missingCategories = coverage.missingCategories + PoiCategory.Radar,
                ) to null
            }
            return coverage to cachedPois.values.toList()
        }
        return coverage to null
    }

    /**
     * OSM-enrich Lufop/LU radar pins (direction for map triangles), then apply station filters + radar dedupe.
     */
    private suspend fun finalizePois(
        pois: List<Poi>,
        request: PoiSearchRequest,
        providers: Set<PoiProviderType>,
    ): List<Poi> {
        // Never show enrich-only OSM fuel as map/list pins (preserves DataGouv names + brand icons).
        val mapPois = PoiMerger.enrichKnownBrands(
            pois.filter { poi ->
                !poi.id.startsWith(OSM_FUEL_ENRICH_ID_PREFIX) &&
                    !(isOsmFuelEnrichCachePoi(poi) && PoiProviderType.Overpass !in providers)
            },
        )
        val enrichRadiusKm = request.viewport?.let { v ->
            radiusKmFromMapViewport(request.latitude, request.longitude, v).coerceIn(1, 50)
        } ?: 10
        val enrichScope = mapPois.filter { poi ->
            approxDistanceKm(request.latitude, request.longitude, poi.latitude, poi.longitude) <=
                enrichRadiusKm + 0.5
        }
        val enrichedScope = try {
            radarOsmEnricher?.enrichPois(enrichScope) ?: enrichScope
        } catch (e: Exception) {
            Log.w("SelectorPoiProvider", "Radar OSM direction enrich failed", e)
            enrichScope
        }
        val enriched = if (enrichedScope !== enrichScope) {
            val byId = enrichedScope.associateBy { it.id }
            mapPois.map { byId[it.id] ?: it }
        } else {
            mapPois
        }
        // Persist known brands + radar direction onto in-memory cache so logos/triangles survive.
        synchronized(cacheLock) {
            for (poi in mapPois) {
                val cached = cachedPois[poi.id] ?: continue
                if (!poi.brand.isNullOrBlank() && cached.brand != poi.brand) {
                    cachedPois[poi.id] = cached.copy(brand = poi.brand)
                }
            }
            if (enriched !== mapPois) {
                for (poi in enriched) {
                    if (poi.poiCategory == PoiCategory.Radar &&
                        fr.geoking.gaston.aac.RadarOsmEnricher.alreadyHasDirection(poi)
                    ) {
                        cachedPois[poi.id] = poi
                    }
                }
            }
        }
        return applyPostFilters(enriched, request, providers)
    }

    private fun recordLoadedRegion(
        centerLat: Double,
        centerLng: Double,
        requiredRadiusKm: Int,
        loadedAtMs: Long,
        fetchedProviders: Set<PoiProviderType>,
        fetchedCategories: Set<PoiCategory>,
        maxRegions: Int,
    ) {
        val covering = findCoveringRegion(
            loadedRegions,
            centerLat,
            centerLng,
            requiredRadiusKm,
        )
        val updated = mergeLoadedRegion(
            existing = covering,
            centerLat = centerLat,
            centerLng = centerLng,
            requiredRadiusKm = requiredRadiusKm,
            loadedAtMs = loadedAtMs,
            fetchedProviders = fetchedProviders,
            fetchedCategories = fetchedCategories,
        )
        if (covering != null) {
            val idx = loadedRegions.indexOf(covering)
            if (idx >= 0) loadedRegions[idx] = updated
        } else {
            loadedRegions.add(updated)
        }
        while (loadedRegions.size > maxRegions) {
            val farthest = loadedRegions.maxBy { r ->
                haversineKm(r.centerLat, r.centerLng, centerLat, centerLng)
            }
            loadedRegions.remove(farthest)
        }
    }

    /** Caller must hold [cacheLock]. Re-dedupes dual-feed rows after Room hydrate. */
    private fun rematchMemoryCacheLocked() {
        if (cachedPois.size < 2) return
        val rematched = PoiMerger.rematchPois(cachedPois.values.toList())
        if (rematched.size == cachedPois.size) return
        val seen = rematched.associate { it.id to (poiSeenAtMs[it.id] ?: System.currentTimeMillis()) }
        cachedPois.clear()
        poiSeenAtMs.clear()
        for (poi in rematched) {
            cachedPois[poi.id] = poi
            poiSeenAtMs[poi.id] = seen[poi.id] ?: System.currentTimeMillis()
        }
    }

    private fun trimPoiCache(centerLat: Double, centerLng: Double, maxPoisInCache: Int) {
        if (cachedPois.size <= maxPoisInCache) return
        val toRemove = cachedPois.values
            .asSequence()
            .map { p -> p.id to approxDistanceKm(centerLat, centerLng, p.latitude, p.longitude) }
            .sortedByDescending { it.second }
            .take(cachedPois.size - maxPoisInCache)
            .map { it.first }
            .toList()
        toRemove.forEach {
            cachedPois.remove(it)
            poiSeenAtMs.remove(it)
        }
    }

    private fun persistCachedPoisAsync(updatedAtMs: Long = System.currentTimeMillis()) {
        val entitiesToPersist = synchronized(cacheLock) { cachedPois.values.toList() }
        launch {
            try {
                val entities = entitiesToPersist.map { p ->
                    PoiCacheEntity(
                        id = p.id,
                        latitude = p.latitude,
                        longitude = p.longitude,
                        name = p.name,
                        address = p.address,
                        poiJson = json.encodeToString(p),
                        updatedAtMs = updatedAtMs,
                    )
                }
                poiCacheDao.insertPois(entities)
            } catch (e: Exception) {
                Log.e("SelectorPoiProvider", "Failed to persist POIs", e)
            }
        }
    }

    private suspend fun fetchPoisFromProviders(
        request: PoiSearchRequest,
        providerCategories: Map<PoiProviderType, Set<PoiCategory>>,
        allProviders: Set<PoiProviderType>,
    ): Pair<List<Poi>, List<PoiProviderError>> {
        if (providerCategories.isEmpty()) return emptyList<Poi>() to emptyList()

        val results = supervisorScope {
            providerCategories.mapNotNull { (providerType, categories) ->
                if (categories.isEmpty()) return@mapNotNull null
                async {
                    val effectiveRequest = request.copy(categories = categories, skipFilters = true)
                    val activeProvider = getProvider(providerType)
                    val fetchStartMs = System.currentTimeMillis()
                    traceProvider(
                        phase = ProviderTracePhase.FetchStart,
                        message = "search ${categories.joinToString { it.name }}",
                        provider = providerType.name,
                        categories = categories.map { it.name },
                    )
                    val searchResult = try {
                        activeProvider.searchResult(effectiveRequest)
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        PoiSearchResult(errors = listOf(PoiProviderError(providerType.name, e.message ?: "Unknown error")))
                    }
                    traceProvider(
                        phase = ProviderTracePhase.FetchEnd,
                        message = "search done",
                        provider = providerType.name,
                        poiCount = searchResult.pois.size,
                        durationMs = System.currentTimeMillis() - fetchStartMs,
                        errors = searchResult.errors.map { "${it.providerName}: ${it.message}" },
                    )

                    val extraPois = if (
                        providerType == PoiProviderType.Overpass &&
                        PoiCategory.CaravanSite in categories &&
                        dataGouvCamping != null &&
                        ParkingRegion.containing(request.latitude, request.longitude)?.countryCode == "FR"
                    ) {
                        try {
                            dataGouvCamping.search(effectiveRequest)
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            emptyList<Poi>()
                        }
                    } else {
                        emptyList()
                    }
                    searchResult.pois + extraPois to searchResult.errors
                }
            }.awaitAll()
        }

        val allPois = results.flatMap { it.first }
        val errors = results.flatMap { it.second }

        val merged = PoiMerger.mergePois(allPois)
        val enriched = enrichNationalReferencePrices(
            pois = merged,
            providers = allProviders,
            centerLat = request.latitude,
            centerLon = request.longitude,
        )
        val rated = enrichPriceRatings(enriched)
        return rated to errors
    }

    private class HybridPoiProvider(
        private val gasProvider: PoiProvider,
        private val elecProvider: PoiProvider
    ) : PoiProvider {
        override fun supportedCategories(): Set<PoiCategory> = setOf(PoiCategory.Gas, PoiCategory.Irve)
        override suspend fun search(request: PoiSearchRequest): List<Poi> {
            val gasResult = gasProvider.search(request.copy(categories = setOf(PoiCategory.Gas), skipFilters = request.skipFilters))
            val elecResult = elecProvider.search(request.copy(categories = setOf(PoiCategory.Irve), skipFilters = request.skipFilters))
            return gasResult + elecResult
        }
        override suspend fun getGasStations(latitude: Double, longitude: Double, viewport: MapViewport?): List<Poi> {
            val gasResult = gasProvider.getGasStations(latitude, longitude, viewport)
            val elecResult = elecProvider.getGasStations(latitude, longitude, viewport)
            return gasResult + elecResult
        }
    }

    override fun searchFlow(request: PoiSearchRequest): Flow<PoiSearchResult> = channelFlow {
        invalidateCachesIfMergeVersionBumped()
        val settings = settingsManager.settings.value

        // Periodic background cleanup
        val nowCleanup = System.currentTimeMillis()
        if (nowCleanup - lastCleanupAtMs > 60L * 60L * 1000L) { // Once per hour
            lastCleanupAtMs = nowCleanup
            launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    poiCacheDao.deleteOldPois(nowCleanup - POI_CACHE_DISK_RETENTION_MS)
                    supermarketEnrichRegionDao.deleteOldRegions(nowCleanup - POI_CACHE_TTL_AMENITY_MS)
                    osmFuelEnrichRegionDao.deleteOldRegions(nowCleanup - POI_CACHE_TTL_AMENITY_MS)
                    historyRepo?.deleteOldSamples(nowCleanup - (30L * 24L * 60L * 60L * 1000L))
                } catch (e: Exception) {
                    Log.e("SelectorPoiProvider", "Failed to cleanup old POIs", e)
                }
            }
        }

        val requiredRadiusKm = request.viewport?.let { v ->
            radiusKmFromMapViewport(
                request.latitude,
                request.longitude,
                v
            ).coerceIn(1, 50)
        } ?: 10

        val isoCountries = getCountryCodes(
            latitude = request.latitude,
            longitude = request.longitude,
            radiusKm = requiredRadiusKm,
            hasViewport = request.viewport != null
        )

        val categoriesToFetch = resolveCategoriesToFetch(settings, request.categories)
        val providers = withWeatherProvidersForAmenity(
            providers = withRadarProvidersForAmenity(
                providers = resolveEffectiveProviders(settings, isoCountries),
                categories = categoriesToFetch,
                isoCountries = isoCountries,
                latitude = request.latitude,
                longitude = request.longitude,
            ),
            categories = categoriesToFetch,
        )

        if (providers.isEmpty()) {
            traceProvider(
                phase = ProviderTracePhase.Skipped,
                message = "searchFlow: no effective providers",
                countries = isoCountries,
            )
            send(PoiSearchResult())
            return@channelFlow
        }

        traceProviderResolved(
            source = "searchFlow",
            providers = providers,
            countries = isoCountries,
            categories = categoriesToFetch,
            selectionMode = settings.poiProviderSelectionMode.name,
            radiusKm = requiredRadiusKm,
        )

        val nowMs = System.currentTimeMillis()
        val diskMinUpdatedAtMs = nowMs - POI_CACHE_DISK_RETENTION_MS
        val maxRegions = 12 // Increased slightly for persistence
        val maxPoisInCache = 1200

        var isFromMemory = false
        val coverageAndCache = synchronized(cacheLock) {
            lastCacheKey = invalidateRegionCoverageOnProviderSetChange(
                providers = providers,
                lastKey = lastCacheKey,
                loadedRegions = loadedRegions,
            )
            if (settings.disableCache) {
                PoiCoverageResult(coveringRegion = null, missingProviders = providers, missingCategories = categoriesToFetch) to null
            } else {
                readCoverageAndCache(request, requiredRadiusKm, providers, categoriesToFetch, nowMs)
            }
        }
        val coverage = coverageAndCache.first
        var currentAlreadyCoveredResult: PoiSearchResult? = null
        coverageAndCache.second?.let { cached ->
            isFromMemory = true
            currentAlreadyCoveredResult = PoiSearchResult(
                pois = finalizePois(cached, request, providers),
            )
        }
        if (currentAlreadyCoveredResult == null && !settings.disableCache) {
            // Try persistent cache
            val latDelta = requiredRadiusKm / 111.0
            val lonDelta = requiredRadiusKm / (111.0 * cos(request.latitude * PI / 180.0))
            val dbPois = try {
                poiCacheDao.getPoisInRegion(
                    latMin = request.latitude - latDelta,
                    latMax = request.latitude + latDelta,
                    lonMin = request.longitude - lonDelta,
                    lonMax = request.longitude + lonDelta,
                    minUpdatedAtMs = diskMinUpdatedAtMs,
                ).mapNotNull { entity ->
                    try {
                        val poi = json.decodeFromString<Poi>(entity.poiJson)
                        val seenAt = entity.updatedAtMs
                        if (isPoiCacheEntryExpired(poi, seenAt, nowMs)) null else poi to seenAt
                    } catch (e: Exception) {
                        null
                    }
                }
            } catch (e: Exception) {
                Log.e("SelectorPoiProvider", "Failed to query DB cache", e)
                emptyList()
            }

            val dbPoisForDisplay = dbPois.filter { (poi, _) ->
                shouldIncludeDiskPoiOnMap(poi, providers, categoriesToFetch)
            }
            if (dbPoisForDisplay.isNotEmpty()) {
                val dbResultPois = synchronized(cacheLock) {
                    PoiMerger.mergeInto(cachedPois, dbPoisForDisplay.map { it.first })
                    dbPoisForDisplay.forEach { (poi, seenAt) -> poiSeenAtMs[poi.id] = seenAt }
                    rematchMemoryCacheLocked()
                    cachedPois.values.toList()
                }
                traceProvider(
                    phase = ProviderTracePhase.CacheDisk,
                    message = "searchFlow: disk cache primed",
                    effectiveProviders = providers.map { it.name }.sorted(),
                    poiCount = dbResultPois.size,
                )
                currentAlreadyCoveredResult = PoiSearchResult(pois = finalizePois(dbResultPois, request, providers))
            }
        }

        if (currentAlreadyCoveredResult != null) {
            send(currentAlreadyCoveredResult)
            val skipNetwork = synchronized(cacheLock) {
                if (isFromMemory) return@synchronized true
                computePoiCoverage(
                    regions = loadedRegions,
                    centerLat = request.latitude,
                    centerLng = request.longitude,
                    requiredRadiusKm = requiredRadiusKm,
                    providers = providers,
                    categoriesToFetch = categoriesToFetch,
                    nowMs = nowMs,
                ).fullyCovered
            }
            if (skipNetwork) {
                traceProvider(
                    phase = if (isFromMemory) ProviderTracePhase.CacheMemory else ProviderTracePhase.CacheDisk,
                    message = if (isFromMemory) {
                        "searchFlow: region covered (memory)"
                    } else {
                        "searchFlow: region covered (disk)"
                    },
                    effectiveProviders = providers.map { it.name }.sorted(),
                    poiCount = currentAlreadyCoveredResult.pois.size,
                )
                // Cache hit still runs GMS brand enrich so logos fill without a full refetch.
                val cachedForEnrich = synchronized(cacheLock) { cachedPois.values.toList() }
                if (cachedForEnrich.any { PoiMerger.hasNoBrand(it) }) {
                    val brandEnriched = enrichBrandsFromSupermarkets(
                        pois = cachedForEnrich,
                        latitude = request.latitude,
                        longitude = request.longitude,
                        viewport = request.viewport,
                    )
                    if (brandEnriched != cachedForEnrich) {
                        synchronized(cacheLock) {
                            PoiMerger.mergeInto(cachedPois, brandEnriched)
                            brandEnriched.forEach { poiSeenAtMs[it.id] = System.currentTimeMillis() }
                        }
                        send(
                            PoiSearchResult(
                                pois = finalizePois(
                                    synchronized(cacheLock) { cachedPois.values.toList() },
                                    request,
                                    providers,
                                ),
                            ),
                        )
                        persistCachedPoisAsync()
                    }
                }
                return@channelFlow
            }
        }

        if (settings.isOtherModeActive() && categoriesToFetch.isEmpty()) {
            send(PoiSearchResult())
            return@channelFlow
        }

        val providersToFetch = if (coverage.geoCovered) {
            providersForIncrementalFetch(providers, coverage.missingProviders, coverage.missingCategories)
        } else {
            providers
        }

        val providerCategories = buildProviderCategories(
            providersToFetch = providersToFetch,
            categoriesToFetch = categoriesToFetch,
            coverage = coverage,
        )

        traceProviderFetchPlanned(
            source = "searchFlow",
            effectiveProviders = providers,
            providerCategories = providerCategories,
            geoCovered = coverage.geoCovered,
        )

        if (providerCategories.isEmpty() && coverage.geoCovered) {
            traceProvider(
                phase = ProviderTracePhase.Skipped,
                message = "searchFlow: geo covered, nothing to fetch",
                effectiveProviders = providers.map { it.name }.sorted(),
                poiCount = cachedPois.size,
            )
            send(
                PoiSearchResult(pois = finalizePois(cachedPois.values.toList(), request, providers)),
            )
            return@channelFlow
        }

        if (coverage.geoCovered && cachedPois.isNotEmpty()) {
            send(
                PoiSearchResult(pois = finalizePois(cachedPois.values.toList(), request, providers)),
            )
        }

        val accumulated = mutableListOf<Poi>()
        val errors = mutableListOf<PoiProviderError>()
        val successfulProviders = mutableSetOf<PoiProviderType>()
        val successfulCategories = mutableSetOf<PoiCategory>()
        var finalEnriched = listOf<Poi>()

        supervisorScope {
            providerCategories.forEach { (providerType, categoriesForProvider) ->
                launch {
                    val (rated, providerErrors) = try {
                        fetchPoisFromProviders(
                            request = request,
                            providerCategories = mapOf(providerType to categoriesForProvider),
                            allProviders = providers,
                        )
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        Log.w("SelectorPoiProvider", "Provider $providerType failed; continuing merge", e)
                        emptyList<Poi>() to listOf(
                            PoiProviderError(providerType.name, e.message ?: "Unknown error"),
                        )
                    }
                    val providerFailed = providerErrors.any { it.providerName == providerType.name }
                    val snapshot = flowMutex.withLock {
                        accumulated.addAll(rated)
                        errors.addAll(providerErrors)
                        if (!providerFailed) {
                            successfulProviders += providerType
                            successfulCategories += categoriesForProvider
                        }
                        val merged = PoiMerger.mergePois(accumulated)
                        finalEnriched = merged

                        synchronized(cacheLock) {
                            PoiMerger.mergeInto(cachedPois, rated)
                            rated.forEach { poiSeenAtMs[it.id] = nowMs }
                            cachedPois.values.toList() to errors.toList()
                        }
                    }
                    // Emit without waiting on supermarket Overpass (brand enrich runs once below).
                    send(
                        PoiSearchResult(
                            pois = finalizePois(snapshot.first, request, providers),
                            errors = snapshot.second,
                        )
                    )
                }
            }
        }

        // Prefetch one Overpass fuel zone for the visible area (when small enough) so detail
        // sheets reuse the list instead of one Overpass call per station.
        if (PoiCategory.Gas in categoriesToFetch && shouldPrefetchOsmFuelZone(requiredRadiusKm)) {
            ensureOsmFuelZoneCached(
                latitude = request.latitude,
                longitude = request.longitude,
                radiusKm = requiredRadiusKm,
                viewport = request.viewport,
            )
        }

        // One supermarket brand enrich after providers — does not block the first emissions above.
        val beforeEnrich = finalEnriched
        if (beforeEnrich.any { PoiMerger.hasNoBrand(it) }) {
            val brandEnriched = enrichBrandsFromSupermarkets(
                pois = beforeEnrich,
                latitude = request.latitude,
                longitude = request.longitude,
                viewport = request.viewport,
            )
            if (brandEnriched != beforeEnrich) {
                val snapshot = flowMutex.withLock {
                    finalEnriched = brandEnriched
                    synchronized(cacheLock) {
                        PoiMerger.mergeInto(cachedPois, brandEnriched)
                        brandEnriched.forEach { poiSeenAtMs[it.id] = System.currentTimeMillis() }
                        cachedPois.values.toList() to errors.toList()
                    }
                }
                send(
                    PoiSearchResult(
                        pois = finalizePois(snapshot.first, request, providers),
                        errors = snapshot.second,
                    )
                )
            }
        }

        val mergedNow = System.currentTimeMillis()
        synchronized(cacheLock) {
            finalEnriched.forEach { poiSeenAtMs[it.id] = mergedNow }
            cachedPois.values.forEach { p ->
                if (poiSeenAtMs[p.id] == null) poiSeenAtMs[p.id] = mergedNow
            }
            // Only mark providers that succeeded — a failed Overpass must not block Lufop retries.
            if (successfulProviders.isNotEmpty()) {
                recordLoadedRegion(
                    centerLat = request.latitude,
                    centerLng = request.longitude,
                    requiredRadiusKm = requiredRadiusKm,
                    loadedAtMs = mergedNow,
                    fetchedProviders = successfulProviders.toSet(),
                    fetchedCategories = successfulCategories.toSet(),
                    maxRegions = maxRegions,
                )
            }
            trimPoiCache(request.latitude, request.longitude, maxPoisInCache)
        }

        traceProvider(
            phase = ProviderTracePhase.Complete,
            message = "searchFlow done",
            effectiveProviders = providers.map { it.name }.sorted(),
            fetchedProviders = successfulProviders.map { it.name }.sorted(),
            poiCount = synchronized(cacheLock) { cachedPois.size },
            errors = errors.map { "${it.providerName}: ${it.message}" },
        )

        // Persist on the provider scope (not channelFlow children) so collectors clear promptly.
        persistCachedPoisAsync(mergedNow)
    }

    override suspend fun searchResult(request: PoiSearchRequest): PoiSearchResult {
        invalidateCachesIfMergeVersionBumped()
        val settings = settingsManager.settings.value

        val requiredRadiusKm = request.viewport?.let { v ->
            radiusKmFromMapViewport(
                request.latitude,
                request.longitude,
                v.zoom,
                v.mapWidthPx,
                v.mapHeightPx
            ).coerceIn(1, 50)
        } ?: 10

        val isoCountries = getCountryCodes(
            latitude = request.latitude,
            longitude = request.longitude,
            radiusKm = requiredRadiusKm,
            hasViewport = request.viewport != null
        )

        val categoriesToFetch = resolveCategoriesToFetch(settings, request.categories)
        val providers = withWeatherProvidersForAmenity(
            providers = withRadarProvidersForAmenity(
                providers = resolveEffectiveProviders(settings, isoCountries),
                categories = categoriesToFetch,
                isoCountries = isoCountries,
                latitude = request.latitude,
                longitude = request.longitude,
            ),
            categories = categoriesToFetch,
        )

        if (providers.isEmpty()) {
            traceProvider(
                phase = ProviderTracePhase.Skipped,
                message = "searchResult: no effective providers",
                countries = isoCountries,
            )
            return PoiSearchResult()
        }

        traceProviderResolved(
            source = "searchResult",
            providers = providers,
            countries = isoCountries,
            categories = categoriesToFetch,
            selectionMode = settings.poiProviderSelectionMode.name,
            radiusKm = requiredRadiusKm,
        )

        val nowMs = System.currentTimeMillis()
        val diskMinUpdatedAtMs = nowMs - POI_CACHE_DISK_RETENTION_MS
        val maxRegions = 12
        val maxPoisInCache = 1200

        val coverageAndCache = synchronized(cacheLock) {
            lastCacheKey = invalidateRegionCoverageOnProviderSetChange(
                providers = providers,
                lastKey = lastCacheKey,
                loadedRegions = loadedRegions,
            )
            if (settings.disableCache) {
                PoiCoverageResult(coveringRegion = null, missingProviders = providers, missingCategories = categoriesToFetch) to null
            } else {
                readCoverageAndCache(request, requiredRadiusKm, providers, categoriesToFetch, nowMs)
            }
        }
        val coverage = coverageAndCache.first
        coverageAndCache.second?.let { cached ->
            traceProvider(
                phase = ProviderTracePhase.CacheMemory,
                message = "searchResult: region covered (memory)",
                effectiveProviders = providers.map { it.name }.sorted(),
                poiCount = cached.size,
            )
            return PoiSearchResult(pois = finalizePois(cached, request, providers))
        }

        // Try persistent cache
        if (settings.disableCache) {
            val providerCategories = buildProviderCategories(
                providersToFetch = providers,
                categoriesToFetch = categoriesToFetch,
                coverage = PoiCoverageResult(
                    coveringRegion = null,
                    missingProviders = providers,
                    missingCategories = categoriesToFetch,
                ),
            )

            val (rated, errors) = try {
                fetchPoisFromProviders(
                    request = request,
                    providerCategories = providerCategories,
                    allProviders = providers,
                )
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyList<Poi>() to providerCategories.keys.map {
                    PoiProviderError(it.name, e.message ?: "Unknown error")
                }
            }
            return PoiSearchResult(pois = finalizePois(rated, request, providers), errors = errors)
        }

        val latDelta = requiredRadiusKm / 111.0
        val lonDelta = requiredRadiusKm / (111.0 * cos(request.latitude * PI / 180.0))
        val dbPois = try {
            poiCacheDao.getPoisInRegion(
                latMin = request.latitude - latDelta,
                latMax = request.latitude + latDelta,
                lonMin = request.longitude - lonDelta,
                lonMax = request.longitude + lonDelta,
                minUpdatedAtMs = diskMinUpdatedAtMs,
            ).mapNotNull { entity ->
                try {
                    val poi = json.decodeFromString<Poi>(entity.poiJson)
                    val seenAt = entity.updatedAtMs
                    if (isPoiCacheEntryExpired(poi, seenAt, nowMs)) null else poi to seenAt
                } catch (e: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to query DB cache", e)
            emptyList()
        }

        if (dbPois.isNotEmpty()) {
            val dbPoisForDisplay = dbPois.filter { (poi, _) ->
                shouldIncludeDiskPoiOnMap(poi, providers, categoriesToFetch)
            }
            if (dbPoisForDisplay.isNotEmpty()) {
                synchronized(cacheLock) {
                    PoiMerger.mergeInto(cachedPois, dbPoisForDisplay.map { it.first })
                    dbPoisForDisplay.forEach { (poi, seenAt) -> poiSeenAtMs[poi.id] = seenAt }
                    rematchMemoryCacheLocked()
                }
            }
        }

        if (settings.isOtherModeActive() && categoriesToFetch.isEmpty()) {
            return PoiSearchResult()
        }

        val providersToFetch = if (coverage.geoCovered) {
            providersForIncrementalFetch(providers, coverage.missingProviders, coverage.missingCategories)
        } else {
            providers
        }

        val providerCategories = buildProviderCategories(
            providersToFetch = providersToFetch,
            categoriesToFetch = categoriesToFetch,
            coverage = coverage,
        )

        traceProviderFetchPlanned(
            source = "searchResult",
            effectiveProviders = providers,
            providerCategories = providerCategories,
            geoCovered = coverage.geoCovered,
        )

        if (providerCategories.isEmpty() && coverage.geoCovered) {
            traceProvider(
                phase = ProviderTracePhase.Skipped,
                message = "searchResult: geo covered, nothing to fetch",
                effectiveProviders = providers.map { it.name }.sorted(),
                poiCount = cachedPois.size,
            )
            return PoiSearchResult(pois = finalizePois(cachedPois.values.toList(), request, providers))
        }

        val (rated, errors) = try {
            fetchPoisFromProviders(
                request = request,
                providerCategories = providerCategories,
                allProviders = providers,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w("SelectorPoiProvider", "Batch provider fetch failed; returning partial/empty", e)
            emptyList<Poi>() to providerCategories.keys.map {
                PoiProviderError(it.name, e.message ?: "Unknown error")
            }
        }

        val failedNames = errors.map { it.providerName }.toSet()
        val successfulProviders = providerCategories.keys.filter { it.name !in failedNames }.toSet()
        val successfulCategories = providerCategories
            .filterKeys { it in successfulProviders }
            .values
            .flatten()
            .toSet()

        val brandEnriched = enrichBrandsFromSupermarkets(
            pois = rated,
            latitude = request.latitude,
            longitude = request.longitude,
            viewport = request.viewport,
        )

        val mergedNow = System.currentTimeMillis()
        synchronized(cacheLock) {
            PoiMerger.mergeInto(cachedPois, brandEnriched)
            brandEnriched.forEach { poiSeenAtMs[it.id] = mergedNow }
            cachedPois.values.forEach { p ->
                if (poiSeenAtMs[p.id] == null) poiSeenAtMs[p.id] = mergedNow
            }
            if (successfulProviders.isNotEmpty()) {
                recordLoadedRegion(
                    centerLat = request.latitude,
                    centerLng = request.longitude,
                    requiredRadiusKm = requiredRadiusKm,
                    loadedAtMs = mergedNow,
                    fetchedProviders = successfulProviders,
                    fetchedCategories = successfulCategories,
                    maxRegions = maxRegions,
                )
            }
            trimPoiCache(request.latitude, request.longitude, maxPoisInCache)
        }

        val finalPois = synchronized(cacheLock) { cachedPois.values.toList() }
        val result = finalizePois(finalPois, request, providers)

        // Persist after OSM direction enrich so triangles survive disk cache hits.
        try {
            val entitiesToPersist = synchronized(cacheLock) { cachedPois.values.toList() }
            val entities = entitiesToPersist.map { p ->
                PoiCacheEntity(
                    id = p.id,
                    latitude = p.latitude,
                    longitude = p.longitude,
                    name = p.name,
                    address = p.address,
                    poiJson = json.encodeToString(p),
                    updatedAtMs = mergedNow
                )
            }
            poiCacheDao.insertPois(entities)
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to persist POIs", e)
        }

        traceProvider(
            phase = ProviderTracePhase.Complete,
            message = "searchResult done",
            effectiveProviders = providers.map { it.name }.sorted(),
            fetchedProviders = successfulProviders.map { it.name }.sorted(),
            poiCount = result.size,
            errors = errors.map { "${it.providerName}: ${it.message}" },
        )
        Log.d("SelectorPoiProvider", "search providers=$providers categories=$categoriesToFetch skipFilters=${request.skipFilters} -> ${result.size} pois")
        return PoiSearchResult(pois = result, errors = errors)
    }

    private fun applyPostFilters(pois: List<Poi>, request: PoiSearchRequest, providers: Set<PoiProviderType>): List<Poi> {
        val filtered = if (!request.skipFilters) {
            StationMapFilters.apply(
                settings = settingsManager.settings.value,
                pois = pois,
                providers = providers,
                skipWhenOnlyOverpass = true
            )
        } else {
            pois
        }
        return fr.geoking.gaston.aac.RadarPoiMerger.dedupeRadarAmenities(filtered)
    }

    override suspend fun search(request: PoiSearchRequest): List<Poi> {
        return searchResult(request).pois
    }

    override suspend fun refreshPoi(poi: Poi): Poi? {
        val nowMs = System.currentTimeMillis()
        val cat = poiPrimaryCategory(poi)

        // 1. Try single POI refresh on providers matching source or category
        val sourceStr = poi.source.orEmpty()
        var refreshedPoi: Poi? = null

        try {
            if (sourceStr.contains("DataGouvPrixCarburant", ignoreCase = true) || sourceStr.contains("Etalab", ignoreCase = true)) {
                refreshedPoi = dataGouvPrixCarburant.refreshPoi(poi)
            } else if (sourceStr.contains("Freshmile", ignoreCase = true)) {
                refreshedPoi = freshmile.refreshPoi(poi)
            } else if (sourceStr.contains("OpenChargeMap", ignoreCase = true)) {
                refreshedPoi = openChargeMap.refreshPoi(poi)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w("SelectorPoiProvider", "Single POI endpoint refresh failed for source $sourceStr, falling back to geo fetch", e)
        }

        // If specific provider didn't return or isn't a single-id provider, query geo area around the station
        if (refreshedPoi == null) {
            val settings = settingsManager.settings.value
            val isoCountries = getCountryCodes(poi.latitude, poi.longitude, radiusKm = 1, hasViewport = false)
            val effectiveProviders = resolveEffectiveProviders(settings, isoCountries)

            val req = PoiSearchRequest(
                latitude = poi.latitude,
                longitude = poi.longitude,
                categories = setOf(cat),
                skipFilters = true
            )

            val (freshPois, _) = fetchPoisFromProviders(
                request = req,
                providerCategories = buildProviderCategories(
                    providersToFetch = effectiveProviders,
                    categoriesToFetch = setOf(cat),
                    coverage = PoiCoverageResult(null, effectiveProviders, setOf(cat))
                ),
                allProviders = effectiveProviders
            )

            refreshedPoi = freshPois.firstOrNull { it.id == poi.id || (it.refId != null && it.refId == poi.refId) }
                ?: freshPois.minByOrNull { approxDistanceKm(poi.latitude, poi.longitude, it.latitude, it.longitude) }
        }

        if (refreshedPoi == null) return null

        // Merge updated POI with original to preserve any merged fields (ratings, amenities, etc.)
        var finalPoi = PoiMerger.mergePois(listOf(poi, refreshedPoi)).firstOrNull() ?: refreshedPoi

        // On-demand OSM amenities when GasAPI/DataGouv left the detail sheet thin.
        // Uses a zone-cached Overpass list (one query per geo area), not per-station.
        if (cat == PoiCategory.Gas && GasApiAmenities.isThin(finalPoi.amenities)) {
            finalPoi = enrichGasAmenitiesFromOverpass(finalPoi)
        }

        // Update in-memory cache and DB DAO
        synchronized(cacheLock) {
            cachedPois[finalPoi.id] = finalPoi
            poiSeenAtMs[finalPoi.id] = nowMs
        }

        this@SelectorPoiProvider.launch {
            try {
                poiCacheDao.insertPois(
                    listOf(
                        PoiCacheEntity(
                            id = finalPoi.id,
                            latitude = finalPoi.latitude,
                            longitude = finalPoi.longitude,
                            name = finalPoi.name,
                            address = finalPoi.address,
                            poiJson = json.encodeToString(finalPoi),
                            updatedAtMs = nowMs
                        )
                    )
                )
            } catch (e: Exception) {
                Log.e("SelectorPoiProvider", "Failed to persist refreshed POI", e)
            }
        }

        return finalPoi
    }

    /**
     * Complements a FR gas station with Overpass `amenity=fuel` amenities from a **zone cache**.
     * One Overpass query covers [OSM_FUEL_ENRICH_DEFAULT_ZONE_KM] (or the map viewport zone);
     * subsequent stations in that zone reuse the list (match by refId or ≤100 m).
     */
    private suspend fun enrichGasAmenitiesFromOverpass(poi: Poi): Poi {
        val osmCandidates = ensureOsmFuelZoneCached(
            latitude = poi.latitude,
            longitude = poi.longitude,
            radiusKm = OSM_FUEL_ENRICH_DEFAULT_ZONE_KM,
            viewport = null,
        )
        val osmMatch = matchOsmFuelForGasStation(poi, osmCandidates) ?: return poi
        // Amenities always; fill brand only when the station still has none (GasAPI/Etalab gap).
        val withAmenities = PoiMerger.enrichAmenitiesFrom(poi, osmMatch)
        if (!PoiMerger.hasNoBrand(withAmenities)) return withAmenities
        val osmBrand = BrandRegistry.findBrand(osmMatch.name, osmMatch.brand) ?: return withAmenities
        return withAmenities.copy(
            brand = osmBrand,
            name = if (withAmenities.name.isBlank() ||
                withAmenities.name.startsWith("Station", ignoreCase = true)
            ) {
                osmBrand
            } else {
                withAmenities.name
            },
        )
    }

    /**
     * Returns Overpass fuel POIs covering ([latitude], [longitude]) within [radiusKm].
     * Hits memory → Room hydrate → single-flight Overpass fetch. Records region
     * coverage on success only (including empty); Overpass errors must not poison
     * the zone for amenity TTL.
     */
    private suspend fun ensureOsmFuelZoneCached(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        viewport: MapViewport?,
    ): List<Poi> {
        val zoneKm = radiusKm.coerceIn(1, OSM_FUEL_ENRICH_MAX_ZONE_KM)
        val nowMs = System.currentTimeMillis()
        val latDelta = zoneKm / 111.0
        val lonDelta = zoneKm / (111.0 * cos(latitude * PI / 180.0))
        val latMin = latitude - latDelta
        val latMax = latitude + latDelta
        val lonMin = longitude - lonDelta
        val lonMax = longitude + lonDelta

        // Use amenity TTL (7d), not Gas price TTL (6h) — zone coverage is stable OSM inventory.
        var covered = synchronized(cacheLock) {
            findFreshOsmFuelCovering(osmFuelEnrichRegions, latitude, longitude, zoneKm, nowMs) != null
        }

        if (!covered) {
            hydrateOsmFuelEnrichFromRoom(
                latitude = latitude,
                longitude = longitude,
                radiusKm = zoneKm,
                latMin = latMin,
                latMax = latMax,
                lonMin = lonMin,
                lonMax = lonMax,
                nowMs = nowMs,
            )
            covered = synchronized(cacheLock) {
                findFreshOsmFuelCovering(osmFuelEnrichRegions, latitude, longitude, zoneKm, nowMs) != null
            }
        }

        if (covered) {
            return synchronized(cacheLock) {
                osmFuelEnrichCache.values.filter {
                    it.latitude in latMin..latMax && it.longitude in lonMin..lonMax
                }
            }
        }

        return fetchOsmFuelZoneSingleFlight(
            latitude = latitude,
            longitude = longitude,
            radiusKm = zoneKm,
            viewport = viewport,
            latMin = latMin,
            latMax = latMax,
            lonMin = lonMin,
            lonMax = lonMax,
            nowMs = nowMs,
        )
    }

    private suspend fun hydrateOsmFuelEnrichFromRoom(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        latMin: Double,
        latMax: Double,
        lonMin: Double,
        lonMax: Double,
        nowMs: Long,
    ) {
        val minLoadedAtMs = nowMs - POI_CACHE_TTL_AMENITY_MS
        val diskRegions = try {
            osmFuelEnrichRegionDao.getRegionsFresherThan(minLoadedAtMs)
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to load OSM fuel enrich regions", e)
            emptyList()
        }
        if (diskRegions.isEmpty()) return

        val memoryRegions = diskRegions.map { toOsmFuelEnrichLoadedRegion(it) }
        val covering = findCoveringRegion(memoryRegions, latitude, longitude, radiusKm) ?: return

        val diskPois = try {
            poiCacheDao.getPoisInRegion(
                latMin = latMin,
                latMax = latMax,
                lonMin = lonMin,
                lonMax = lonMax,
                minUpdatedAtMs = minLoadedAtMs,
            ).mapNotNull { entity ->
                try {
                    val poi = json.decodeFromString<Poi>(entity.poiJson)
                    when {
                        poi.id.startsWith(OSM_FUEL_ENRICH_ID_PREFIX) -> poi
                        // Legacy enrich rows before dedicated prefix
                        poi.poiCategory == PoiCategory.Gas &&
                            (poi.source?.contains("OpenStreetMap", ignoreCase = true) == true ||
                                poi.id.startsWith("osm:")) -> toOsmFuelEnrichCachePoi(poi)
                        else -> null
                    }
                } catch (_: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to load OSM fuel enrich POIs", e)
            emptyList()
        }

        synchronized(cacheLock) {
            diskPois.forEach { osmFuelEnrichCache[it.id] = it }
            val existing = findCoveringRegion(osmFuelEnrichRegions, latitude, longitude, radiusKm)
            if (existing == null) {
                osmFuelEnrichRegions.add(covering)
                while (osmFuelEnrichRegions.size > 12) {
                    val farthest = osmFuelEnrichRegions.maxBy { r ->
                        haversineKm(r.centerLat, r.centerLng, latitude, longitude)
                    }
                    osmFuelEnrichRegions.remove(farthest)
                }
            }
        }
    }

    private suspend fun fetchOsmFuelZoneSingleFlight(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        viewport: MapViewport?,
        latMin: Double,
        latMax: Double,
        lonMin: Double,
        lonMax: Double,
        nowMs: Long,
    ): List<Poi> {
        val key = osmFuelEnrichFlightKey(latitude, longitude, radiusKm)
        val deferred = osmFuelEnrichFetchMutex.withLock {
            osmFuelEnrichInFlight[key] ?: async {
                fetchAndPersistOsmFuelZone(
                    latitude = latitude,
                    longitude = longitude,
                    radiusKm = radiusKm,
                    viewport = viewport,
                    nowMs = nowMs,
                )
            }.also { created ->
                osmFuelEnrichInFlight[key] = created
                created.invokeOnCompletion {
                    launch {
                        osmFuelEnrichFetchMutex.withLock {
                            if (osmFuelEnrichInFlight[key] === created) {
                                osmFuelEnrichInFlight.remove(key)
                            }
                        }
                    }
                }
            }
        }
        val fetched = deferred.await()
        return fetched.filter {
            it.latitude in latMin..latMax && it.longitude in lonMin..lonMax
        }
    }

    private suspend fun fetchAndPersistOsmFuelZone(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        viewport: MapViewport?,
        nowMs: Long,
    ): List<Poi> {
        val effectiveViewport = viewport ?: run {
            val deltaDeg = radiusKm / 111.0
            MapViewport(
                zoom = 14f,
                mapWidthPx = 400,
                mapHeightPx = 400,
                minLat = latitude - deltaDeg,
                maxLat = latitude + deltaDeg,
                minLng = longitude - deltaDeg,
                maxLng = longitude + deltaDeg,
            )
        }
        val fetched = try {
            overpass.search(
                PoiSearchRequest(
                    latitude = latitude,
                    longitude = longitude,
                    viewport = effectiveViewport,
                    categories = setOf(PoiCategory.Gas),
                    skipFilters = true,
                ),
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            // Same as supermarket enrich: failures must not mark the zone covered.
            Log.w("SelectorPoiProvider", "Overpass fuel zone fetch failed", e)
            return emptyList()
        }.filter { it.poiCategory == PoiCategory.Gas }

        val forEnrichCache = fetched.map { toOsmFuelEnrichCachePoi(it) }

        synchronized(cacheLock) {
            forEnrichCache.forEach { osmFuelEnrichCache[it.id] = it }
            // Drop any legacy osm: enrich rows that leaked into the map cache.
            val leakedIds = cachedPois.keys.filter { id ->
                cachedPois[id]?.let { isOsmFuelEnrichCachePoi(it) } == true
            }
            leakedIds.forEach {
                cachedPois.remove(it)
                poiSeenAtMs.remove(it)
            }
            recordOsmFuelEnrichRegion(
                latitude = latitude,
                longitude = longitude,
                radiusKm = radiusKm,
                loadedAtMs = nowMs,
            )
        }

        try {
            osmFuelEnrichRegionDao.insertRegion(
                OsmFuelEnrichRegionEntity(
                    centerLat = latitude,
                    centerLng = longitude,
                    maxRadiusKmLoaded = radiusKm,
                    loadedAtMs = nowMs,
                ),
            )
            if (forEnrichCache.isNotEmpty()) {
                poiCacheDao.insertPois(
                    forEnrichCache.map { poi ->
                        PoiCacheEntity(
                            id = poi.id,
                            latitude = poi.latitude,
                            longitude = poi.longitude,
                            name = poi.name,
                            address = poi.address,
                            poiJson = json.encodeToString(poi),
                            updatedAtMs = nowMs,
                        )
                    },
                )
            }
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to persist OSM fuel enrich cache", e)
        }

        return forEnrichCache
    }

    private fun findFreshOsmFuelCovering(
        regions: List<LoadedPoiRegion>,
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        nowMs: Long,
    ): LoadedPoiRegion? {
        val covering = findCoveringRegion(regions, latitude, longitude, radiusKm) ?: return null
        val loadedAt = covering.categoryLoadedAtMs[PoiCategory.Gas] ?: covering.loadedAtMs
        return if (nowMs - loadedAt <= POI_CACHE_TTL_AMENITY_MS) covering else null
    }

    private fun recordOsmFuelEnrichRegion(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        loadedAtMs: Long,
    ) {
        val covering = findCoveringRegion(
            osmFuelEnrichRegions,
            latitude,
            longitude,
            radiusKm,
        )
        val updated = mergeLoadedRegion(
            existing = covering,
            centerLat = latitude,
            centerLng = longitude,
            requiredRadiusKm = radiusKm,
            loadedAtMs = loadedAtMs,
            fetchedProviders = setOf(PoiProviderType.Overpass),
            fetchedCategories = setOf(PoiCategory.Gas),
        )
        if (covering != null) {
            val idx = osmFuelEnrichRegions.indexOf(covering)
            if (idx >= 0) osmFuelEnrichRegions[idx] = updated
        } else {
            osmFuelEnrichRegions.add(updated)
        }
        while (osmFuelEnrichRegions.size > 12) {
            val farthest = osmFuelEnrichRegions.maxBy { r ->
                haversineKm(r.centerLat, r.centerLng, latitude, longitude)
            }
            osmFuelEnrichRegions.remove(farthest)
        }
    }

    override suspend fun clearCache() {
        synchronized(cacheLock) {
            loadedRegions.clear()
            cachedPois.clear()
            poiSeenAtMs.clear()
            supermarketEnrichCache.clear()
            supermarketEnrichRegions.clear()
            osmFuelEnrichCache.clear()
            osmFuelEnrichRegions.clear()
            lastCacheKey = null
        }

        try {
            poiCacheDao.clearCache()
            supermarketEnrichRegionDao.clearRegions()
            osmFuelEnrichRegionDao.clearRegions()
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to clear DB cache", e)
        }

        routex.clearCache()
        dataGouvPrixCarburant.clearCache()
        gasApi.clearCache()
        dataGouv.clearCache()
        dataGouvElec.clearCache()
        qualiCharge.clearCache()
        gireve.clearCache()
        atlante.clearCache()
        freshmile.clearCache()
        openChargeMap.clearCache()
        chargy.clearCache()
        charGyUk.clearCache()
        fastned.clearCache()
        dkv.clearCache()
        ecoMovement.clearCache()
        openVanCamp.clearCache()
        portugalDgeg.clearCache()
        netherlandsAnwb.clearCache()
        denmarkFuelpricesDk.clearCache()
        fuelo.clearCache()
        australiaNswFuelCheck.clearCache()
        australiaFuelWatch.clearCache()
        australiaPetrolSpy.clearCache()
        switzerlandComparis.clearCache()
        croatiaMzoe.clearCache()
        finlandPolttoaine.clearCache()
        greeceFuelGr.clearCache()
        irelandPickAPump.clearCache()
        moldovaAnre.clearCache()
        romaniaPeco.clearCache()
        serbiaNis.clearCache()
        mexicoCre.clearCache()
        argentinaEnergia.clearCache()
        spainMinetur.clearCache()
        germanyTankerkoenig.clearCache()
        austriaEControl.clearCache()
        belgiumOfficial.clearCache()
        usaEia.clearCache()
        franceRadars.clearCache()
        // Lufop keeps a 30-day memory+disk cache (free-tier rate limit); wipe only via CacheManager.
        luxembourgRadars.clearCache()
        overpass.clearCache()
    }

    // POI deduplication/merge is centralized in `PoiMerger` so the map cache and selectors
    // use the same “close enough + similar enough” matching rules.

    override suspend fun getGasStations(
        latitude: Double,
        longitude: Double,
        viewport: MapViewport?
    ): List<Poi> {
        val settings = settingsManager.settings.value

        val radiusKm = viewport?.let {
            radiusKmFromMapViewport(
                latitude,
                longitude,
                it
            ).coerceIn(1, 50)
        } ?: 10

        val isoCountries = getCountryCodes(
            latitude = latitude,
            longitude = longitude,
            radiusKm = radiusKm,
            hasViewport = viewport != null
        )

        val providers = resolveEffectiveProviders(settings, isoCountries)

        if (providers.isEmpty()) {
            traceProvider(
                phase = ProviderTracePhase.Skipped,
                message = "getGasStations: no effective providers",
                countries = isoCountries,
            )
            return emptyList()
        }

        traceProviderResolved(
            source = "getGasStations",
            providers = providers,
            countries = isoCountries,
            categories = setOf(PoiCategory.Gas),
            selectionMode = settings.poiProviderSelectionMode.name,
            radiusKm = radiusKm,
        )

        val request = PoiSearchRequest(
            latitude = latitude,
            longitude = longitude,
            viewport = viewport,
            categories = setOf(PoiCategory.Gas),
            skipFilters = true,
        )
        val providerCategories = providers.associateWith { providerType ->
            setOf(PoiCategory.Gas).intersect(getProvider(providerType).supportedCategories())
        }.filterValues { it.isNotEmpty() }
        val (fetchedPois, _) = fetchPoisFromProviders(
            request = request,
            providerCategories = providerCategories,
            allProviders = providers,
        )

        var result = PoiMerger.mergePois(fetchedPois)
        result = enrichBrandsFromSupermarkets(
            pois = result,
            latitude = latitude,
            longitude = longitude,
            viewport = viewport
        )
        result = enrichNationalReferencePrices(
            pois = result,
            providers = providers,
            centerLat = latitude,
            centerLon = longitude
        )
        result = StationMapFilters.apply(
            settings = settings,
            pois = result,
            providers = providers,
            skipWhenOnlyOverpass = false,
        )
        Log.d("SelectorPoiProvider", "selected=$providers lat=$latitude lon=$longitude -> ${result.size} pois (energy+power+operator+connector filter)")
        return result
    }

    private suspend fun enrichPriceRatings(pois: List<Poi>): List<Poi> {
        val repo = historyRepo ?: return pois
        val now = System.currentTimeMillis()
        return pois.map { poi ->
            if (poi.poiCategory != PoiCategory.Gas) return@map poi

            // Record current prices for history
            repo.recordFromPoi(poi, now)

            // Attach rating if possible (based on primary fuel)
            val primaryFuel = poi.fuelPrices?.firstOrNull { !it.outOfStock }?.let { MapPoiFilter.fuelNameToId(it.fuelName) }
            val rating = if (primaryFuel != null) {
                repo.getPriceRating(poi.id, primaryFuel, nowMs = now)
            } else null

            if (rating != null) poi.copy(priceRating = rating) else poi
        }
    }

    /**
     * When OpenVan.camp is enabled, attach reference fuel prices (weekly averages) to gas POIs
     * in countries known for having reference prices (e.g. Luxembourg, Portugal, Italy, etc.).
     */
    private suspend fun enrichNationalReferencePrices(
        pois: List<Poi>,
        providers: Set<PoiProviderType>,
        centerLat: Double,
        centerLon: Double
    ): List<Poi> {
        if (PoiProviderType.OpenVanCamp !in providers) return pois

        // Determine target countries from search center
        val regions = ParkingRegion.allContaining(centerLat, centerLon)
        if (regions.isEmpty()) return pois

        var enrichedPois = pois
        regions.forEach { region ->
            val iso = region.countryCode
            if (!FuelPriceRegistry.hasReferencePrice(iso)) return@forEach

            val prices = try {
                openVanCampClient.getReferenceFuelPrices(iso)?.takeIf { it.isNotEmpty() } ?: return@forEach
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                return@forEach
            }

            enrichedPois = enrichedPois.map { p ->
                if (p.isElectric) return@map p
                val cat = p.poiCategory ?: PoiCategory.Gas
                if (cat != PoiCategory.Gas) return@map p
                if (!region.contains(p.latitude, p.longitude)) return@map p
                if (!p.fuelPrices.isNullOrEmpty()) return@map p

                p.copy(
                    fuelPrices = prices,
                    source = when (val s = p.source) {
                        null -> "OpenVan.camp ($iso official price)"
                        else -> "$s + OpenVan.camp ($iso official price)"
                    }
                )
            }
        }
        return enrichedPois
    }

    private fun isProviderTraceEnabled(): Boolean =
        settingsManager.settings.value.debugLoggingEnabled || settingsManager.settings.value.debugBarEnabled

    private fun traceProvider(
        phase: ProviderTracePhase,
        message: String,
        effectiveProviders: List<String> = emptyList(),
        fetchedProviders: List<String> = emptyList(),
        countries: List<String> = emptyList(),
        categories: List<String> = emptyList(),
        provider: String? = null,
        poiCount: Int? = null,
        durationMs: Long? = null,
        errors: List<String> = emptyList(),
    ) {
        if (!isProviderTraceEnabled()) return
        ProviderTraceStore.add(
            ProviderTraceEntry(
                id = System.nanoTime().toString(),
                timestamp = System.currentTimeMillis(),
                phase = phase,
                message = message,
                effectiveProviders = effectiveProviders,
                fetchedProviders = fetchedProviders,
                countries = countries,
                categories = categories,
                provider = provider,
                poiCount = poiCount,
                durationMs = durationMs,
                errors = errors,
            ),
        )
    }

    private fun traceProviderResolved(
        source: String,
        providers: Set<PoiProviderType>,
        countries: List<String>,
        categories: Set<PoiCategory>,
        selectionMode: String,
        radiusKm: Int,
    ) {
        traceProvider(
            phase = ProviderTracePhase.Resolved,
            message = "$source ($selectionMode, r=${radiusKm}km)",
            effectiveProviders = providers.map { it.name }.sorted(),
            countries = countries.distinct().sorted(),
            categories = categories.map { it.name }.sorted(),
        )
    }

    private fun traceProviderFetchPlanned(
        source: String,
        effectiveProviders: Set<PoiProviderType>,
        providerCategories: Map<PoiProviderType, Set<PoiCategory>>,
        geoCovered: Boolean,
    ) {
        val plan = providerCategories.entries.joinToString { (p, cats) ->
            "${p.name}:${cats.joinToString { it.name }}"
        }
        traceProvider(
            phase = ProviderTracePhase.FetchPlanned,
            message = "$source geoCovered=$geoCovered → $plan",
            effectiveProviders = effectiveProviders.map { it.name }.sorted(),
            fetchedProviders = providerCategories.keys.map { it.name }.sorted(),
            categories = providerCategories.values.flatten().map { it.name }.distinct().sorted(),
        )
    }

    private suspend fun enrichBrandsFromSupermarkets(
        pois: List<Poi>,
        latitude: Double,
        longitude: Double,
        viewport: MapViewport?
    ): List<Poi> {
        val gasStations = pois.filter { it.poiCategory == PoiCategory.Gas }
        if (gasStations.isEmpty()) return pois

        val hasAnyNoBrand = gasStations.any { PoiMerger.hasNoBrand(it) }
        if (!hasAnyNoBrand) return pois

        val radiusKm = viewport?.let { v ->
            radiusKmFromMapViewport(latitude, longitude, v).coerceIn(1, 50)
        } ?: 10

        val nowMs = System.currentTimeMillis()
        val latDelta = radiusKm / 111.0
        val lonDelta = radiusKm / (111.0 * cos(latitude * PI / 180.0))
        val latMin = latitude - latDelta
        val latMax = latitude + latDelta
        val lonMin = longitude - lonDelta
        val lonMax = longitude + lonDelta

        var coverage = synchronized(cacheLock) {
            computePoiCoverage(
                regions = supermarketEnrichRegions,
                centerLat = latitude,
                centerLng = longitude,
                requiredRadiusKm = radiusKm,
                providers = setOf(PoiProviderType.Overpass),
                categoriesToFetch = setOf(PoiCategory.Supermarket),
                nowMs = nowMs,
            )
        }

        if (!coverage.fullyCovered) {
            hydrateSupermarketEnrichFromRoom(
                latitude = latitude,
                longitude = longitude,
                radiusKm = radiusKm,
                latMin = latMin,
                latMax = latMax,
                lonMin = lonMin,
                lonMax = lonMax,
                nowMs = nowMs,
            )
            coverage = synchronized(cacheLock) {
                computePoiCoverage(
                    regions = supermarketEnrichRegions,
                    centerLat = latitude,
                    centerLng = longitude,
                    requiredRadiusKm = radiusKm,
                    providers = setOf(PoiProviderType.Overpass),
                    categoriesToFetch = setOf(PoiCategory.Supermarket),
                    nowMs = nowMs,
                )
            }
        }

        val supermarkets = if (coverage.fullyCovered) {
            // Covered (including negative/empty) — never re-query Overpass.
            synchronized(cacheLock) {
                supermarketEnrichCache.values.filter {
                    it.latitude in latMin..latMax && it.longitude in lonMin..lonMax
                }
            }
        } else {
            fetchSupermarketsSingleFlight(
                latitude = latitude,
                longitude = longitude,
                radiusKm = radiusKm,
                viewport = viewport,
                latMin = latMin,
                latMax = latMax,
                lonMin = lonMin,
                lonMax = lonMax,
                nowMs = nowMs,
            )
        }

        return PoiMerger.enrichBrandsFromSupermarkets(pois, supermarkets)
    }

    private suspend fun hydrateSupermarketEnrichFromRoom(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        latMin: Double,
        latMax: Double,
        lonMin: Double,
        lonMax: Double,
        nowMs: Long,
    ) {
        val minLoadedAtMs = nowMs - POI_CACHE_TTL_AMENITY_MS
        val diskRegions = try {
            supermarketEnrichRegionDao.getRegionsFresherThan(minLoadedAtMs)
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to load supermarket enrich regions", e)
            emptyList()
        }
        if (diskRegions.isEmpty()) return

        val memoryRegions = diskRegions.map { entity ->
            toSupermarketEnrichLoadedRegion(entity)
        }
        val covering = findCoveringRegion(memoryRegions, latitude, longitude, radiusKm) ?: return

        val diskPois = try {
            poiCacheDao.getPoisInRegion(
                latMin = latMin,
                latMax = latMax,
                lonMin = lonMin,
                lonMax = lonMax,
                minUpdatedAtMs = minLoadedAtMs,
            ).mapNotNull { entity ->
                try {
                    val poi = json.decodeFromString<Poi>(entity.poiJson)
                    if (poi.poiCategory == PoiCategory.Supermarket) poi else null
                } catch (_: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to load supermarket enrich POIs", e)
            emptyList()
        }

        synchronized(cacheLock) {
            diskPois.forEach { supermarketEnrichCache[it.id] = it }
            val existing = findCoveringRegion(supermarketEnrichRegions, latitude, longitude, radiusKm)
            if (existing == null) {
                supermarketEnrichRegions.add(covering)
                while (supermarketEnrichRegions.size > 12) {
                    val farthest = supermarketEnrichRegions.maxBy { r ->
                        haversineKm(r.centerLat, r.centerLng, latitude, longitude)
                    }
                    supermarketEnrichRegions.remove(farthest)
                }
            }
        }
    }

    private suspend fun fetchSupermarketsSingleFlight(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        viewport: MapViewport?,
        latMin: Double,
        latMax: Double,
        lonMin: Double,
        lonMax: Double,
        nowMs: Long,
    ): List<Poi> {
        val key = supermarketEnrichFlightKey(latitude, longitude, radiusKm)
        val deferred = supermarketEnrichFetchMutex.withLock {
            supermarketEnrichInFlight[key] ?: async {
                fetchAndPersistSupermarkets(
                    latitude = latitude,
                    longitude = longitude,
                    radiusKm = radiusKm,
                    viewport = viewport,
                    nowMs = nowMs,
                )
            }.also { created ->
                supermarketEnrichInFlight[key] = created
                created.invokeOnCompletion {
                    launch {
                        supermarketEnrichFetchMutex.withLock {
                            if (supermarketEnrichInFlight[key] === created) {
                                supermarketEnrichInFlight.remove(key)
                            }
                        }
                    }
                }
            }
        }
        val fetched = deferred.await()
        return fetched.filter {
            it.latitude in latMin..latMax && it.longitude in lonMin..lonMax
        }
    }

    private suspend fun fetchAndPersistSupermarkets(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        viewport: MapViewport?,
        nowMs: Long,
    ): List<Poi> {
        val fetchedSupermarkets = try {
            overpass.search(
                PoiSearchRequest(
                    latitude = latitude,
                    longitude = longitude,
                    viewport = viewport,
                    categories = setOf(PoiCategory.Supermarket),
                    skipFilters = true,
                ),
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            // Do NOT record coverage on failure — a 429/timeout used to poison the
            // region for AMENITY_MS (7 days) and permanently skip brand enrich.
            Log.e("SelectorPoiProvider", "Failed to fetch supermarkets from Overpass", e)
            return emptyList()
        }.filter { it.poiCategory == PoiCategory.Supermarket }

        synchronized(cacheLock) {
            fetchedSupermarkets.forEach { supermarketEnrichCache[it.id] = it }
            recordSupermarketEnrichRegion(
                latitude = latitude,
                longitude = longitude,
                radiusKm = radiusKm,
                loadedAtMs = nowMs,
            )
        }

        try {
            supermarketEnrichRegionDao.insertRegion(
                SupermarketEnrichRegionEntity(
                    centerLat = latitude,
                    centerLng = longitude,
                    maxRadiusKmLoaded = radiusKm,
                    loadedAtMs = nowMs,
                ),
            )
            if (fetchedSupermarkets.isNotEmpty()) {
                poiCacheDao.insertPois(
                    fetchedSupermarkets.map { poi ->
                        PoiCacheEntity(
                            id = poi.id,
                            latitude = poi.latitude,
                            longitude = poi.longitude,
                            name = poi.name,
                            address = poi.address,
                            poiJson = json.encodeToString(poi),
                            updatedAtMs = nowMs,
                        )
                    },
                )
            }
        } catch (e: Exception) {
            Log.e("SelectorPoiProvider", "Failed to persist supermarket enrich cache", e)
        }

        return fetchedSupermarkets
    }

    private fun recordSupermarketEnrichRegion(
        latitude: Double,
        longitude: Double,
        radiusKm: Int,
        loadedAtMs: Long,
    ) {
        val covering = findCoveringRegion(
            supermarketEnrichRegions,
            latitude,
            longitude,
            radiusKm,
        )
        val updated = mergeLoadedRegion(
            existing = covering,
            centerLat = latitude,
            centerLng = longitude,
            requiredRadiusKm = radiusKm,
            loadedAtMs = loadedAtMs,
            fetchedProviders = setOf(PoiProviderType.Overpass),
            fetchedCategories = setOf(PoiCategory.Supermarket),
        )
        if (covering != null) {
            val idx = supermarketEnrichRegions.indexOf(covering)
            if (idx >= 0) supermarketEnrichRegions[idx] = updated
        } else {
            supermarketEnrichRegions.add(updated)
        }
        while (supermarketEnrichRegions.size > 12) {
            val farthest = supermarketEnrichRegions.maxBy { r ->
                haversineKm(r.centerLat, r.centerLng, latitude, longitude)
            }
            supermarketEnrichRegions.remove(farthest)
        }
    }
}

/** Coarse key so parallel enrich callers for the same area share one Overpass flight. */
internal fun supermarketEnrichFlightKey(latitude: Double, longitude: Double, radiusKm: Int): String {
    val lat = (latitude * 100.0).toInt()
    val lon = (longitude * 100.0).toInt()
    return "$lat,$lon,$radiusKm"
}

internal fun toSupermarketEnrichLoadedRegion(entity: SupermarketEnrichRegionEntity): LoadedPoiRegion =
    LoadedPoiRegion(
        centerLat = entity.centerLat,
        centerLng = entity.centerLng,
        maxRadiusKmLoaded = entity.maxRadiusKmLoaded,
        loadedAtMs = entity.loadedAtMs,
        loadedProviders = setOf(PoiProviderType.Overpass),
        loadedCategories = setOf(PoiCategory.Supermarket),
        categoryLoadedAtMs = mapOf(PoiCategory.Supermarket to entity.loadedAtMs),
    )
