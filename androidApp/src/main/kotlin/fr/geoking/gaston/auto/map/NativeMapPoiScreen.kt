package fr.geoking.gaston.auto.map

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarLocation
import androidx.car.app.model.ItemList
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Template
import androidx.car.app.model.PlaceListMapTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.lifecycleScope
import fr.geoking.gaston.R
import fr.geoking.gaston.entitlements.Feature
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.StationMapFilters
import fr.geoking.gaston.community.CommunityPoiRepository
import fr.geoking.gaston.community.FavoritesRepository
import fr.geoking.gaston.di.MapDeps
import fr.geoking.gaston.poi.MapPoiFilter
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiMerger
import fr.geoking.gaston.poi.PoiSearchRequest
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.getProviderIfStationsWanted
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.api.belib.matchAvailabilityToPois
import fr.geoking.gaston.api.traffic.TrafficEvent
import fr.geoking.gaston.api.traffic.TrafficProviderFactory
import fr.geoking.gaston.effectiveIrvePowerLevels
import fr.geoking.gaston.effectiveMapEnergyFilterIds
import fr.geoking.gaston.effectiveProvidersAt
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.shared.location.approxDistanceKm
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import fr.geoking.gaston.auto.poi.AutoPoiUiHelper
import fr.geoking.gaston.auto.mapMenuTitleForSettings
import fr.geoking.gaston.auto.radarTrafficDetectionActions
import fr.geoking.gaston.auto.safeCarTemplate
import fr.geoking.gaston.auto.actionSettingsIcon
import fr.geoking.gaston.auto.addMapRefreshIfRoom
import fr.geoking.gaston.auto.cheapestFilterAction
import fr.geoking.gaston.auto.settings.map.AutoMapSettingsScreen
import fr.geoking.gaston.ui.map.components.AutoMapCamera
import fr.geoking.gaston.ui.map.components.AutoTrafficOverlay

/**
 * POI map using the host-rendered [PlaceListMapTemplate] (Google Maps on Android Auto).
 *
 * Map camera orientation (north-up vs heading-up), zoom, and bearing are controlled by the
 * host — the app cannot rotate this map. Use [CustomMapPoiScreen] for north-up / heading-up toggle.
 */
