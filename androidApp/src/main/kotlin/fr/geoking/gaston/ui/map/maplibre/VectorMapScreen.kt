package fr.geoking.gaston.ui.map.maplibre

import fr.geoking.gaston.R
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.CacheManager
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.StationMapFilters
import fr.geoking.gaston.ThemeMode
import fr.geoking.gaston.filterPoisByViewport
import fr.geoking.gaston.MapTheme
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory
import fr.geoking.gaston.api.geocoding.GeocodingClient
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.api.belib.matchAvailabilityToPois
import fr.geoking.gaston.api.traffic.TrafficProviderFactory
import fr.geoking.gaston.community.CommunityPoiRepository
import fr.geoking.gaston.community.FavoritesRepository
import fr.geoking.gaston.community.isCommunityPoiId
import fr.geoking.gaston.effectiveIrvePowerLevels
import fr.geoking.gaston.effectiveMapEnergyFilterIds
import fr.geoking.gaston.effectiveProvidersAt
import fr.geoking.gaston.ui.dashboard.GastonTheme
import fr.geoking.gaston.ui.dashboard.PhoneDashboardDestinationSearch
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.intent.IntentNavigationHelper
import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.poi.MapVisiblePoiSync
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiMerger
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.PoiSearchRequest
import fr.geoking.gaston.shared.location.approxDistanceKm
import fr.geoking.gaston.shared.diagnostics.DiagnosticStore
import fr.geoking.gaston.shared.network.NetworkException
import fr.geoking.gaston.ui.SettingsScreen
import fr.geoking.gaston.ui.SettingsScreenPage
import android.os.SystemClock
import android.widget.Toast
import fr.geoking.gaston.ui.components.SearchMode
import fr.geoking.gaston.ui.components.rememberSearchMode
import fr.geoking.gaston.ui.components.SearchModeSelector
import fr.geoking.gaston.ui.components.SearchCategorySelector
import androidx.compose.foundation.background
import fr.geoking.gaston.ui.components.MapScaffold
import fr.geoking.gaston.ui.components.MapLoadingOverlay
import fr.geoking.gaston.premium.BillingManager
import fr.geoking.gaston.ui.components.PremiumPaywallPopup
import fr.geoking.gaston.ui.map.PoiMarkerHelper
import fr.geoking.gaston.ui.map.MapBaseViewControl
import fr.geoking.gaston.ui.map.maplibre.resolvePhoneMapLibreStyle
import fr.geoking.gaston.ui.map.PoiDetailCard
import fr.geoking.gaston.ui.map.PoiDetailsFullscreenDialog
import fr.geoking.gaston.ui.map.AddPoiSheet
import fr.geoking.gaston.ui.components.MapControlsOverlay
import fr.geoking.gaston.ui.components.MapOverlayWidgets
import fr.geoking.gaston.ui.map.LastMapCameraStore
import fr.geoking.gaston.ui.map.MapCameraSample
import fr.geoking.gaston.ui.map.MapErrorBanner
import fr.geoking.gaston.ui.map.rememberErrorClipboardCopyHandler
import fr.geoking.gaston.ui.map.rememberMapDataState
import fr.geoking.gaston.ui.map.PoiOverlayHost
import fr.geoking.gaston.ui.map.STATION_OVERLAY_CARD_HEIGHT
import fr.geoking.gaston.ui.anim.AnimationPalette
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import fr.geoking.gaston.ui.map.components.AutoMapHeading

/** Min interval between Compose overlay (scale/compass) updates while the camera is moving. */
private const val OVERLAY_MOVE_THROTTLE_MS = 100L

