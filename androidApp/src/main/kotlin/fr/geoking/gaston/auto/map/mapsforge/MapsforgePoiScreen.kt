package fr.geoking.gaston.auto.map.mapsforge

import android.graphics.Rect
import android.util.Log
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MapController
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.Priority
import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FuelCard
import fr.geoking.gaston.R
import fr.geoking.gaston.entitlements.Feature
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.StationMapFilters
import fr.geoking.gaston.VehicleType
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.api.belib.matchAvailabilityToPois
import fr.geoking.gaston.api.geocoding.GeocodingClient
import fr.geoking.gaston.api.routing.RoutePlanner
import fr.geoking.gaston.api.routing.RoutingClient
import fr.geoking.gaston.api.traffic.TrafficEvent
import fr.geoking.gaston.api.traffic.TrafficProviderFactory
import fr.geoking.gaston.ui.map.components.AutoTrafficOverlay
import fr.geoking.gaston.ui.map.components.AutoMapCamera
import fr.geoking.gaston.ui.map.components.AutoMapHeading
import fr.geoking.gaston.ui.map.components.AutoMapPoiHitTest
import fr.geoking.gaston.auto.settings.map.AutoMapSettingsScreen
import fr.geoking.gaston.auto.poi.AutoPoiUiHelper
import fr.geoking.gaston.ui.map.components.MapOrientationMode
import fr.geoking.gaston.auto.actionCompassIcon
import fr.geoking.gaston.auto.menuVisibilityAction
import fr.geoking.gaston.auto.actionSettingsIcon
import fr.geoking.gaston.auto.actionZoomInIcon
import fr.geoking.gaston.auto.actionZoomOutIcon
import fr.geoking.gaston.auto.addMapRefreshIfRoom
import fr.geoking.gaston.auto.cheapestFilterAction
import fr.geoking.gaston.auto.compassArrowSector
import fr.geoking.gaston.auto.map.maplibre.resolveAutoRasterTileUrl
import fr.geoking.gaston.auto.mapMenuTitleForSettings
import fr.geoking.gaston.auto.radarTrafficDetectionActions
import fr.geoking.gaston.auto.safeCarTemplate
import fr.geoking.gaston.ui.map.components.shouldAddTrailPoint
import fr.geoking.gaston.ui.map.components.shouldRedrawFromMovement
import fr.geoking.gaston.ui.map.components.shouldRequeryForViewportChange
import fr.geoking.gaston.ui.map.components.shouldRequeryPois
import fr.geoking.gaston.community.CommunityPoiRepository
import fr.geoking.gaston.community.FavoritesRepository
import fr.geoking.gaston.countryCodesAtMapPosition
import fr.geoking.gaston.di.MapDeps
import fr.geoking.gaston.effectiveIrvePowerLevels
import fr.geoking.gaston.effectiveMapEnergyFilterIds
import fr.geoking.gaston.effectiveProvidersAt
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.filterPoisByViewport
import fr.geoking.gaston.poi.LoadedPoiRegion
import fr.geoking.gaston.poi.MapPoiFilter
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiMerger
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.PoiProviderError
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.poi.PoiSearchRequest
import fr.geoking.gaston.poi.getProviderIfStationsWanted
import fr.geoking.gaston.poi.mergeLoadedRegion
import fr.geoking.gaston.toll.TollCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * POI map screen rendered with Mapsforge vector/raster surface renderer [CarMapsforgeRenderer].
 */
