package fr.geoking.gaston.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.LocationManager
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.*
import fr.geoking.gaston.CacheManager
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.ThemeMode
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.poi.MapVisiblePoiSync
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.poi.PoiSearchRequest
import fr.geoking.gaston.poi.PoiSearchResult
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.CheapestStationsMode
import fr.geoking.gaston.poi.MapPoiFilter
import fr.geoking.gaston.poi.calculateBoundsFromMapViewport
import fr.geoking.gaston.ui.map.CheapestStationsFab
import fr.geoking.gaston.ui.map.applyCheapestModeForMap
import fr.geoking.gaston.ui.map.coerceCheapestModeForScope
import fr.geoking.gaston.ui.map.shouldShowCheapestFab
import fr.geoking.gaston.ui.map.toCheapestEnergyScope
import fr.geoking.gaston.filterPoisByViewport
import fr.geoking.gaston.poi.anyProvidesElectric
import fr.geoking.gaston.poi.anyProvidesFuel
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory
import fr.geoking.gaston.api.belib.matchAvailabilityToPois
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.api.traffic.TrafficInfo
import fr.geoking.gaston.api.traffic.TrafficProviderFactory
import fr.geoking.gaston.api.traffic.TrafficRequest
import fr.geoking.gaston.api.traffic.TrafficSeverity
import fr.geoking.gaston.api.traffic.toPoi
import fr.geoking.gaston.shared.diagnostics.DiagnosticStore
import fr.geoking.gaston.shared.network.NetworkException
import fr.geoking.gaston.community.CommunityPoiRepository
import fr.geoking.gaston.community.FavoritesRepository
import fr.geoking.gaston.community.isCommunityPoiId
import fr.geoking.gaston.ui.components.MapScaffold
import fr.geoking.gaston.premium.BillingManager
import fr.geoking.gaston.ui.components.*
import fr.geoking.gaston.ui.components.PremiumPaywallPopup
import fr.geoking.gaston.ui.ColorHelper
import fr.geoking.gaston.ui.map.AddPoiSheet
import fr.geoking.gaston.ui.map.InspectableGoogleMap
import fr.geoking.gaston.ui.map.PoiDetailCard
import fr.geoking.gaston.ui.map.PoiDetailsFullscreenDialog
import fr.geoking.gaston.ui.map.PoiMarkerHelper
import fr.geoking.gaston.ui.map.PhoneMapPoiHitTest
import fr.geoking.gaston.ui.map.MarkerStyle
import fr.geoking.gaston.ui.map.MapBaseViewControl
import fr.geoking.gaston.ui.components.MapOverlayWidgets
import fr.geoking.gaston.MapBaseView
import fr.geoking.gaston.ui.anim.AnimationPalette
import fr.geoking.gaston.ui.anim.AnimationPalettes
import fr.geoking.gaston.intent.IntentNavigationHelper
import fr.geoking.gaston.poi.PoiMerger
import fr.geoking.gaston.poi.resolveAvailabilitySummary
import fr.geoking.gaston.StationMapFilters
import fr.geoking.gaston.api.geocoding.GeocodedPlace
import fr.geoking.gaston.api.geocoding.GeocodingClient
import fr.geoking.gaston.effectiveIrvePowerLevels
import fr.geoking.gaston.effectiveMapEnergyFilterIds
import fr.geoking.gaston.effectiveProvidersAt
import fr.geoking.gaston.isRadarMapLayerOn
import fr.geoking.gaston.ui.dashboard.GastonTheme
import fr.geoking.gaston.ui.dashboard.PhoneDashboardDestinationSearch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import fr.geoking.gaston.ui.map.LastMapCameraStore
import fr.geoking.gaston.ui.map.MapCameraSample
import fr.geoking.gaston.ui.map.MapErrorBanner
import fr.geoking.gaston.ui.map.rememberErrorClipboardCopyHandler
import fr.geoking.gaston.ui.map.rememberMapDataState
import fr.geoking.gaston.ui.map.PoiOverlayHost
import fr.geoking.gaston.ui.map.STATION_OVERLAY_CARD_HEIGHT
import fr.geoking.gaston.ui.map.components.AutoMapHeading
/** Converts a vector drawable to a BitmapDescriptor for map markers (fromResource only supports bitmaps). Scales with zoom when sizePx varies. */
private fun vectorDrawableToBitmapDescriptor(
    context: android.content.Context,
    drawableResId: Int,
    sizePx: Int
): BitmapDescriptor? {
    val drawable = ContextCompat.getDrawable(context, drawableResId) ?: return null
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/** Marker size in px (fixed, not scaling with zoom). */
private fun markerSizePxForZoom(zoom: Float): Int {
    // Larger marker + label for readability on phone screens.
    return 120
}

private data class LoadedPoiRegion(
    val centerLat: Double,
    val centerLng: Double,
    val maxRadiusKmLoaded: Int,
    val loadedAtMs: Long
)

@OptIn(ExperimentalMaterial3Api::class, kotlinx.coroutines.FlowPreview::class)
@Composable
fun MapScreen(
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
    initialCenter: LatLng? = null,
    initialZoom: Float? = null,
    showAds: Boolean = false
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val settings by settingsManager.settings.collectAsState()
    val errorLog by diagnostics.errorLog.collectAsState()
    var showMapSettings by remember { mutableStateOf(false) }
    var initialSettingsPage by remember { mutableStateOf(SettingsScreenPage.MapConfig) }
    var showAddPoiSheet by remember { mutableStateOf(false) }
    var addPoiLinkedOfficialId by remember { mutableStateOf<String?>(null) }
    var addPoiInitialName by remember { mutableStateOf("") }
    var addPoiInitialAddress by remember { mutableStateOf("") }
    var addPoiInitialLat by remember { mutableStateOf<Double?>(null) }
    var addPoiInitialLng by remember { mutableStateOf<Double?>(null) }
    var addPoiExistingCommunityId by remember { mutableStateOf<String?>(null) }
    var showFavoritesOnly by remember { mutableStateOf(false) }
    var cheapestMode by remember { mutableStateOf(CheapestStationsMode.OFF) }
    var showAddressSearch by remember { mutableStateOf(false) }
    var favoriteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val billingManager = org.koin.compose.koinInject<fr.geoking.gaston.premium.BillingManager>()
    var showPaywallForFavorite by remember { mutableStateOf(false) }
    var poiSortOrder by remember { mutableStateOf(fr.geoking.gaston.ui.map.PoiSortOrder.Distance) }
    var fullErrorMessageToShow by remember { mutableStateOf<String?>(null) }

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
    val defaultZoom = initialZoom ?: if (initialSelectedPoi != null || initialCenter != null) 15f else 12f

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(defaultLat, defaultLng), defaultZoom)
    }

    /** Idle center for providers / corridors — not the live drag target. */
    var idleCameraTarget by remember {
        mutableStateOf(cameraPositionState.position.target)
    }
    var syncedPoiViewport by remember { mutableStateOf<MapViewport?>(null) }
    var mapSizePx by remember { mutableStateOf(IntSize.Zero) }

    val cameraTarget = idleCameraTarget
    // Road-following corridors when Zone de danger amenity is on (R2 tiles / radar-roads).
    val drawCorridors =
        fr.geoking.gaston.radar.RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
            radarAmenitySelected = settings.isRadarMapLayerOn(),
        )
    LaunchedEffect(cameraTarget.latitude, cameraTarget.longitude, drawCorridors) {
        if (drawCorridors) {
            fr.geoking.gaston.radar.RadarCorridorStore.request(cameraTarget.latitude, cameraTarget.longitude)
        }
    }
    val corridorRings by fr.geoking.gaston.radar.RadarCorridorStore.rings.collectAsState()
    val corridorAvailability by fr.geoking.gaston.radar.RadarCorridorStore.availability.collectAsState()
    val showCorridorsUnavailable = fr.geoking.gaston.radar.RadarCorridorUnavailableUi.shouldShowHint(
        drawCorridors = drawCorridors,
        availability = corridorAvailability,
        ringCount = corridorRings.size,
    )
    val effectiveProviders = remember(settings, cameraTarget.latitude, cameraTarget.longitude) {
        settings.effectiveProvidersAt(cameraTarget.latitude, cameraTarget.longitude)
    }

    var didInitialCenter by remember { mutableStateOf(false) }

    LaunchedEffect(hasLocationPermission) {
        if (hasLocationPermission && !didInitialCenter && initialSelectedPoi == null && initialCenter == null) {
            val (lat, lon) = LocationHelper.getInitialLocation(context, settingsManager)
            cameraPositionState.position = CameraPosition.fromLatLngZoom(
                LatLng(lat, lon),
                12f
            )
            didInitialCenter = true
        }
    }

    // Freeze POI cull + LastMapCameraStore until the gesture settles (and apply padded hysteresis).
    LaunchedEffect(cameraPositionState, mapSizePx.width, mapSizePx.height) {
        snapshotFlow { cameraPositionState.isMoving to cameraPositionState.position }
            .collect { (moving, pos) ->
                if (moving) return@collect
                idleCameraTarget = pos.target
                LastMapCameraStore.update(
                    pos.target.latitude,
                    pos.target.longitude,
                    pos.zoom,
                    mapSizePx.width,
                    mapSizePx.height,
                )
                val bounds = cameraPositionState.projection?.visibleRegion?.latLngBounds
                val visible = if (bounds != null) {
                    MapViewport(
                        zoom = pos.zoom,
                        mapWidthPx = mapSizePx.width.coerceAtLeast(1),
                        mapHeightPx = mapSizePx.height.coerceAtLeast(1),
                        minLat = bounds.southwest.latitude,
                        maxLat = bounds.northeast.latitude,
                        minLng = bounds.southwest.longitude,
                        maxLng = bounds.northeast.longitude,
                    )
                } else {
                    calculateBoundsFromMapViewport(
                        pos.target.latitude,
                        pos.target.longitude,
                        pos.zoom,
                        mapSizePx.width.coerceAtLeast(1),
                        mapSizePx.height.coerceAtLeast(1),
                    )
                }
                if (MapVisiblePoiSync.shouldRefreshSyncedViewport(syncedPoiViewport, visible)) {
                    syncedPoiViewport = MapVisiblePoiSync.expand(visible)
                }
            }
    }

    var selectedPoi by remember { mutableStateOf<Poi?>(initialSelectedPoi) }
    var detailRequestPoiId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(favoritesRepo) {
        if (favoritesRepo != null) {
            favoriteIds = favoritesRepo.getFavorites().map { it.id }.toSet()
        }
    }

    fun currentMapCameraSample(): MapCameraSample {
        val pos = cameraPositionState.position
        return MapCameraSample(pos.target.latitude, pos.target.longitude, pos.zoom)
    }

    val cameraFlow = remember(cameraPositionState) {
        snapshotFlow { cameraPositionState.isMoving to cameraPositionState.position }
            .map { (moving, pos) ->
                if (moving) null
                else MapCameraSample(pos.target.latitude, pos.target.longitude, pos.zoom)
            }
            .filterNotNull()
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

    val filteredBySettings = remember(mapData.cachedPois, settings, effectiveProviders) {
        StationMapFilters.apply(
            settings = settings,
            pois = mapData.cachedPois,
            providers = effectiveProviders,
            skipWhenOnlyOverpass = true
        )
    }

    val poisInView = remember(
        filteredBySettings,
        syncedPoiViewport,
        cameraTarget,
        mapSizePx,
    ) {
        val viewport = syncedPoiViewport
        if (viewport != null) {
            filterPoisByViewport(filteredBySettings, viewport)
        } else {
            filterPoisByViewport(
                pois = filteredBySettings,
                lat = cameraTarget.latitude,
                lon = cameraTarget.longitude,
                zoom = cameraPositionState.position.zoom,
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

    val isLuxembourg = remember(cameraTarget) {
        fr.geoking.gaston.countryCodesAtMapPosition(
            cameraTarget.latitude,
            cameraTarget.longitude
        ).contains("LU")
    }

    val currentSearchMode = rememberSearchMode(settings)
    val cheapestEnergyScope = currentSearchMode.toCheapestEnergyScope()
    // Reset incompatible cheapest mode when leaving Fuel / EV (radar isolation).
    LaunchedEffect(cheapestEnergyScope) {
        val coerced = coerceCheapestModeForScope(cheapestMode, cheapestEnergyScope)
        if (coerced != cheapestMode) {
            cheapestMode = coerced
            poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
        }
    }

    val cheapestOriginLat = userLat ?: cameraTarget.latitude
    val cheapestOriginLon = userLon ?: cameraTarget.longitude

    /**
     * POIs on the map and in the bottom sheet — same list (carte ↔ menu).
     * Cheapest mode applied via [applyCheapestModeForMap] after viewport cull.
     */
    val filteredPois = remember(
        basePois,
        cheapestMode,
        settings,
        isLuxembourg,
        currentSearchMode,
        cheapestOriginLat,
        cheapestOriginLon,
        userHeading,
    ) {
        applyCheapestModeForMap(
            basePois = basePois,
            mode = cheapestMode,
            searchMode = currentSearchMode,
            settings = settings,
            isLuxembourg = isLuxembourg,
            fromLat = cheapestOriginLat,
            fromLon = cheapestOriginLon,
            headingDegrees = userHeading,
        )
    }

    val cheapestStationsToast = stringResource(R.string.cheapest_stations_toast, filteredPois.size)
    LaunchedEffect(cheapestMode) {
        if (cheapestMode.isActive) {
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
            title = stringResource(R.string.map_title_gas_stations),
            settingsManager = settingsManager,
            mapCenterLatitude = cameraPositionState.position.target.latitude,
            mapCenterLongitude = cameraPositionState.position.target.longitude,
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
                if (shouldShowCheapestFab(currentSearchMode, cheapestMode, basePois)) {
                    CheapestStationsFab(
                        mode = cheapestMode,
                        energyScope = cheapestEnergyScope,
                        onModeChange = { next ->
                            cheapestMode = next
                            if (next.isActive) {
                                poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Price
                            } else {
                                poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
                                selectedPoi = null
                            }
                        },
                    )
                }
            }
        ) { padding ->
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
                            userLat = cameraPositionState.position.target.latitude,
                            userLon = cameraPositionState.position.target.longitude,
                            selectedSearchLocation = null,
                            settings = settings,
                            onLocationSelected = { loc ->
                                if (loc != null) {
                                    scope.launch {
                                        cameraPositionState.animate(
                                            CameraUpdateFactory.newLatLngZoom(
                                                LatLng(loc.latitude, loc.longitude),
                                                15f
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
                                        addPoiInitialLat = cameraPositionState.position.target.latitude
                                        addPoiInitialLng = cameraPositionState.position.target.longitude
                                        addPoiLinkedOfficialId = null
                                        addPoiExistingCommunityId = null
                                        addPoiInitialName = ""
                                        addPoiInitialAddress = ""
                                        showAddPoiSheet = true
                                    },
                                    label = { Text(stringResource(R.string.action_add_poi)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Add,
                                            null,
                                            Modifier.size(18.dp)
                                        )
                                    }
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
                    val googleMapType = when (settings.mapBaseView) {
                        MapBaseView.Streets -> MapType.NORMAL
                        MapBaseView.Satellite -> MapType.SATELLITE
                        MapBaseView.Hybrid -> MapType.HYBRID
                        MapBaseView.Terrain -> MapType.TERRAIN
                    }

                    InspectableGoogleMap(
                        modifier = Modifier.fillMaxSize(),
                        cameraPositionState = cameraPositionState,
                        properties = MapProperties(
                            isMyLocationEnabled = hasLocationPermission,
                            isTrafficEnabled = settings.mapTrafficEnabled,
                            mapType = googleMapType,
                            mapStyleOptions = null // On phone, keep map in day theme
                        ),
                        uiSettings = MapUiSettings(
                            myLocationButtonEnabled = false,
                            compassEnabled = false,
                        ),
                        contentPadding = PaddingValues(bottom = mapPaddingBottom),
                        onMapClick = { latLng ->
                            val projection = cameraPositionState.projection
                            if (projection == null) {
                                selectedPoi = null
                                return@InspectableGoogleMap
                            }
                            val screenPoint = projection.toScreenLocation(latLng)
                            val nearestPoi = PhoneMapPoiHitTest.findNearestPoiAtScreenPoint(
                                screenX = screenPoint.x.toFloat(),
                                screenY = screenPoint.y.toFloat(),
                                pois = filteredPois,
                                markerWidthPx = 120,
                            ) { poi ->
                                val pos = projection.toScreenLocation(
                                    LatLng(poi.latitude, poi.longitude)
                                )
                                pos.x.toFloat() to pos.y.toFloat()
                            }
                            if (nearestPoi != null) {
                                if (selectedPoi == null && !cheapestMode.isActive) {
                                    poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
                                }
                                selectedPoi = nearestPoi
                            } else {
                                selectedPoi = null
                            }
                        }
                    ) {
                        val zoom = cameraPositionState.position.zoom
                        val sizePx = remember(zoom) { markerSizePxForZoom(zoom) }

                        val effectiveEnergies = settings.effectiveMapEnergyFilterIds()
                        val effectivePowerLevels = settings.effectiveIrvePowerLevels()

                        val userLocationIcon = remember(context) {
                            val density = context.resources.displayMetrics.density
                            val bitmap = fr.geoking.gaston.ui.map.UserLocationMarkerHelper.createUserLocationBitmap(density)
                            BitmapDescriptorFactory.fromBitmap(bitmap)
                        }

                        if (userLat != null && userLon != null) {
                            Marker(
                                state = rememberUpdatedMarkerState(position = LatLng(userLat!!, userLon!!)),
                                icon = userLocationIcon,
                                rotation = userHeading,
                                anchor = Offset(0.5f, 0.5f),
                                flat = true,
                                zIndex = 100f,
                                onClick = { true }
                            )
                        }

                        val poisToShow = filteredPois

                        // Road-following corridors along approach roads (R2 / radar-roads).
                        // No approach → pin only (no legacy wedge). Bidirectional → one ring per path.
                        if (drawCorridors) {
                            corridorRings.forEach { overlay ->
                                if (overlay.points.size < 4) return@forEach
                                val fill = fr.geoking.gaston.radar.RadarCorridorStyle.fillArgb(overlay.synthetic)
                                val stroke = fr.geoking.gaston.radar.RadarCorridorStyle.strokeArgb(overlay.synthetic)
                                Polygon(
                                    points = overlay.points.map { (lat, lon) -> LatLng(lat, lon) },
                                    strokeColor = Color(stroke.toLong() and 0xFFFFFFFFL),
                                    strokeWidth = 4.5f,
                                    fillColor = Color(fill.toLong() and 0xFFFFFFFFL),
                                )
                            }
                        }

                        // Legacy AFFTAC wedges — off; Zone de danger uses road corridors above.
                        if (fr.geoking.gaston.radar.RadarMapOverlayPolicy.shouldDrawLegacySectorOverlays()) {
                            poisToShow.filter { it.poiCategory == PoiCategory.Radar }.forEach { poi ->
                                fr.geoking.gaston.aac.DangerZoneTriangle.overlayRingsForRadarPoi(poi)
                                    .forEach { overlay ->
                                        if (overlay.points.size < 4) return@forEach
                                        Polygon(
                                            points = overlay.points.map { (lat, lon) -> LatLng(lat, lon) },
                                            strokeColor = Color(overlay.strokeArgb.toLong() and 0xFFFFFFFFL),
                                            strokeWidth = 3f,
                                            fillColor = Color(overlay.fillArgb.toLong() and 0xFFFFFFFFL),
                                        )
                                    }
                            }
                        }

                        val fuelIdsForCheapest = effectiveEnergies - "electric"
                        val top3Prices = remember(poisToShow, fuelIdsForCheapest) {
                            if (fuelIdsForCheapest.isEmpty()) emptyList<Double>()
                            else {
                                basePois.flatMap { poi ->
                                    poi.fuelPrices?.filter { !it.outOfStock && MapPoiFilter.fuelNameToId(it.fuelName) in fuelIdsForCheapest }
                                        ?.map { it.price } ?: emptyList()
                                }.distinct().sorted().take(3)
                            }
                        }

                        poisToShow.forEach { poi ->
                            val availability = poi.resolveAvailabilitySummary(mapData.availabilityByPoiId[poi.id])
                            val isPoiSelected = selectedPoi?.id == poi.id
                            val cheapestRank = remember(poi, top3Prices, fuelIdsForCheapest) {
                                val minPoiPrice = poi.fuelPrices?.filter { !it.outOfStock && MapPoiFilter.fuelNameToId(it.fuelName) in fuelIdsForCheapest }
                                    ?.minOfOrNull { it.price }
                                if (minPoiPrice == null) null
                                else {
                                    val idx = top3Prices.indexOf(minPoiPrice)
                                    if (idx != -1) idx + 1 else null
                                }
                            }
                            val markerBitmap = remember(poi, effectiveEnergies, effectivePowerLevels, isPoiSelected, cheapestRank, sizePx, availability) {
                                BitmapDescriptorFactory.fromBitmap(
                                    PoiMarkerHelper.getMarkerBitmap(
                                        context = context,
                                        poi = poi,
                                        effectiveEnergyTypes = effectiveEnergies,
                                        effectivePowerLevels = effectivePowerLevels,
                                        isSelected = isPoiSelected,
                                        cheapestRank = cheapestRank,
                                        sizePx = sizePx,
                                        availability = availability,
                                        markerStyle = MarkerStyle.Bubble
                                    )
                                )
                            }

                            Marker(
                                state = rememberUpdatedMarkerState(position = LatLng(poi.latitude, poi.longitude)),
                                title = poi.name,
                                snippet = poi.address,
                                icon = markerBitmap,
                                anchor = Offset(0.5f, 1f),
                                // SDK consumes marker taps before onMapClick; select here.
                                // Near-miss taps use PhoneMapPoiHitTest in onMapClick.
                                onClick = {
                                    if (selectedPoi == null && !cheapestMode.isActive) {
                                        poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
                                    }
                                    selectedPoi = poi
                                    true
                                }
                            )
                        }
                        if (settings.mapTrafficEnabled) {
                            val providerName = when (mapData.trafficInfo?.providerId) {
                                "bison_fute", "france_traffic" -> "Bison Futé"
                                "tomtom" -> "TomTom Traffic"
                                "cita" -> "CITA Traffic"
                                else -> "Traffic"
                            }
                            mapData.trafficInfo?.events?.forEach { event ->
                                val poiLat = event.poiLatitude ?: return@forEach
                                val poiLon = event.poiLongitude ?: return@forEach
                                val trafficPoi = remember(event, providerName) { event.toPoi(providerName) }

                                val zonePoints = event.zonePoints
                                if (zonePoints != null && zonePoints.size >= 2) {
                                    val polygonLatLngs = if (zonePoints.size == 2) {
                                        val p1 = zonePoints[0]
                                        val p2 = zonePoints[1]
                                        val latMin = minOf(p1.first, p2.first)
                                        var latMax = maxOf(p1.first, p2.first)
                                        val lonMin = minOf(p1.second, p2.second)
                                        var lonMax = maxOf(p1.second, p2.second)
                                        if (latMax == latMin) latMax += 0.0001
                                        if (lonMax == lonMin) lonMax += 0.0001
                                        listOf(
                                            LatLng(latMin, lonMin),
                                            LatLng(latMax, lonMin),
                                            LatLng(latMax, lonMax),
                                            LatLng(latMin, lonMax)
                                        )
                                    } else {
                                        zonePoints.map { LatLng(it.first, it.second) }
                                    }

                                    val strokeColor = when (event.severity) {
                                        TrafficSeverity.Normal -> Color(0xFF4CAF50)
                                        TrafficSeverity.Congestion -> Color(0xFFFF9800)
                                        TrafficSeverity.Closure, TrafficSeverity.Accident, TrafficSeverity.Roadworks -> Color(0xFFE53935)
                                        TrafficSeverity.Unknown -> Color(0xFFFFC107)
                                    }
                                    val fillColor = strokeColor.copy(alpha = 0.3f)

                                    Polygon(
                                        points = polygonLatLngs,
                                        strokeColor = strokeColor,
                                        strokeWidth = 4f,
                                        fillColor = fillColor,
                                        clickable = true,
                                        onClick = {
                                            selectedPoi = trafficPoi
                                        }
                                    )
                                }

                                val isPoiSelected = selectedPoi?.id == trafficPoi.id
                                val markerSizePx = if (isPoiSelected) 160 else 120
                                val effectiveEnergies = remember(settings) { settings.effectiveMapEnergyFilterIds() }
                                val effectivePowerLevels = remember(settings) { settings.effectiveIrvePowerLevels() }
                                val markerBitmap = remember(trafficPoi, isPoiSelected, markerSizePx) {
                                    BitmapDescriptorFactory.fromBitmap(
                                        PoiMarkerHelper.getMarkerBitmap(
                                            context = context,
                                            poi = trafficPoi,
                                            effectiveEnergyTypes = effectiveEnergies,
                                            effectivePowerLevels = effectivePowerLevels,
                                            isSelected = isPoiSelected,
                                            sizePx = markerSizePx,
                                            markerStyle = MarkerStyle.Circle
                                        )
                                    )
                                }

                                Marker(
                                    state = rememberUpdatedMarkerState(position = LatLng(poiLat, poiLon)),
                                    title = trafficPoi.name,
                                    snippet = trafficPoi.address,
                                    icon = markerBitmap,
                                    anchor = Offset(0.5f, 1f),
                                    onClick = {
                                        selectedPoi = trafficPoi
                                        true
                                    }
                                )
                            }
                        }
                    }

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

                    if (showCorridorsUnavailable) {
                        fr.geoking.gaston.ui.map.RadarCorridorsUnavailableHint(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = mapPaddingBottom + 56.dp)
                                .zIndex(2f),
                        )
                    }

                    // Map overlay scale widget (placed at the bottom-left, shifts up if bottom sheet is shown)
                    MapOverlayWidgets(
                        bearing = cameraPositionState.position.bearing,
                        zoom = cameraPositionState.position.zoom,
                        latitude = cameraPositionState.position.target.latitude,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 16.dp, bottom = mapPaddingBottom + 16.dp)
                            .zIndex(1f)
                    )

                    MapControlsOverlay(
                        bearing = cameraPositionState.position.bearing,
                        onResetNorth = {
                            scope.launch {
                                val current = cameraPositionState.position
                                cameraPositionState.animate(
                                    CameraUpdateFactory.newCameraPosition(
                                        CameraPosition.Builder(current).bearing(0f).build()
                                    )
                                )
                            }
                        },
                        onLocateMe = {
                            scope.launch {
                                val targetLat = userLat
                                val targetLon = userLon
                                if (targetLat != null && targetLon != null) {
                                    cameraPositionState.animate(
                                        CameraUpdateFactory.newLatLngZoom(
                                            LatLng(targetLat, targetLon),
                                            cameraPositionState.position.zoom.coerceAtLeast(15f)
                                        )
                                    )
                                } else {
                                    val (lat, lon) = LocationHelper.getInitialLocation(context, settingsManager)
                                    cameraPositionState.animate(
                                        CameraUpdateFactory.newLatLngZoom(
                                            LatLng(lat, lon),
                                            15f
                                        )
                                    )
                                }
                            }
                        },
                        onZoomIn = {
                            scope.launch { cameraPositionState.animate(CameraUpdateFactory.zoomIn()) }
                        },
                        onZoomOut = {
                            scope.launch { cameraPositionState.animate(CameraUpdateFactory.zoomOut()) }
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
                if (it == null && !cheapestMode.isActive) {
                    poiSortOrder = fr.geoking.gaston.ui.map.PoiSortOrder.Distance
                }
            },
            sortOrder = poiSortOrder,
            poisForOverlay = filteredPois,
            onCenterMapOnPoi = { poi ->
                scope.launch {
                    cameraPositionState.animate(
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

@Preview(showBackground = true, backgroundColor = 0xFF0F172A)
@Composable
private fun MapScreenPreview() {
    val context = LocalContext.current
    val fakeDiagnostics = remember { DiagnosticStore() }
    val fakeSettingsManager = remember {
        SettingsManager(context).apply {
            setPoiProviderTypes(setOf(PoiProviderType.Routex))
        }
    }
    val fakePoiProvider = object : PoiProvider {
        override suspend fun getGasStations(
            latitude: Double,
            longitude: Double,
            viewport: MapViewport?
        ): List<Poi> = emptyList()
    }

    MapScreen(
        poiProvider = fakePoiProvider,
        availabilityProviderFactory = null,
        settingsManager = fakeSettingsManager,
        authManager = fr.geoking.gaston.feature.auth.GoogleAuthManager(
            context,
            fakeSettingsManager,
            fakeDiagnostics,
            com.google.firebase.auth.FirebaseAuth.getInstance()
        ),
        diagnostics = fakeDiagnostics,
        palette = AnimationPalettes.paletteFor(0),
        onBack = {}
    )
}