@OptIn(ExperimentalMaterial3Api::class, kotlinx.coroutines.FlowPreview::class)
@Composable
fun VectorMapScreen(
    poiProvider: PoiProvider,
    availabilityProviderFactory: BorneAvailabilityProviderFactory?,
    trafficProviderFactory: TrafficProviderFactory? = null,
    settingsManager: SettingsManager,
    authManager: fr.geoking.gaston.feature.auth.GoogleAuthManager?,
    diagnostics: DiagnosticStore,
    palette: AnimationPalette,
    onBack: () -> Unit,
    onPlanRoute: (() -> Unit)? = null,
    geocodingClient: GeocodingClient? = null,
    communityRepo: CommunityPoiRepository? = null,
    favoritesRepo: FavoritesRepository? = null,
    initialSelectedPoi: Poi? = null,
    initialCenter: com.google.android.gms.maps.model.LatLng? = null,
    initialZoom: Float? = null,
    showAds: Boolean = false
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val settings by settingsManager.settings.collectAsState()
    val errorLog by diagnostics.errorLog.collectAsState()

    var mapSizePx by remember { mutableStateOf(IntSize.Zero) }
    var selectedPoi by remember { mutableStateOf<Poi?>(initialSelectedPoi) }
    var detailRequestPoiId by remember { mutableStateOf<String?>(null) }
    var showMapSettings by remember { mutableStateOf(false) }
    var initialSettingsPage by remember { mutableStateOf(SettingsScreenPage.MapConfig) }
    var showFavoritesOnly by remember { mutableStateOf(false) }
    var showAddressSearch by remember { mutableStateOf(false) }
    var favoriteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var fullErrorMessageToShow by remember { mutableStateOf<String?>(null) }
    var isCheapestFilterActive by remember { mutableStateOf(false) }
    var poiSortOrder by remember { mutableStateOf(fr.geoking.gaston.ui.map.PoiSortOrder.Distance) }
    val scope = rememberCoroutineScope()

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { isGranted ->
            hasLocationPermission = isGranted
        }
    )

    var userLat by remember { mutableStateOf<Double?>(null) }
    var userLon by remember { mutableStateOf<Double?>(null) }
    var userHeading by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(hasLocationPermission) {
        if (hasLocationPermission) {
            LocationHelper.getLocationUpdates(context).collect { loc ->
                userLat = loc.latitude
                userLon = loc.longitude
                userHeading = fr.geoking.gaston.ui.map.components.AutoMapHeading.resolveBearing(loc, userHeading)
            }
        }
    }

    val defaultLat = initialSelectedPoi?.latitude ?: initialCenter?.latitude ?: settings.lastKnownLat ?: 48.8566
    val defaultLng = initialSelectedPoi?.longitude ?: initialCenter?.longitude ?: settings.lastKnownLon ?: 2.3522
    val defaultZoom = (initialZoom?.toDouble()) ?: if (initialSelectedPoi != null || initialCenter != null) 15.0 else 12.0

    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    /** Idle camera only — never update on every OnCameraMove frame (Paris pan jank). */
    var cameraPosition by remember { mutableStateOf<CameraPosition?>(null) }
    /** Padded bbox used to cull POIs for map + menu; refreshed on idle with hysteresis. */
    var syncedPoiViewport by remember { mutableStateOf<MapViewport?>(null) }
    var overlayZoom by remember { mutableFloatStateOf(defaultZoom.toFloat()) }
    var overlayBearing by remember { mutableFloatStateOf(0f) }
    var overlayLat by remember { mutableDoubleStateOf(defaultLat) }
    var showAddPoiSheet by remember { mutableStateOf(false) }
    var addPoiLinkedOfficialId by remember { mutableStateOf<String?>(null) }
    var addPoiInitialName by remember { mutableStateOf("") }
    var addPoiInitialAddress by remember { mutableStateOf("") }
    var addPoiInitialLat by remember { mutableStateOf<Double?>(null) }
    var addPoiInitialLng by remember { mutableStateOf<Double?>(null) }
    var addPoiExistingCommunityId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(favoritesRepo) {
        if (favoritesRepo != null) {
            favoriteIds = favoritesRepo.getFavorites().map { it.id }.toSet()
        }
    }

    DisposableEffect(mapLibreMap, mapSizePx) {
        val map = mapLibreMap
        if (map == null) {
            cameraPosition = null
            syncedPoiViewport = null
            onDispose { }
        } else {
            val lastOverlayMoveMs = longArrayOf(0L)

            fun readVisibleViewport(): MapViewport {
                val bounds = map.projection.getVisibleRegion(/* ignorePadding = */ false).latLngBounds
                val zoom = map.cameraPosition.zoom.toFloat()
                return MapViewport(
                    zoom = zoom,
                    mapWidthPx = mapSizePx.width.coerceAtLeast(1),
                    mapHeightPx = mapSizePx.height.coerceAtLeast(1),
                    minLat = bounds.latitudeSouth,
                    maxLat = bounds.latitudeNorth,
                    minLng = bounds.longitudeWest,
                    maxLng = bounds.longitudeEast,
                )
            }

            fun syncOverlayFromCamera() {
                val pos = map.cameraPosition
                overlayZoom = pos.zoom.toFloat()
                overlayBearing = pos.bearing.toFloat()
                pos.target?.let { overlayLat = it.latitude }
            }

            fun syncIdleCamera() {
                val pos = map.cameraPosition
                cameraPosition = pos
                syncOverlayFromCamera()
                val visible = readVisibleViewport()
                val target = pos.target
                if (target != null) {
                    LastMapCameraStore.update(
                        target.latitude,
                        target.longitude,
                        visible.zoom,
                        mapSizePx.width,
                        mapSizePx.height,
                    )
                }
                // Keep previous POI set while the new view is still inside the padded region.
                if (!MapVisiblePoiSync.shouldRefreshSyncedViewport(syncedPoiViewport, visible)) {
                    return
                }
                syncedPoiViewport = MapVisiblePoiSync.expand(visible)
            }

            fun syncMoveOverlayThrottled() {
                val now = SystemClock.uptimeMillis()
                if (now - lastOverlayMoveMs[0] < OVERLAY_MOVE_THROTTLE_MS) return
                lastOverlayMoveMs[0] = now
                syncOverlayFromCamera()
            }

            syncIdleCamera()
            val idleListener = MapLibreMap.OnCameraIdleListener { syncIdleCamera() }
            val moveListener = MapLibreMap.OnCameraMoveListener { syncMoveOverlayThrottled() }
            map.addOnCameraIdleListener(idleListener)
            map.addOnCameraMoveListener(moveListener)
            onDispose {
                map.removeOnCameraIdleListener(idleListener)
                map.removeOnCameraMoveListener(moveListener)
            }
        }
    }

    val currentTarget = cameraPosition?.target ?: LatLng(defaultLat, defaultLng)
    val effectiveProviders = remember(settings, currentTarget.latitude, currentTarget.longitude) {
        settings.effectiveProvidersAt(currentTarget.latitude, currentTarget.longitude)
    }

    fun currentMapCameraSample(): MapCameraSample {
        val pos = mapLibreMap?.cameraPosition ?: cameraPosition
        val target = pos?.target ?: LatLng(defaultLat, defaultLng)
        val zoom = (pos?.zoom ?: defaultZoom).toFloat()
        return MapCameraSample(target.latitude, target.longitude, zoom)
    }

    // cameraPosition updates only on idle → search no longer churns during fling/drag.
    val cameraFlow = remember {
        snapshotFlow { cameraPosition }
            .filterNotNull()
            .map { pos ->
                val target = pos.target ?: LatLng(defaultLat, defaultLng)
                MapCameraSample(target.latitude, target.longitude, pos.zoom.toFloat())
            }
            .distinctUntilChanged()
            .debounce(200)
    }

    val (mapData, mapActions) = rememberMapDataState(
        context = context,
        poiProvider = poiProvider,
        availabilityProviderFactory = availabilityProviderFactory,
        trafficProviderFactory = trafficProviderFactory,
        settingsManager = settingsManager,
        diagnostics = diagnostics,
        effectiveProvidersLabel = effectiveProviders.toString(),
        initialSelectedPoi = initialSelectedPoi,
        cameraFlow = cameraFlow,
        mapWidthPx = mapSizePx.width,
        mapHeightPx = mapSizePx.height,
        isLocationPermissionGranted = hasLocationPermission,
        requestLocationPermission = { launcher.launch(Manifest.permission.ACCESS_FINE_LOCATION) }
    )

    // Heavy filter once when cache/settings change; viewport cull is a cheap bbox pass.
    val filteredBySettings = remember(mapData.cachedPois, settings, effectiveProviders) {
        StationMapFilters.apply(
            settings = settings,
            pois = mapData.cachedPois,
            providers = effectiveProviders,
            skipWhenOnlyOverpass = true
        )
    }

    val poisInView = remember(filteredBySettings, syncedPoiViewport, currentTarget, cameraPosition?.zoom, mapSizePx) {
        val viewport = syncedPoiViewport
        if (viewport != null) {
            filterPoisByViewport(filteredBySettings, viewport)
        } else {
            val currentZoom = (cameraPosition?.zoom ?: defaultZoom).toFloat()
            filterPoisByViewport(
                pois = filteredBySettings,
                lat = currentTarget.latitude,
                lon = currentTarget.longitude,
                zoom = currentZoom,
                widthPx = mapSizePx.width,
                heightPx = mapSizePx.height
            )
        }
    }

    val basePois = remember(poisInView, showFavoritesOnly, favoriteIds) {
        if (showFavoritesOnly && favoriteIds.isNotEmpty()) {
            poisInView.filter { it.id in favoriteIds }
        } else {
            poisInView
        }
    }

    val isLuxembourg = remember(currentTarget) {
        fr.geoking.gaston.countryCodesAtMapPosition(
            currentTarget.latitude,
            currentTarget.longitude
        ).contains("LU")
    }

    val currentSearchModeForFilter = rememberSearchMode(settings)
    // Cheapest FAB is Fuel-only — clear it when leaving Essence so it cannot keep
    // station pins (or a station-only subset) after switching to Lieux / Zone de danger.
    LaunchedEffect(currentSearchModeForFilter) {
        if (currentSearchModeForFilter != SearchMode.Fuel && isCheapestFilterActive) {
            isCheapestFilterActive = false
            poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
        }
    }

    /**
     * The list of POIs currently displayed on the map and in the bottom sheet.
     * When [isCheapestFilterActive] is true, we filter this list to only include the top 5 cheapest stations
     * (including ties) among those currently in the viewport.
     */
    val filteredPois = remember(
        basePois,
        isCheapestFilterActive,
        settings,
        isLuxembourg,
        currentSearchModeForFilter,
    ) {
        if (isCheapestFilterActive && currentSearchModeForFilter == SearchMode.Fuel) {
            val fuelIds = settings.effectiveMapEnergyFilterIds() - "electric"
            fr.geoking.gaston.poi.MapPoiFilter.filterCheapest(basePois, fuelIds, isLuxembourg)
        } else {
            basePois
        }
    }

    val cheapestStationsToast = stringResource(R.string.cheapest_stations_toast, filteredPois.size)
    LaunchedEffect(isCheapestFilterActive) {
        if (isCheapestFilterActive) {
            Toast.makeText(context, cheapestStationsToast, Toast.LENGTH_SHORT).show()
        }
    }

    if (showMapSettings) {
        val cameraForSettings = currentMapCameraSample()
        LastMapCameraStore.update(cameraForSettings, mapSizePx.width, mapSizePx.height)
        SettingsScreen(
            settingsManager = settingsManager,
            authManager = authManager,
            errorLog = errorLog,
            onDismiss = { showMapSettings = false },
            initialScreenStack = listOf(initialSettingsPage),
            onClearErrorLog = { diagnostics.clearErrors() },
            mapCamera = cameraForSettings,
        )
        return
    }

    GastonTheme(themeMode = settings.uiThemeMode) {
        Box(modifier = Modifier.fillMaxSize()) {
        MapScaffold(
            title = stringResource(R.string.map_title_gas_stations_beta),
            settingsManager = settingsManager,
            mapCenterLatitude = currentTarget.latitude,
            mapCenterLongitude = currentTarget.longitude,
            onBack = onBack,
            onRefresh = {
                mapActions.refresh(true, currentMapCameraSample())
            },
            onShowSettings = {
                initialSettingsPage = SettingsScreenPage.MapConfig
                showMapSettings = true
            },
            onShowSources = {
                initialSettingsPage = SettingsScreenPage.Sources
                showMapSettings = true
            },
            onPlanRoute = onPlanRoute,
            onLocatePlace = { showAddressSearch = !showAddressSearch },
            showFavoritesOnly = showFavoritesOnly,
            onShowFavoritesOnlyChange = { showFavoritesOnly = it },
            favoritesFilterEnabled = settings.isLoggedIn && favoritesRepo != null,
            showAds = showAds,
            floatingActionButton = {
                val currentSearchMode = rememberSearchMode(settings)
                if (currentSearchMode == SearchMode.Fuel && (isCheapestFilterActive || basePois.any { !it.fuelPrices.isNullOrEmpty() })) {
                    FloatingActionButton(
                        onClick = {
                            if (isCheapestFilterActive) {
                                isCheapestFilterActive = false
                                poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
                                selectedPoi = null
                            } else {
                                isCheapestFilterActive = true
                                poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Price
                            }
                        },
                        containerColor = if (isCheapestFilterActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (isCheapestFilterActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.ic_cheapest_price),
                            contentDescription = stringResource(R.string.action_show_cheapest_list)
                        )
                    }
                }
            }
        ) { padding ->
            val currentSearchMode = rememberSearchMode(settings)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SearchModeSelector(
                        currentMode = currentSearchMode,
                        settingsManager = settingsManager
                    )
                    SearchCategorySelector(
                        currentMode = currentSearchMode,
                        settings = settings,
                        settingsManager = settingsManager,
                        onOpenSettings = { pages ->
                            initialSettingsPage = pages?.firstOrNull() ?: SettingsScreenPage.MapConfig
                            showMapSettings = true
                        }
                    )

                    if (showAddressSearch) {
                        PhoneDashboardDestinationSearch(
                            geocodingClient = geocodingClient,
                            hasLocationPermission = hasLocationPermission,
                            userLat = currentTarget.latitude,
                            userLon = currentTarget.longitude,
                            selectedSearchLocation = null,
                            settings = settings,
                            onLocationSelected = { loc ->
                                if (loc != null) {
                                    scope.launch {
                                        mapLibreMap?.animateCamera(
                                            CameraUpdateFactory.newLatLngZoom(
                                                LatLng(loc.latitude, loc.longitude),
                                                15.0
                                            )
                                        )
                                    }
                                    showAddressSearch = false
                                }
                            },
                            onOpenRoutes = { _, _ -> },
                            onToggleFavorite = { settingsManager.toggleFavoriteLocation(it) },
                            placeholder = stringResource(R.string.route_change_place),
                            autoFocus = true,
                        )
                    }
                }

                mapData.mapErrorMessage?.let { msg ->
                    val onCopy = rememberErrorClipboardCopyHandler(msg)
                    MapErrorBanner(
                        message = msg,
                        onCopy = onCopy,
                        onViewFullError = { fullErrorMessageToShow = msg },
                        onIgnore = mapActions.clearError,
                        onRetry = { mapActions.retry(currentMapCameraSample()) }
                    )
                }

                fullErrorMessageToShow?.let { msg ->
                    AlertDialog(
                        onDismissRequest = { fullErrorMessageToShow = null },
                        title = { Text(stringResource(R.string.route_error)) },
                        text = {
                            Text(
                                text = msg,
                                modifier = Modifier.verticalScroll(rememberScrollState())
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { fullErrorMessageToShow = null }) {
                                Text(stringResource(R.string.action_ok))
                            }
                        }
                    )
                }

                if (settings.isLoggedIn && (communityRepo != null || favoritesRepo != null)) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        contentPadding = PaddingValues(horizontal = 16.dp)
                    ) {
                        if (communityRepo != null) {
                            item(contentType = "add_poi_chip") {
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        addPoiInitialLat = currentTarget.latitude
                                        addPoiInitialLng = currentTarget.longitude
                                        addPoiLinkedOfficialId = null
                                        addPoiExistingCommunityId = null
                                        addPoiInitialName = ""
                                        addPoiInitialAddress = ""
                                        showAddPoiSheet = true
                                    },
                                    label = { Text(stringResource(R.string.action_add_poi)) }
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            if (mapSizePx != size) mapSizePx = size
                        }
                ) {
                    val mapPaddingBottom = if (selectedPoi != null) STATION_OVERLAY_CARD_HEIGHT else 0.dp
                    val mapLibreStyle = remember(settings.mapBaseView, settings.mapTheme) {
                        resolvePhoneMapLibreStyle(settings, preferDark = false)
                    }

                    LibreMap(
                        modifier = Modifier.fillMaxSize(),
                        styleUrl = mapLibreStyle.styleUrl ?: MapTheme.Voyager.styleUrl,
                        styleJson = mapLibreStyle.styleJson,
                        initialCameraPosition = LatLng(defaultLat, defaultLng) to defaultZoom,
                        contentPaddingBottom = mapPaddingBottom,
                        onMapReady = { mapLibreMap = it },
                        poisInView = filteredPois,
                        selectedPoiId = selectedPoi?.id,
                        availabilityByPoiId = mapData.availabilityByPoiId,
                        onPoiClick = { poi ->
                            if (poi != null && selectedPoi == null && !isCheapestFilterActive) {
                                poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
                            }
                            selectedPoi = poi
                        },
                        effectiveEnergyTypes = settings.effectiveMapEnergyFilterIds(),
                        effectivePowerLevels = settings.effectiveIrvePowerLevels(),
                        userLat = userLat,
                        userLon = userLon,
                        userHeading = userHeading,
                        weatherRadarEnabled = "weather" in settings.selectedOverpassAmenityTypes,
                        trafficEvents = if (settings.mapTrafficEnabled) {
                            mapData.trafficInfo?.events.orEmpty()
                        } else {
                            emptyList()
                        },
                    )

                    MapLoadingOverlay(
                        isLoading = mapData.isLoading,
                        palette = palette
                    )

                    MapBaseViewControl(
                        current = settings.mapBaseView,
                        onSelect = { settingsManager.setMapBaseView(it) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 16.dp, end = 16.dp)
                            .zIndex(1f)
                    )

                    // Scale/compass use throttled overlay state so pan does not recompose POI layers.
                    MapOverlayWidgets(
                        bearing = overlayBearing,
                        zoom = overlayZoom,
                        latitude = overlayLat,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 16.dp, bottom = mapPaddingBottom + 16.dp)
                            .zIndex(1f)
                    )

                    MapControlsOverlay(
                        bearing = overlayBearing,
                        onResetNorth = {
                            val map = mapLibreMap ?: return@MapControlsOverlay
                            val current = map.cameraPosition
                            map.animateCamera(
                                CameraUpdateFactory.newCameraPosition(
                                    CameraPosition.Builder()
                                        .target(current.target)
                                        .zoom(current.zoom)
                                        .tilt(current.tilt)
                                        .bearing(0.0)
                                        .build()
                                )
                            )
                        },
                        onLocateMe = {
                            scope.launch {
                                val targetLat = userLat
                                val targetLon = userLon
                                if (targetLat != null && targetLon != null) {
                                    mapLibreMap?.animateCamera(
                                        CameraUpdateFactory.newLatLngZoom(
                                            LatLng(targetLat, targetLon),
                                            overlayZoom.toDouble().coerceAtLeast(15.0)
                                        )
                                    )
                                } else {
                                    val (lat, lon) = LocationHelper.getInitialLocation(context, settingsManager)
                                    mapLibreMap?.animateCamera(
                                        CameraUpdateFactory.newLatLngZoom(
                                            LatLng(lat, lon),
                                            15.0
                                        )
                                    )
                                }
                            }
                        },
                        onZoomIn = {
                            scope.launch { mapLibreMap?.animateCamera(CameraUpdateFactory.zoomIn()) }
                        },
                        onZoomOut = {
                            scope.launch { mapLibreMap?.animateCamera(CameraUpdateFactory.zoomOut()) }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = mapPaddingBottom + 16.dp)
                            .zIndex(1f)
                    )

                }
            }
        }

        PoiOverlayHost(
            context = context,
            settingsManager = settingsManager,
            settings = settings,
            availabilityByPoiId = mapData.availabilityByPoiId,
            favoritesRepo = favoritesRepo,
            favoriteIds = favoriteIds,
            setFavoriteIds = { favoriteIds = it },
            communityRepo = communityRepo,
            selectedPoi = selectedPoi,
            onSelectedPoiChange = {
                selectedPoi = it
                if (it == null && !isCheapestFilterActive) {
                    poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
                }
            },
            sortOrder = poiSortOrder,
            poisForOverlay = filteredPois,
            onCenterMapOnPoi = { poi ->
                scope.launch {
                    mapLibreMap?.animateCamera(
                        CameraUpdateFactory.newLatLng(
                            LatLng(poi.latitude, poi.longitude)
                        )
                    )
                }
            },
            onInvalidate = { mapActions.invalidate() },
            initialSelectedPoi = initialSelectedPoi,
            detailRequestPoiId = detailRequestPoiId,
            onDetailRequestConsumed = { detailRequestPoiId = null },
            carouselModifier = Modifier.align(Alignment.BottomCenter),
        )
        }
    }
}