class MapsforgePoiScreen(
    carContext: CarContext,
    private val poiProvider: PoiProvider,
    private val availabilityProviderFactory: BorneAvailabilityProviderFactory,
    private val settingsManager: SettingsManager,
    private val routePlanner: RoutePlanner? = null,
    private val routingClient: RoutingClient? = null,
    private val tollCalculator: TollCalculator? = null,
    private val trafficProviderFactory: TrafficProviderFactory? = null,
    private val geocodingClient: GeocodingClient? = null,
    private val communityRepo: CommunityPoiRepository? = null,
    private val favoritesRepo: FavoritesRepository? = null,
    private val title: String = carContext.getString(R.string.dashboard_nearby_stations),
    private val itineraryPoints: List<Pair<Double, Double>> = emptyList(),
    private val mapDeps: MapDeps? = null
) : Screen(carContext), SurfaceCallback, DefaultLifecycleObserver {

    private val mapManager = MapsforgeMapManager(carContext)
    private var pois: List<Poi> = emptyList()
    private var errors: List<PoiProviderError> = emptyList()
    private var availabilityByPoiId: Map<String, StationAvailabilitySummary> = emptyMap()
    private var favoriteIds: Set<String> = emptySet()
    private var isLoading = true
    private var isQueryPending = false
    private var queryGeneration: Int = 0
    private var searchLat: Double = settingsManager.settings.value.lastKnownLat ?: 48.8566
    private var searchLon: Double = settingsManager.settings.value.lastKnownLon ?: 2.3522
    private var zoom: Int = AutoMapCamera.DEFAULT_ZOOM
    private var sortByPrice: Boolean = false
    private var isCheapestFilterActive: Boolean = false
    private var isMenuVisible: Boolean = true
    private var currentVisibleArea: Rect? = null
    private var mapWidthPx: Int = 800
    private var mapHeightPx: Int = 480

    private var surfaceRenderer: CarMapsforgeRenderer? = null
    private var headingUpdateJob: Job? = null
    private var orientationMode: MapOrientationMode = MapOrientationMode.HeadingUp
    private var lastKnownBearingDegrees: Float = 0f
    private var lastCompassSector: Int = 0
    private var lastMapOrientationUpdateMillis: Long = 0
    private val historyPoints = mutableListOf<Pair<Double, Double>>()

    private val searchCenterFlow = MutableStateFlow(searchLat to searchLon)

    private var lastCameraFitWidth: Int = 0
    private var lastCameraFitHeight: Int = 0
    private var hasAppliedVisibleAreaCamera: Boolean = false
    private var lastAppliedSearchLat: Double = searchLat
    private var lastAppliedSearchLon: Double = searchLon
    private var lastAppliedZoom: Int = zoom
    private var lastSyncedPoiIds: List<String> = emptyList()
    private var visibleAreaCameraJob: Job? = null
    private var mapSelectedPoi: Poi? = null
    private var lastQueryCoverage: LoadedPoiRegion? = null
    private var lastRedrawPosition: Pair<Double, Double>? = null
    private var trafficEvents: List<TrafficEvent> = emptyList()
    private var trafficPois: List<Poi> = emptyList()
    /** One missing-region MessageTemplate push per Mapsforge session. */
    private var missingRegionPromptShownThisSession: Boolean = false

    private fun openStationDetail(poi: Poi, availability: StationAvailabilitySummary?) {
        loadPoisJob?.cancel()
        isQueryPending = false
        isLoading = false
        val settings = settingsManager.settings.value
        val energies = settings.effectiveMapEnergyFilterIds()
        val powerLevels = settings.effectiveIrvePowerLevels()
        mapSelectedPoi = poi
        lastAppliedSearchLat = poi.latitude
        lastAppliedSearchLon = poi.longitude
        lastAppliedZoom = zoom
        surfaceRenderer?.updateLocation(poi.latitude, poi.longitude, zoom)
        syncRendererWithMapState()
        screenManager.push(
            MapsforgeStationDetailScreen(
                carContext = carContext,
                poi = poi,
                availability = availability,
                searchLat = searchLat,
                searchLon = searchLon,
                zoom = zoom,
                orientationMode = orientationMode,
                bearing = lastKnownBearingDegrees,
                effectiveEnergies = energies,
                effectivePowerLevels = powerLevels,
                settingsManager = settingsManager,
                mapManager = mapManager,
                favoritesRepo = favoritesRepo,
                onDisposed = {
                    mapSelectedPoi = null
                    lastAppliedSearchLat = searchLat
                    lastAppliedSearchLon = searchLon
                    surfaceRenderer?.updateLocation(searchLat, searchLon, zoom)
                    syncRendererWithMapState()
                    invalidate()
                }
            )
        )
    }

    init {
        lifecycle.addObserver(this)
        lifecycleScope.launch {
            combine(settingsManager.settings, searchCenterFlow) { s, (la, lo) ->
                PoiFetchSettings(
                    s.effectiveProvidersAt(la, lo),
                    s.useVehicleFilter,
                    s.fuelCard,
                    s.vehicleType,
                    s.vehicleEnergy,
                    s.selectedOverpassAmenityTypes,
                    s.mapTrafficEnabled,
                    s.selectedPoiProviders.filter { it.providesTraffic }.toSet(),
                )
            }
                .distinctUntilChanged()
                .collectLatest {
                    loadPois(showLoading = pois.isEmpty())
                }
        }
        lifecycleScope.launch {
            settingsManager.settings
                .map { s ->
                    PoiFilterSettings(
                        s.selectedMapEnergyTypes,
                        s.mapPowerLevels,
                        s.mapIrveOperators,
                        s.mapBrands,
                        s.selectedMapConnectorTypes,
                        s.vehicleGasTypes,
                        s.vehiclePowerLevels
                    )
                }
                .distinctUntilChanged()
                .collectLatest {
                    syncRendererWithMapState()
                    invalidate()
                }
        }
        lifecycleScope.launch {
            mapManager.downloadProgress.collectLatest { progress ->
                if (progress?.isComplete == true && progress.error == null) {
                    surfaceRenderer?.reloadMapsforgeDataStore()
                }
                invalidate()
            }
        }
    }

    private companion object {
        private const val VISIBLE_AREA_SIZE_DELTA_PX = 8
        private const val VISIBLE_AREA_CAMERA_DEBOUNCE_MS = 150L
    }

    private fun recordQueryCoverage(lat: Double, lon: Double) {
        lastQueryCoverage = mergeLoadedRegion(
            existing = lastQueryCoverage,
            centerLat = lat,
            centerLng = lon,
            requiredRadiusKm = currentSearchRadiusKm().toInt(),
            loadedAtMs = System.currentTimeMillis(),
            fetchedProviders = emptySet(),
            fetchedCategories = emptySet(),
        )
        lastRedrawPosition = lat to lon
    }

    private data class PoiFetchSettings(
        val providers: Set<PoiProviderType>,
        val useVehicleFilter: Boolean,
        val fuelCard: FuelCard,
        val vehicleType: VehicleType,
        val vehicleEnergy: String,
        val amenities: Set<String>,
        val mapTrafficEnabled: Boolean,
        val trafficProviders: Set<PoiProviderType>,
    )

    private data class PoiFilterSettings(
        val energies: Set<String>,
        val powerLevels: Set<Int>,
        val operators: Set<String>,
        val brands: Set<String>,
        val connectors: Set<String>,
        val vehicleGasTypes: Set<String>,
        val vehiclePowerLevels: Set<Int>
    )

    private fun getFilteredPois(currentSettings: AppSettings): List<Poi> {
        val effectiveProviders = currentSettings.effectiveProvidersAt(searchLat, searchLon)
        val allPois = pois + trafficPois
        val basePois = StationMapFilters.apply(
            settings = currentSettings,
            pois = allPois,
            providers = effectiveProviders,
            skipWhenOnlyOverpass = true
        )

        val (fitW, fitH) = mapFitSizePx()
        val visiblePois = filterPoisByViewport(
            pois = basePois,
            lat = searchLat,
            lon = searchLon,
            zoom = zoom.toFloat(),
            widthPx = fitW,
            heightPx = fitH
        )

        return if (isCheapestFilterActive) {
            val fuelIds = currentSettings.effectiveMapEnergyFilterIds() - "electric"
            val isLuxembourg = countryCodesAtMapPosition(searchLat, searchLon).contains("LU")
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

    private fun mapFitSizePx(): Pair<Int, Int> {
        val area = currentVisibleArea
        return if (area != null && area.width() > 0 && area.height() > 0) {
            area.width() to area.height()
        } else {
            mapWidthPx to mapHeightPx
        }
    }

    private fun currentSearchViewport() = mapFitSizePx().let { (w, h) ->
        AutoMapCamera.searchViewportOrNull(
            centerLat = searchLat,
            centerLon = searchLon,
            zoom = zoom,
            mapWidthPx = w,
            mapHeightPx = h,
        )
    }

    private fun currentSearchRadiusKm(): Double = mapFitSizePx().let { (w, h) ->
        AutoMapCamera.searchRadiusKm(
            centerLat = searchLat,
            centerLon = searchLon,
            zoom = zoom,
            mapWidthPx = w,
            mapHeightPx = h,
        ).toDouble()
    }

    private fun applyCameraForStations(
        userLat: Double,
        userLon: Double,
        stations: List<Poi>,
        settings: AppSettings,
        preserveZoom: Boolean = false,
    ) {
        val (fitW, fitH) = mapFitSizePx()
        val fuelIds = settings.effectiveMapEnergyFilterIds() - "electric"
        val camera = if (preserveZoom) {
            AutoMapCamera.Camera(userLat, userLon, zoom)
        } else {
            AutoMapCamera.cameraForMapFocus(
                userLat = userLat,
                userLon = userLon,
                stations = stations,
                mapWidthPx = fitW,
                mapHeightPx = fitH,
                fallbackZoom = AutoMapCamera.DEFAULT_ZOOM,
                sortByPrice = sortByPrice,
                selectedFuelIds = fuelIds,
            )
        }
        searchLat = camera.centerLat
        searchLon = camera.centerLon
        zoom = if (preserveZoom) zoom else camera.zoom
        lastAppliedSearchLat = searchLat
        lastAppliedSearchLon = searchLon
        lastAppliedZoom = zoom
    }

    private fun shouldRefitCameraForVisibleArea(area: Rect): Boolean {
        if (area.width() <= 0 || area.height() <= 0) return false
        if (!hasAppliedVisibleAreaCamera) return true
        return abs(area.width() - lastCameraFitWidth) > VISIBLE_AREA_SIZE_DELTA_PX ||
            abs(area.height() - lastCameraFitHeight) > VISIBLE_AREA_SIZE_DELTA_PX
    }

    private fun refitCameraForVisibleAreaIfNeeded() {
        val area = currentVisibleArea ?: return
        if (isLoading || !shouldRefitCameraForVisibleArea(area)) return
        val settings = settingsManager.settings.value
        val filteredPois = getFilteredPois(settings)
        if (filteredPois.isEmpty() && itineraryPoints.isEmpty()) return

        val prevLat = searchLat
        val prevLon = searchLon
        val prevZoom = zoom
        val (userLat, userLon) = searchCenterFlow.value
        if (itineraryPoints.isNotEmpty()) {
            applyCameraForItinerary(userLat, userLon, filteredPois)
        } else {
            applyCameraForStations(userLat, userLon, filteredPois, settings)
        }
        lastCameraFitWidth = area.width()
        lastCameraFitHeight = area.height()
        hasAppliedVisibleAreaCamera = true

        if (prevLat != searchLat || prevLon != searchLon || prevZoom != zoom) {
            Log.d("MapsforgePoiScreen", "refitCamera applied area=${area.width()}x${area.height()} zoom=$prevZoom->$zoom")
            syncRendererWithMapState()
        }
    }

    private fun syncRendererWithMapState() {
        val renderer = surfaceRenderer ?: return
        val settings = settingsManager.settings.value
        renderer.setTileUrlTemplate(resolveAutoRasterTileUrl(settings))
        renderer.setRenderTheme(
            MapsforgeMapTheme.resolveXmlRenderTheme(carContext, settings.mapTheme),
            isDark = settings.mapTheme.isDark,
        )
        renderer.setMapTileDebugEnabled(settings.mapTileDebugEnabled)
        val filteredPois = getFilteredPois(settings)
        val poiIds = filteredPois.map { it.id }

        val selected = mapSelectedPoi
        val cameraLat = selected?.latitude ?: searchLat
        val cameraLon = selected?.longitude ?: searchLon
        if (cameraLat != lastAppliedSearchLat ||
            cameraLon != lastAppliedSearchLon ||
            zoom != lastAppliedZoom
        ) {
            renderer.updateLocation(cameraLat, cameraLon, zoom)
            lastAppliedSearchLat = cameraLat
            lastAppliedSearchLon = cameraLon
            lastAppliedZoom = zoom
        }
        renderer.setMapOrientation(orientationMode, lastKnownBearingDegrees)
        val mapPois = if (selected != null) {
            listOf(selected)
        } else {
            filteredPois
        }
        renderer.updatePois(
            newPois = mapPois,
            effectiveEnergyTypes = settings.effectiveMapEnergyFilterIds(),
            effectivePowerLevels = settings.effectiveIrvePowerLevels(),
            selectedId = selected?.id,
            availability = availabilityByPoiId,
            isDevMode = settings.isDevMode,
            radarWarningDistanceMeters = settings.radarWarningDistanceMeters,
        )
        val (userLat, userLon) = searchCenterFlow.value
        renderer.updateSearchRadius(
            centerLat = userLat,
            centerLon = userLon,
            radiusKm = if (itineraryPoints.isEmpty()) currentSearchRadiusKm() else null,
        )
        renderer.setQueryPending(isQueryPending)
        lastSyncedPoiIds = poiIds
    }

    private fun applyCameraForItinerary(userLat: Double, userLon: Double, stations: List<Poi>) {
        val pointsToFit = itineraryPoints + stations.map { it.latitude to it.longitude }
        if (pointsToFit.isEmpty()) return

        var minLat = pointsToFit.minOf { it.first }
        var maxLat = pointsToFit.maxOf { it.first }
        var minLon = pointsToFit.minOf { it.second }
        var maxLon = pointsToFit.maxOf { it.second }

        val (fitW, fitH) = mapFitSizePx()
        val zoomLevel = AutoMapCamera.zoomForBounds(
            minLat = minLat,
            maxLat = maxLat,
            minLng = minLon,
            maxLng = maxLon,
            mapWidthPx = fitW,
            mapHeightPx = fitH
        )

        searchLat = (minLat + maxLat) / 2.0
        searchLon = (minLon + maxLon) / 2.0
        zoom = zoomLevel
        lastAppliedSearchLat = searchLat
        lastAppliedSearchLon = searchLon
        lastAppliedZoom = zoom
    }

    private var loadPoisJob: Job? = null

    private fun loadPois(preserveZoom: Boolean = false, showLoading: Boolean = true, clearCache: Boolean = false) {
        if (mapSelectedPoi != null) return
        loadPoisJob?.cancel()
        val gen = ++queryGeneration
        loadPoisJob = lifecycleScope.launch {
            if (clearCache) {
                try {
                    poiProvider.clearCache()
                } catch (_: Exception) {}
                pois = emptyList()
            }
            isQueryPending = true
            syncRendererWithMapState()
            if (showLoading) {
                isLoading = true
                invalidate()
            }

            var queryLat: Double? = null
            var queryLon: Double? = null
            try {
                val location = LocationHelper.getCurrentLocation(carContext)
                val (lat, lon) = if (location != null) {
                    settingsManager.saveLastKnownLocation(location.latitude, location.longitude)
                    location.latitude to location.longitude
                } else {
                    LocationHelper.getInitialLocation(carContext, settingsManager)
                }
                queryLat = lat
                queryLon = lon

                searchCenterFlow.value = lat to lon
                lastKnownBearingDegrees = AutoMapHeading.resolveBearing(location, lastKnownBearingDegrees)
                Log.d("MapsforgePoiScreen", "loadPois search center lat=$lat lon=$lon bearing=$lastKnownBearingDegrees")

                if (itineraryPoints.isEmpty()) {
                    searchLat = lat
                    searchLon = lon
                }

                surfaceRenderer?.updateUserLocation(lat, lon, lastKnownBearingDegrees)
                applyMapOrientationToRenderer()

                val settings = settingsManager.settings.value
                trafficEvents = AutoTrafficOverlay.loadEvents(
                    factory = trafficProviderFactory,
                    settings = settings,
                    centerLat = lat,
                    centerLon = lon,
                    viewport = currentSearchViewport(),
                )
                trafficPois = AutoTrafficOverlay.toMapPois(trafficEvents)

                if (itineraryPoints.isNotEmpty() && routePlanner != null) {
                    val result = routePlanner.getStationsAlongRoute(
                        points = itineraryPoints,
                        poiProvider = poiProvider
                    )
                    pois = result.getOrDefault(emptyList())
                    errors = emptyList()
                    val filteredPois = getFilteredPois(settings)
                    applyCameraForItinerary(lat, lon, filteredPois)
                    surfaceRenderer?.updateUserLocation(lat, lon, lastKnownBearingDegrees)
                    syncRendererWithMapState()
                    isLoading = false
                    refitCameraForVisibleAreaIfNeeded()
                    invalidate()

                    val provider = availabilityProviderFactory.getProviderIfStationsWanted(settings, lat, lon)
                    if (provider != null) {
                        val availabilities = try {
                            provider.getAvailability(lat, lon, 10)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            emptyList()
                        }
                        availabilityByPoiId = matchAvailabilityToPois(availabilities, pois)
                        syncRendererWithMapState()
                        invalidate()
                    }
                } else {
                    suspend fun collectNearbySearch(preserveCameraZoom: Boolean) {
                        poiProvider.searchFlow(
                            PoiSearchRequest(
                                latitude = lat,
                                longitude = lon,
                                viewport = currentSearchViewport(),
                                categories = emptySet(),
                                skipFilters = true,
                            )
                        ).collect { result ->
                            pois = PoiMerger.mergeInto(pois, result.pois)
                            errors = result.errors
                            val filteredPois = getFilteredPois(settings)

                            applyCameraForStations(
                                userLat = lat,
                                userLon = lon,
                                stations = filteredPois,
                                settings = settings,
                                preserveZoom = preserveCameraZoom,
                            )
                            surfaceRenderer?.updateUserLocation(lat, lon, lastKnownBearingDegrees)
                            syncRendererWithMapState()
                            isLoading = false
                            refitCameraForVisibleAreaIfNeeded()
                            invalidate()

                            val provider = availabilityProviderFactory.getProviderIfStationsWanted(settings, lat, lon)
                            if (provider != null) {
                                val availabilityRadiusKm = currentSearchRadiusKm().toInt().coerceIn(10, 20)
                                val availabilities = try {
                                    provider.getAvailability(lat, lon, availabilityRadiusKm)
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    emptyList()
                                }
                                availabilityByPoiId = matchAvailabilityToPois(availabilities, pois)
                                syncRendererWithMapState()
                                invalidate()
                            }
                        }
                    }

                    val radiusBeforeCameraKm = currentSearchRadiusKm()
                    collectNearbySearch(preserveCameraZoom = preserveZoom)
                    if (!preserveZoom && currentSearchRadiusKm() > radiusBeforeCameraKm) {
                        collectNearbySearch(preserveCameraZoom = true)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("MapsforgePoiScreen", "loadPois failed", e)
                pois = emptyList()
                errors = listOf(PoiProviderError("System", e.message ?: "Unknown error", isCritical = true))
            } finally {
                if (gen == queryGeneration) {
                    val lat = queryLat
                    val lon = queryLon
                    if (lat != null && lon != null && itineraryPoints.isEmpty()) {
                        recordQueryCoverage(lat, lon)
                    }
                    isQueryPending = false
                    isLoading = false
                    syncRendererWithMapState()
                    invalidate()
                }
            }
        }
    }

    private fun mapContentHeaderBuilder(
        title: String,
        @Suppress("UNUSED_PARAMETER") currentSettings: AppSettings,
        cheapestAction: Action? = null,
        visibilityAction: Action? = null,
    ): Header.Builder {
        val builder = Header.Builder()
            .setTitle(title)
            .setStartHeaderAction(Action.BACK)
        if (cheapestAction != null) {
            builder.addEndHeaderAction(cheapestAction)
        }
        if (visibilityAction != null) {
            builder.addEndHeaderAction(visibilityAction)
        }
        return builder
    }

    private fun applyMapOrientationToRenderer() {
        surfaceRenderer?.setMapOrientation(orientationMode, lastKnownBearingDegrees)
        lastMapOrientationUpdateMillis = System.currentTimeMillis()
    }

    private fun mapCompassBearing(): Float =
        AutoMapHeading.effectiveBearing(orientationMode, lastKnownBearingDegrees)

    /** Rebuild ActionStrip when the 22.5° compass icon sector changes. */
    private fun invalidateIfCompassSectorChanged() {
        val sector = compassArrowSector(mapCompassBearing())
        if (sector != lastCompassSector) {
            lastCompassSector = sector
            invalidate()
        }
    }

    private fun toggleMapOrientation() {
        orientationMode = when (orientationMode) {
            MapOrientationMode.NorthUp -> MapOrientationMode.HeadingUp
            MapOrientationMode.HeadingUp -> MapOrientationMode.NorthUp
        }
        applyMapOrientationToRenderer()
        if (orientationMode == MapOrientationMode.HeadingUp) {
            lifecycleScope.launch { refreshHeadingFromLocation() }
        } else {
            syncRendererWithMapState()
        }
        invalidate()
    }

    private fun recenterMap() {
        lifecycleScope.launch {
            val location = LocationHelper.getCurrentLocation(carContext)
            if (location != null) {
                searchLat = location.latitude
                searchLon = location.longitude
                settingsManager.saveLastKnownLocation(location.latitude, location.longitude)
                searchCenterFlow.value = searchLat to searchLon
                lastKnownBearingDegrees = AutoMapHeading.resolveBearing(location, lastKnownBearingDegrees)
                surfaceRenderer?.updateLocation(searchLat, searchLon, zoom)
                surfaceRenderer?.updateUserLocation(searchLat, searchLon, lastKnownBearingDegrees)
                applyMapOrientationToRenderer()
            }
            loadPois(preserveZoom = true)
        }
    }

    private fun startHeadingUpdates() {
        stopHeadingUpdates()
        headingUpdateJob = lifecycleScope.launch {
            while (isActive) {
                refreshHeadingFromLocation()
                delay(30_000)
            }
        }
    }

    private fun stopHeadingUpdates() {
        headingUpdateJob?.cancel()
        headingUpdateJob = null
    }

    private suspend fun refreshHeadingFromLocation() {
        val priority = if (orientationMode == MapOrientationMode.HeadingUp) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }
        val location = LocationHelper.getCurrentLocation(carContext, timeoutMs = 2_000L, priority = priority)
        if (location != null) {
            val lat = location.latitude
            val lon = location.longitude
            val newPos = lat to lon
            lastKnownBearingDegrees = AutoMapHeading.resolveBearing(location, lastKnownBearingDegrees)

            searchLat = lat
            searchLon = lon
            searchCenterFlow.value = newPos
            if (mapSelectedPoi == null) {
                surfaceRenderer?.updateLocation(lat, lon, zoom)
                lastAppliedSearchLat = lat
                lastAppliedSearchLon = lon
                lastAppliedZoom = zoom
            }
            surfaceRenderer?.updateUserLocation(lat, lon, lastKnownBearingDegrees)

            if (shouldAddTrailPoint(historyPoints.lastOrNull(), newPos)) {
                historyPoints.add(newPos)
                surfaceRenderer?.addHistoryPoint(lat, lon)
            }

            val shouldRequery = itineraryPoints.isEmpty() &&
                mapSelectedPoi == null &&
                shouldRequeryPois(lastQueryCoverage, lat, lon, currentSearchRadiusKm().toInt())
            if (shouldRequery) {
                loadPois(preserveZoom = true, showLoading = false)
            } else if (shouldRedrawFromMovement(lastRedrawPosition, newPos)) {
                lastRedrawPosition = newPos
                syncRendererWithMapState()
                if (orientationMode == MapOrientationMode.HeadingUp) {
                    applyMapOrientationToRenderer()
                } else {
                    invalidate()
                }
            } else if (orientationMode == MapOrientationMode.HeadingUp) {
                applyMapOrientationToRenderer()
            }
            invalidateIfCompassSectorChanged()
        }
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        Log.d("MapsforgePoiScreen", "onSurfaceAvailable")
        surfaceRenderer?.stop()
        startHeadingUpdates()
        val surface = surfaceContainer.surface
        if (surface == null) {
            Log.w("MapsforgePoiScreen", "SurfaceContainer.surface is null; skipping renderer start")
            surfaceRenderer = null
            return
        }
        mapWidthPx = surfaceContainer.width
        mapHeightPx = surfaceContainer.height
        surfaceRenderer = CarMapsforgeRenderer(
            context = carContext,
            surface = surface,
            width = surfaceContainer.width,
            height = surfaceContainer.height,
            mapManager = mapManager,
            initialLat = searchLat,
            initialLon = searchLon,
        ).apply {
            hudModeLabel = carContext.getString(R.string.map_mode_mapsforge)
            updateLocation(searchLat, searchLon, zoom)
            currentVisibleArea?.let { updateVisibleArea(it) }
            setHistory(historyPoints)
            setItinerary(itineraryPoints)
            start()
        }
        lastSyncedPoiIds = emptyList()
        syncRendererWithMapState()
        surfaceRenderer?.updateUserLocation(searchLat, searchLon, lastKnownBearingDegrees)
        val settings = settingsManager.settings.value
        surfaceRenderer?.setTileUrlTemplate(resolveAutoRasterTileUrl(settings))
        surfaceRenderer?.setRenderTheme(
            MapsforgeMapTheme.resolveXmlRenderTheme(carContext, settings.mapTheme),
            isDark = settings.mapTheme.isDark,
        )
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        Log.d("MapsforgePoiScreen", "onVisibleAreaChanged: $visibleArea")
        currentVisibleArea = visibleArea
        surfaceRenderer?.updateVisibleArea(visibleArea)
        visibleAreaCameraJob?.cancel()
        visibleAreaCameraJob = lifecycleScope.launch {
            delay(VISIBLE_AREA_CAMERA_DEBOUNCE_MS)
            refitCameraForVisibleAreaIfNeeded()
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        Log.d("MapsforgePoiScreen", "onSurfaceDestroyed")
        visibleAreaCameraJob?.cancel()
        surfaceRenderer?.stop()
        surfaceRenderer = null
    }

    override fun onClick(x: Float, y: Float) {
        val renderer = surfaceRenderer ?: return
        val clickedPois = renderer.findPoisAt(x, y)
        if (clickedPois.isEmpty()) return

        val poi = if (clickedPois.size == 1) {
            clickedPois.first()
        } else if (
            AutoMapPoiHitTest.shouldZoomInsteadOfOpen(
                hits = clickedPois,
                mapLat = renderer.mapLatForHitTest(),
                mapLon = renderer.mapLonForHitTest(),
                zoom = renderer.zoomForHitTest(),
                centerPxX = renderer.centerPxXForHitTest(),
                centerPxY = renderer.centerPxYForHitTest(),
            )
        ) {
            carContext.getCarService(AppManager::class.java)
                .showToast(carContext.getString(R.string.error_multiple_stations), CarToast.LENGTH_LONG)
            bumpZoom(1)
            return
        } else {
            clickedPois.first()
        }

        openStationDetail(poi, availabilityByPoiId[poi.id])
    }

    private fun registerSurfaceCallback() {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        registerSurfaceCallback()
        loadPoisJob?.cancel()
        isQueryPending = false
        isLoading = false
        mapSelectedPoi = null
        lastAppliedSearchLat = searchLat
        lastAppliedSearchLon = searchLon
        surfaceRenderer?.updateLocation(searchLat, searchLon, zoom)
        surfaceRenderer?.reloadMapsforgeDataStore()
        startHeadingUpdates()
        syncRendererWithMapState()
        maybePromptMissingRegion()
        lifecycleScope.launch {
            favoriteIds = favoritesRepo?.getFavorites()?.map { it.id }?.toSet() ?: emptySet()
            invalidate()
        }
    }

    private fun maybePromptMissingRegion() {
        if (missingRegionPromptShownThisSession) return
        val (lat, lon) = searchCenterFlow.value
        val missing = mapManager.getMissingRecommendedPreset(lat, lon) ?: return
        missingRegionPromptShownThisSession = true
        screenManager.push(
            AutoMapsforgeDownloadSuggestScreen(
                carContext = carContext,
                mapManager = mapManager,
                preset = missing,
                onDownloaded = {
                    surfaceRenderer?.reloadMapsforgeDataStore()
                    invalidate()
                },
            )
        )
    }

    override fun onStop(owner: LifecycleOwner) {
        stopHeadingUpdates()
    }

    private fun bumpZoom(delta: Int) {
        val prevZoom = zoom
        zoom = (zoom + delta).coerceIn(AutoMapCamera.MIN_ZOOM, AutoMapCamera.MAX_ZOOM)
        lastAppliedZoom = zoom
        surfaceRenderer?.updateLocation(searchLat, searchLon, zoom)
        if (headingUpdateJob?.isActive != true) {
            startHeadingUpdates()
        }
        if (zoom < prevZoom) {
            val (userLat, userLon) = searchCenterFlow.value
            if (shouldRequeryForViewportChange(lastQueryCoverage, userLat, userLon, currentSearchRadiusKm().toInt())) {
                loadPois(preserveZoom = true, showLoading = false)
            } else {
                syncRendererWithMapState()
                invalidate()
            }
        } else {
            syncRendererWithMapState()
            invalidate()
        }
    }

    override fun onGetTemplate(): Template = safeCarTemplate(
        carContext = carContext,
        logTag = "MapsforgePoiScreen",
        templateName = "MapWithContentTemplate"
    ) {
        val currentSettings = settingsManager.settings.value
        val effectiveEnergies = currentSettings.effectiveMapEnergyFilterIds()

        val visibilityAction = carContext.menuVisibilityAction(isMenuVisible) {
            isMenuVisible = !isMenuVisible
            invalidate()
        }

        val actionStripBuilder = ActionStrip.Builder()

        val hasFuelFilter = (effectiveEnergies - "electric").isNotEmpty()
        val cheapestAction = if (hasFuelFilter && (isCheapestFilterActive || getFilteredPois(currentSettings).any { !it.fuelPrices.isNullOrEmpty() })) {
            carContext.cheapestFilterAction(isCheapestFilterActive) {
                if (isCheapestFilterActive) {
                    isCheapestFilterActive = false
                    sortByPrice = false
                } else {
                    isCheapestFilterActive = true
                    sortByPrice = true
                    val filtered = getFilteredPois(currentSettings)
                    carContext.getCarService(AppManager::class.java)
                        .showToast(carContext.getString(R.string.cheapest_stations_toast, filtered.size), CarToast.LENGTH_SHORT)
                }
                syncRendererWithMapState()
                invalidate()
            }
        } else {
            null
        }

        actionStripBuilder.addAction(
            Action.Builder()
                .setIcon(
                    carContext.actionCompassIcon(
                        bearingDegrees = mapCompassBearing(),
                        isNorthUp = orientationMode == MapOrientationMode.NorthUp,
                    )
                )
                .setOnClickListener { toggleMapOrientation() }
                .build()
        )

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

        val detectionActions = carContext.radarTrafficDetectionActions(currentSettings, settingsManager) {
            syncRendererWithMapState()
            invalidate()
        }
        detectionActions.forEach { actionStripBuilder.addAction(it) }
        // Host cap 4: compass + settings + detection(s); Refresh only if a slot remains.
        actionStripBuilder.addMapRefreshIfRoom(
            carContext = carContext,
            currentActionCount = 2 + detectionActions.size,
        ) {
            loadPois(preserveZoom = true, clearCache = true)
        }
        val actionStrip = actionStripBuilder.build()

        val mapActionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(carContext.actionZoomInIcon())
                    .setOnClickListener { bumpZoom(1) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carContext.actionZoomOutIcon())
                    .setOnClickListener { bumpZoom(-1) }
                    .build()
            )
            .build()

        val mapController = MapController.Builder()
            .setMapActionStrip(mapActionStrip)
            .build()

        val effectivePowerLevels = currentSettings.effectiveIrvePowerLevels()

        val menuTitle = carContext.mapMenuTitleForSettings(currentSettings, title)
        val contentHeader = mapContentHeaderBuilder(menuTitle, currentSettings, cheapestAction, visibilityAction).build()
        val contentTemplate = if (isLoading) {
            ListTemplate.Builder()
                .setLoading(true)
                .setHeader(contentHeader)
                .build()
        } else if (!isMenuVisible) {
            ListTemplate.Builder()
                .setHeader(contentHeader)
                .setSingleList(ItemList.Builder().build())
                .build()
        } else {
            // Same POIs as the map (radar / traffic / stations); distance order for mixed layers.
            val filteredPoisForSorting = getFilteredPois(currentSettings)
            val (userLat, userLon) = searchCenterFlow.value
            val sortedPois = MapPoiFilter.sortPois(
                pois = filteredPoisForSorting,
                lat = userLat,
                lon = userLon,
                sortByPrice = sortByPrice,
                selectedFuelIds = effectiveEnergies - "electric"
            )

            val rawListLimit = try {
                carContext.getCarService(ConstraintManager::class.java)
                    .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
            } catch (_: Exception) {
                6
            }
            val entitlementLimit = settingsManager.entitlements.limit(Feature.AutoStationList)
            val listLimit = minOf(rawListLimit, entitlementLimit)

            val noItemsMessage = if (isLoading || isQueryPending) {
                carContext.getString(R.string.poi_searching)
            } else {
                carContext.getString(R.string.poi_no_results)
            }

            val itemListBuilder = ItemList.Builder()
                .setNoItemsMessage(noItemsMessage)

            val (lat, lon) = searchCenterFlow.value
            val missingPreset = mapManager.getMissingRecommendedPreset(lat, lon)
            val progress = mapManager.downloadProgress.value
            val downloading = progress != null && !progress.isComplete && progress.error == null

            if (downloading) {
                val p = checkNotNull(progress)
                itemListBuilder.addItem(
                    Row.Builder()
                        .setTitle(carContext.getString(R.string.mapsforge_downloading, p.fileName))
                        .addText("${p.progressPercent}% (${p.bytesDownloaded / (1024 * 1024)} MB)")
                        .build()
                )
            } else if (missingPreset != null) {
                itemListBuilder.addItem(
                    Row.Builder()
                        .setTitle(
                            carContext.getString(
                                R.string.mapsforge_download_region,
                                missingPreset.name,
                            )
                        )
                        .addText(
                            carContext.getString(
                                R.string.mapsforge_suggest_download_region,
                                missingPreset.name,
                                missingPreset.sizeEstimateMb,
                            )
                        )
                        .setBrowsable(true)
                        .setOnClickListener {
                            screenManager.push(
                                AutoMapsforgeDownloadSuggestScreen(
                                    carContext = carContext,
                                    mapManager = mapManager,
                                    preset = missingPreset,
                                    onDownloaded = {
                                        surfaceRenderer?.reloadMapsforgeDataStore()
                                        invalidate()
                                    },
                                )
                            )
                        }
                        .build()
                )
            }

            val limitedPois = sortedPois.take(listLimit)
            limitedPois.forEach { item ->
                val availability = availabilityByPoiId[item.id]
                val isFav = item.id in favoriteIds
                itemListBuilder.addItem(
                    AutoPoiUiHelper.buildPoiRow(
                        carContext = carContext,
                        poi = item,
                        availability = availability,
                        effectiveEnergyTypes = effectiveEnergies,
                        effectivePowerLevels = effectivePowerLevels,
                        distanceFromLatLon = userLat to userLon,
                        includePlace = false,
                        browsable = true,
                        isFavorite = isFav,
                    ) {
                        openStationDetail(item, availability)
                    }
                )
            }

            ListTemplate.Builder()
                .setHeader(contentHeader)
                .setSingleList(itemListBuilder.build())
                .build()
        }

        MapWithContentTemplate.Builder()
            .setContentTemplate(contentTemplate)
            .setActionStrip(actionStrip)
            .setMapController(mapController)
            .build()
    }
}