class NativeMapPoiScreen(
    carContext: CarContext,
    private val poiProvider: PoiProvider,
    private val availabilityProviderFactory: BorneAvailabilityProviderFactory,
    private val settingsManager: SettingsManager,
    private val communityRepo: CommunityPoiRepository? = null,
    private val favoritesRepo: FavoritesRepository? = null,
    private val title: String = carContext.getString(R.string.dashboard_nearby_stations),
    private val mapDeps: MapDeps? = null,
    private val trafficProviderFactory: TrafficProviderFactory? = mapDeps?.trafficProviderFactory,
) : Screen(carContext), DefaultLifecycleObserver {

    private var pois: List<Poi> = emptyList()
    private var trafficEvents: List<TrafficEvent> = emptyList()
    private var trafficPois: List<Poi> = emptyList()
    private var availabilityByPoiId: Map<String, StationAvailabilitySummary> = emptyMap()
    private var favoriteIds: Set<String> = emptySet()
    private var isLoading = true
    private var searchLat: Double = settingsManager.settings.value.lastKnownLat ?: 48.8566
    private var searchLon: Double = settingsManager.settings.value.lastKnownLon ?: 2.3522
    private var sortByPrice: Boolean = false
    private var refreshJob: Job? = null
    private var loadPoisJob: Job? = null
    private var loadPoisGeneration: Int = 0
    private var isCheapestFilterActive: Boolean = false
    private var isMenuVisible: Boolean = true

    init {
        lifecycle.addObserver(this)
        lifecycleScope.launch {
            settingsManager.settings
                .map { s ->
                    Triple(
                        s.selectedPoiProviders,
                        s.selectedMapEnergyTypes,
                        s.effectiveProvidersAt(searchLat, searchLon)
                    )
                }
                .distinctUntilChanged()
                .collectLatest {
                    loadPois()
                }
        }
    }

    private fun getFilteredPois(currentSettings: AppSettings): List<Poi> {
        val effectiveProviders = currentSettings.effectiveProvidersAt(searchLat, searchLon)
        val allPois = pois + trafficPois
        val basePois = StationMapFilters.apply(
            settings = currentSettings,
            pois = allPois,
            providers = effectiveProviders,
            skipWhenOnlyOverpass = true
        )

        // Host PlaceListMap has no zoom/size API; clip to the same nearby search radius.
        val maxKm = AutoMapCamera.DEFAULT_NEARBY_SEARCH_RADIUS_KM.toDouble()
        val visiblePois = basePois.filter { poi ->
            approxDistanceKm(searchLat, searchLon, poi.latitude, poi.longitude) <= maxKm
        }

        return if (isCheapestFilterActive) {
            val fuelIds = currentSettings.effectiveMapEnergyFilterIds() - "electric"
            val isLuxembourg = fr.geoking.gaston.countryCodesAtMapPosition(searchLat, searchLon).contains("LU")
            MapPoiFilter.filterCheapest(
                pois = visiblePois,
                selectedFuelIds = fuelIds,
                isLuxembourg = isLuxembourg,
                fromLat = searchLat,
                fromLon = searchLon,
                limit = MapPoiFilter.CAR_CHEAPEST_COUNT,
            )
        } else {
            visiblePois
        }
    }

    private fun loadPois(showLoading: Boolean = true, overrideLat: Double? = null, overrideLon: Double? = null, clearCache: Boolean = false) {
        loadPoisJob?.cancel()
        val gen = ++loadPoisGeneration
        loadPoisJob = lifecycleScope.launch {
            if (clearCache) {
                try {
                    poiProvider.clearCache()
                } catch (_: Exception) {}
                pois = emptyList()
            }
            if (showLoading) {
                isLoading = true
                invalidate()
            }

            val (lat, lon) = if (overrideLat != null && overrideLon != null) {
                overrideLat to overrideLon
            } else {
                LocationHelper.getInitialLocation(carContext, settingsManager)
            }

            searchLat = lat
            searchLon = lon

            val settings = settingsManager.settings.value
            trafficEvents = AutoTrafficOverlay.loadEvents(
                factory = trafficProviderFactory ?: mapDeps?.trafficProviderFactory,
                settings = settings,
                centerLat = lat,
                centerLon = lon,
                viewport = null,
            )
            trafficPois = AutoTrafficOverlay.toMapPois(trafficEvents)

            try {
                poiProvider.searchFlow(
                    PoiSearchRequest(
                        latitude = lat,
                        longitude = lon,
                        viewport = null,
                        categories = emptySet(),
                        skipFilters = true,
                    )
                ).collect { result ->
                    pois = PoiMerger.mergeInto(pois, result.pois)
                        .sortedBy { approxDistanceKm(lat, lon, it.latitude, it.longitude) }
                        .take(200)
                    val provider = availabilityProviderFactory.getProviderIfStationsWanted(settings, lat, lon)
                    if (provider != null) {
                        val availabilities = try {
                            provider.getAvailability(lat, lon, 10)
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            emptyList()
                        }
                        availabilityByPoiId = matchAvailabilityToPois(availabilities, pois)
                    }
                    isLoading = false
                    invalidate()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("NativeMapPoiScreen", "loadPois failed", e)
            } finally {
                if (gen == loadPoisGeneration) {
                    isLoading = false
                    invalidate()
                }
            }
        }
    }

    override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
        loadPoisJob?.cancel()
        isLoading = false
        lifecycleScope.launch {
            favoriteIds = favoritesRepo?.getFavorites()?.map { it.id }?.toSet() ?: emptySet()
            invalidate()
        }
        startRefreshLoop()
    }

    override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
        stopRefreshLoop()
    }

    private fun startRefreshLoop() {
        stopRefreshLoop()
        refreshJob = lifecycleScope.launch {
            while (true) {
                delay(30_000)
                val location = LocationHelper.getCurrentLocation(carContext)
                if (location != null) {
                    loadPois(showLoading = false, overrideLat = location.latitude, overrideLon = location.longitude)
                } else {
                    loadPois(showLoading = false)
                }
            }
        }
    }

    private fun stopRefreshLoop() {
        refreshJob?.cancel()
        refreshJob = null
    }

    override fun onGetTemplate(): Template = safeCarTemplate(carContext, "NativeMapPoiScreen", "PlaceListMapTemplate") {
        val currentSettings = settingsManager.settings.value
        val effectiveEnergies = currentSettings.effectiveMapEnergyFilterIds()
        val hasFuelFilter = (effectiveEnergies - "electric").isNotEmpty()
        val effectivePowerLevels = currentSettings.effectiveIrvePowerLevels()

        val actionStripBuilder = ActionStrip.Builder()
        var actionCount = 0

        val fuelIdsForFilter = effectiveEnergies - "electric"
        if (hasFuelFilter && (isCheapestFilterActive || pois.any { p -> p.fuelPrices?.any { MapPoiFilter.fuelNameToId(it.fuelName) in fuelIdsForFilter } == true })) {
            actionStripBuilder.addAction(
                carContext.cheapestFilterAction(isCheapestFilterActive) {
                    if (isCheapestFilterActive) {
                        isCheapestFilterActive = false
                        sortByPrice = false
                    } else {
                        isCheapestFilterActive = true
                        sortByPrice = true
                        invalidate()
                        val cheapestCount = getFilteredPois(currentSettings).size
                        carContext.getCarService(androidx.car.app.AppManager::class.java)
                            .showToast(carContext.getString(R.string.cheapest_stations_toast, cheapestCount), CarToast.LENGTH_SHORT)
                    }
                    invalidate()
                }
            )
            actionCount++
        }

        actionStripBuilder.addAction(
            Action.Builder()
                .setIcon(carContext.actionSettingsIcon())
                .setOnClickListener {
                    screenManager.push(
                        AutoMapSettingsScreen(
                            carContext,
                            settingsManager,
                            getMapDeps = { mapDeps },
                        ),
                    )
                }
                .build()
        )
        actionCount++

        val detectionActions = carContext.radarTrafficDetectionActions(currentSettings, settingsManager) {
            invalidate()
        }
        detectionActions.forEach { actionStripBuilder.addAction(it) }
        actionCount += detectionActions.size
        // Host cap 4: optional cheapest + settings + detection(s); Refresh only if a slot remains.
        actionStripBuilder.addMapRefreshIfRoom(
            carContext = carContext,
            currentActionCount = actionCount,
        ) {
            loadPois(clearCache = true)
        }
        val actionStrip = actionStripBuilder.build()

        val anchorPlace = Place.Builder(CarLocation.create(searchLat, searchLon))
            .setMarker(PlaceMarker.Builder().setColor(CarColor.RED).build())
            .build()

        val menuTitle = carContext.mapMenuTitleForSettings(currentSettings, title)

        // PlaceListMapTemplate: loading and item list are mutually exclusive (see Builder.build()).
        if (isLoading) {
            return@safeCarTemplate PlaceListMapTemplate.Builder()
                .setTitle(menuTitle)
                .setHeaderAction(Action.BACK)
                .setActionStrip(actionStrip)
                .setLoading(true)
                .setAnchor(anchorPlace)
                .build()
        }

        val rawListLimit = try {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        } catch (_: Exception) {
            6
        }
        val entitlementLimit = settingsManager.entitlements.limit(Feature.AutoStationList)
        val listLimit = minOf(rawListLimit, entitlementLimit)

        val noItemsMessage = if (isLoading) {
            carContext.getString(R.string.poi_searching)
        } else {
            carContext.getString(R.string.poi_no_results)
        }

        val itemListBuilder = ItemList.Builder()
            .setNoItemsMessage(noItemsMessage)

        // Same POIs as the map (radar / traffic / stations); distance order for mixed layers.
        val filteredPois = getFilteredPois(currentSettings)

        val fuelIds = effectiveEnergies - "electric"
        val sortedPois = MapPoiFilter.sortPois(
            pois = filteredPois,
            lat = searchLat,
            lon = searchLon,
            sortByPrice = sortByPrice,
            selectedFuelIds = fuelIds
        )

        val poisWithPrices = if (fuelIds.isNotEmpty()) {
            sortedPois.filter { p -> p.fuelPrices?.any { MapPoiFilter.fuelNameToId(it.fuelName) in fuelIds } == true }
                .take(listLimit.coerceAtMost(5))
        } else emptyList()

        val otherPois = sortedPois.filter { it !in poisWithPrices }.take(listLimit - poisWithPrices.size)
        val displayPois = (poisWithPrices + otherPois).sortedBy { approxDistanceKm(searchLat, searchLon, it.latitude, it.longitude) }

        if (isMenuVisible) {
            displayPois.take(listLimit).forEach { item ->
                val availability = availabilityByPoiId[item.id]
                val isFav = item.id in favoriteIds
                itemListBuilder.addItem(
                    AutoPoiUiHelper.buildPoiRow(
                        carContext = carContext,
                        poi = item,
                        availability = availability,
                        effectiveEnergyTypes = effectiveEnergies,
                        effectivePowerLevels = effectivePowerLevels,
                        distanceFromLatLon = searchLat to searchLon,
                        includePlace = true,
                        isFavorite = isFav,
                    ) {
                        loadPoisJob?.cancel()
                        isLoading = false
                        screenManager.push(
                            PlaceListMapStationDetailScreen(
                                carContext = carContext,
                                poi = item,
                                availability = availability,
                                searchLat = searchLat,
                                searchLon = searchLon,
                                effectiveEnergies = effectiveEnergies,
                                effectivePowerLevels = effectivePowerLevels,
                                favoritesRepo = favoritesRepo,
                            )
                        )
                    }
                )
            }
        }

        PlaceListMapTemplate.Builder()
            .setTitle(menuTitle)
            .setHeaderAction(Action.BACK)
            .setActionStrip(actionStrip)
            .setLoading(false)
            .setItemList(itemListBuilder.build())
            .setAnchor(anchorPlace)
            .build()
    }
}
