package fr.geoking.gaston

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import fr.geoking.gaston.BuildConfig
import fr.geoking.gaston.R
import androidx.compose.ui.res.stringResource
import fr.geoking.gaston.shared.diagnostics.DiagnosticStore
import fr.geoking.gaston.shared.network.NetworkService
import fr.geoking.gaston.shared.network.NetworkStatus
import fr.geoking.gaston.di.MapDeps
import fr.geoking.gaston.di.MapModuleLoader
import fr.geoking.gaston.radar.DangerZoneAlertCoordinator
import fr.geoking.gaston.ui.map.maplibre.DirectionsMapScreen
import androidx.compose.ui.zIndex
import fr.geoking.gaston.ui.map.GastonDebugLogOverlay
import fr.geoking.gaston.ui.map.MapFactory
import fr.geoking.gaston.ui.EmergencyScreen
import fr.geoking.gaston.ui.PhoneNetworkLocationScreen
import fr.geoking.gaston.ui.PhoneDashboardScreen
import fr.geoking.gaston.ui.accident.AccidentFeatureScreen
import fr.geoking.gaston.ui.maintenance.MaintenanceFeatureScreen
import fr.geoking.gaston.ui.parked.ParkedCarFeatureScreen
import fr.geoking.gaston.ui.AutoDebugScreen
import fr.geoking.gaston.ui.components.NetworkStatusIcon
import fr.geoking.gaston.ui.dashboard.GastonTheme
import fr.geoking.gaston.ui.FavoritesScreen
import fr.geoking.gaston.ui.RoutePlanningScreen
import fr.geoking.gaston.api.routing.RouteResult
import fr.geoking.gaston.ui.SettingsScreen
import fr.geoking.gaston.ui.SettingsScreenPage
import fr.geoking.gaston.ui.FuelForecastScreen
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.repository.FuelForecastRepository
import fr.geoking.gaston.ui.UpdateAvailableDialog
import fr.geoking.gaston.ui.UpdateDownloadBubble
import fr.geoking.gaston.ui.anim.AnimationPalettes
import com.google.android.play.core.appupdate.AppUpdateInfo
import fr.geoking.gaston.update.InAppUpdateHelper
import fr.geoking.gaston.update.PlayUpdateProgressMonitor
import fr.geoking.gaston.update.UpdateBubbleState
import fr.geoking.gaston.feature.auth.GoogleAuthManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import fr.geoking.gaston.intent.IntentNavigationHelper
import fr.geoking.gaston.intent.NavDestination
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.android.ext.android.get
import org.koin.android.ext.android.getKoin
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.geoking.gaston.ui.components.DisclaimerDialog

class MainActivity : ComponentActivity() {

    private val inAppUpdateHelper by lazy { get<InAppUpdateHelper>() }
    private val updateProgressMonitor by lazy { get<PlayUpdateProgressMonitor>() }
    private val mapDepsState = MutableStateFlow<MapDeps?>(null)
    private val pendingNavDestination = MutableStateFlow<NavDestination?>(null)
    private val pendingRememberParked = MutableStateFlow<RememberParkedRequest?>(null)
    private val pendingOpenRadarMap = MutableStateFlow<OpenRadarMapRequest?>(null)
    private val pendingOpenNetworkInfo = MutableStateFlow(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        inAppUpdateHelper.consumeLaunchIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val nav = IntentNavigationHelper.parseNavIntent(intent)
        if (nav != null) {
            pendingNavDestination.value = nav
        }
        when (intent.action) {
            ParkedCarIntents.ACTION_REMEMBER,
            ParkedCarIntents.ACTION_VIEW_PARKED,
            -> {
                val vehicleId = intent.getStringExtra(ParkedCarIntents.EXTRA_VEHICLE_ID)
                val lat = intent.getDoubleExtra(ParkedCarIntents.EXTRA_LATITUDE, Double.NaN)
                val lon = intent.getDoubleExtra(ParkedCarIntents.EXTRA_LONGITUDE, Double.NaN)
                pendingRememberParked.value = RememberParkedRequest(
                    vehicleId = vehicleId,
                    latitude = lat.takeUnless { it.isNaN() },
                    longitude = lon.takeUnless { it.isNaN() },
                )
            }
            NetworkLocationIntents.ACTION_OPEN_NETWORK_INFO -> {
                pendingOpenNetworkInfo.value = true
            }
            RadarMapIntents.ACTION_OPEN_RADAR_MAP -> {
                val lat = intent.getDoubleExtra(RadarMapIntents.EXTRA_LATITUDE, Double.NaN)
                val lon = intent.getDoubleExtra(RadarMapIntents.EXTRA_LONGITUDE, Double.NaN)
                pendingOpenRadarMap.value = OpenRadarMapRequest(
                    latitude = lat.takeUnless { it.isNaN() },
                    longitude = lon.takeUnless { it.isNaN() },
                )
            }
        }
    }

    private fun ensureMapDeps() {
        if (mapDepsState.value != null) return
        try {
            MapModuleLoader.ensureLoaded()
            mapDepsState.value = MapDeps(
                poiProvider = get(),
                availabilityProviderFactory = get(),
                communityRepo = get(),
                favoritesRepo = get(),
                trafficProviderFactory = get(),
                weatherProviderFactory = get(),
                routePlanner = get(),
                routingClient = get(),
                tollCalculator = get(),
                tollEstimateService = get(),
                tollRouteComparer = get(),
                osrmRoutingClient = get(),
                geocodingClient = get(),
                dangerZoneRepository = get(),
            )
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "ensureMapDeps: failed to load map dependencies", e)
        }
    }

    private val updateResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            // User cancelled or update failed; can check again later
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        android.util.Log.d("MainActivity", "onCreate start")

        val appError = GastonApplication.initError
        if (appError != null) {
            android.util.Log.e("MainActivity", "Showing startup error (Koin failed)", appError)
            try {
                setContent { StartupErrorContent(appError) }
            } catch (ce: Throwable) {
                android.util.Log.e("MainActivity", "setContent failed for StartupErrorContent", ce)
            }
            return
        }

        val billingManager: fr.geoking.gaston.premium.BillingManager = get()
        val settingsManager: SettingsManager = get()
        lifecycleScope.launch {
            billingManager.refreshStatus()
            billingManager.isPremium.collect { isPremium ->
                settingsManager.setPremium(isPremium)
            }
        }

        handleIntent(intent)
        inAppUpdateHelper.consumeLaunchIntent(intent)

        // Check for updates once at startup.
        // Only meaningful for Play Store distribution.
        if (BuildConfig.IS_PLAYSTORE_DISTRIBUTION) {
            updateProgressMonitor.start()
            inAppUpdateHelper.checkForUpdate()
        }

        try {
            android.util.Log.d("MainActivity", "Resolving Koin dependencies...")
            val diagnostics: DiagnosticStore = get()
            val settingsManager: SettingsManager = get()
            val authManager: GoogleAuthManager? = getKoin().getOrNull()
            val networkService: NetworkService = get()
            val fuelForecastRepository: FuelForecastRepository = get()
            android.util.Log.d("MainActivity", "Dependencies resolved successfully.")

            // Ensure map dependencies are loaded at startup so dashboard POIs load immediately
            ensureMapDeps()

            android.util.Log.d("MainActivity", "Calling setContent...")
            installMainComposeContent(
                diagnostics = diagnostics,
                settingsManager = settingsManager,
                authManager = authManager,
                networkService = networkService,
                fuelForecastRepository = fuelForecastRepository,
                isPlaystoreDistribution = BuildConfig.IS_PLAYSTORE_DISTRIBUTION
            )
            android.util.Log.d("MainActivity", "setContent called successfully.")
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Startup failed", e)
            try {
                setContent { StartupErrorContent(e) }
            } catch (ce: Throwable) {
                android.util.Log.e("MainActivity", "setContent failed for StartupErrorContent (fallback)", ce)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (BuildConfig.IS_PLAYSTORE_DISTRIBUTION) {
            updateProgressMonitor.refresh()
        }
    }

    private fun installMainComposeContent(
        diagnostics: DiagnosticStore,
        settingsManager: SettingsManager,
        authManager: GoogleAuthManager?,
        networkService: NetworkService,
        fuelForecastRepository: FuelForecastRepository,
        isPlaystoreDistribution: Boolean
    ) {
        try {
            setContent {
                MainActivityComposeRoot(
                    diagnostics = diagnostics,
                    settingsManager = settingsManager,
                    authManager = authManager,
                    mapDepsState = mapDepsState,
                    onRequestMapDeps = { ensureMapDeps() },
                    networkService = networkService,
                    fuelForecastRepository = fuelForecastRepository,
                    inAppUpdateHelper = inAppUpdateHelper,
                    updateProgressMonitor = updateProgressMonitor,
                    updateResultLauncher = updateResultLauncher,
                    pendingNavDestination = pendingNavDestination,
                    pendingRememberParked = pendingRememberParked,
                    pendingOpenRadarMap = pendingOpenRadarMap,
                    pendingOpenNetworkInfo = pendingOpenNetworkInfo,
                    isPlaystoreDistribution = isPlaystoreDistribution
                )
            }
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "installMainComposeContent: setContent crashed", e)
            try {
                setContent { StartupErrorContent(e) }
            } catch (ce: Throwable) {
                android.util.Log.e("MainActivity", "installMainComposeContent: fallback setContent crashed", ce)
            }
        }
    }

    override fun onDestroy() {
        // Keep Play listeners across configuration changes so we do not miss
        // FAILED/CANCELED and so the bubble can refresh from a live session.
        if (!isChangingConfigurations) {
            if (BuildConfig.IS_PLAYSTORE_DISTRIBUTION) {
                updateProgressMonitor.stop()
            }
            inAppUpdateHelper.unregister()
        }
        super.onDestroy()
    }
}

@Composable
private fun MainActivityComposeRoot(
    diagnostics: DiagnosticStore,
    settingsManager: SettingsManager,
    authManager: GoogleAuthManager?,
    mapDepsState: kotlinx.coroutines.flow.MutableStateFlow<MapDeps?>,
    onRequestMapDeps: () -> Unit,
    networkService: NetworkService,
    fuelForecastRepository: FuelForecastRepository,
    inAppUpdateHelper: InAppUpdateHelper,
    updateProgressMonitor: PlayUpdateProgressMonitor,
    updateResultLauncher: ActivityResultLauncher<IntentSenderRequest>,
    pendingNavDestination: MutableStateFlow<NavDestination?>,
    pendingRememberParked: MutableStateFlow<RememberParkedRequest?>,
    pendingOpenRadarMap: MutableStateFlow<OpenRadarMapRequest?>,
    pendingOpenNetworkInfo: MutableStateFlow<Boolean>,
    isPlaystoreDistribution: Boolean
) {
    android.util.Log.d("MainActivity", "Compose setContent block running")

    val settings by settingsManager.settings.collectAsState()

    LaunchedEffect(Unit) {
        android.util.Log.d("MainActivity", "Compose first frame")
    }

    val updateAvailable by inAppUpdateHelper.updateAvailable.collectAsState()
    val autoStartUpdate by inAppUpdateHelper.autoStartUpdate.collectAsState()
    LaunchedEffect(updateAvailable, autoStartUpdate) {
        if (autoStartUpdate && updateAvailable != null) {
            inAppUpdateHelper.maybeAutoStartUpdate(updateResultLauncher)
        }
    }

    LaunchedEffect(Unit) {
        if (settings.isLoggedIn) {
            settingsManager.triggerPullAndMerge()
        }
    }

    if (settings.lastAcceptedDisclaimerVersion < BuildConfig.VERSION_CODE) {
        DisclaimerDialog(
            onAccept = {
                settingsManager.saveSettings(settings.copy(lastAcceptedDisclaimerVersion = BuildConfig.VERSION_CODE))
            }
        )
    }

    val context = LocalContext.current
    var hasLocationPermission by remember(context) {
        mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.ACCESS_FINE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }

    val locationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        onResult = { isGranted -> hasLocationPermission = isGranted }
    )

    var hasNotificationPermission by remember(context) {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }
    val notificationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { isGranted -> hasNotificationPermission = isGranted },
    )
    val disclaimerAccepted = settings.lastAcceptedDisclaimerVersion >= BuildConfig.VERSION_CODE
    LaunchedEffect(disclaimerAccepted, hasNotificationPermission) {
        if (
            disclaimerAccepted &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotificationPermission
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val updateBubbleState by updateProgressMonitor.bubbleState.collectAsState()

    // Process-wide HUN + TTS loop (DangerZoneAlertCoordinator, same pattern as border HUN).
    val dangerZoneCoordinator = remember {
        org.koin.core.context.GlobalContext.get().get<DangerZoneAlertCoordinator>()
    }
    val hudState by dangerZoneCoordinator.hudState.collectAsState()

    androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize()) {
        MainUI(
            diagnostics = diagnostics,
            settingsManager = settingsManager,
            authManager = authManager,
            mapDepsState = mapDepsState,
            onRequestMapDeps = onRequestMapDeps,
            networkService = networkService,
            fuelForecastRepository = fuelForecastRepository,
            inAppUpdateHelper = inAppUpdateHelper,
            onStartUpdate = { info -> inAppUpdateHelper.startUpdate(info, updateResultLauncher) },
            pendingNavDestinationFlow = pendingNavDestination,
            pendingRememberParkedFlow = pendingRememberParked,
            pendingOpenRadarMapFlow = pendingOpenRadarMap,
            pendingOpenNetworkInfoFlow = pendingOpenNetworkInfo,
            isPlaystoreDistribution = isPlaystoreDistribution,
            hasLocationPermission = hasLocationPermission,
            onRequestLocationPermission = {
                locationPermissionLauncher.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
            }
        )
        if (hudState.active) {
            fr.geoking.gaston.ui.aac.DangerZoneHudBanner(
                speedLimitKmH = hudState.speedLimitKmH,
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.TopCenter)
                    .zIndex(10f)
            )
        }
        // Floating update bubble: over every phone screen, does not fill the Box
        // so touches outside the card still reach the map / controls underneath.
        if (updateBubbleState !is UpdateBubbleState.Hidden) {
            UpdateDownloadBubble(
                state = updateBubbleState,
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.BottomCenter)
                    .zIndex(20f),
            )
        }
    }
}

@Composable
fun MainUI(
    diagnostics: DiagnosticStore,
    settingsManager: SettingsManager,
    authManager: GoogleAuthManager?,
    mapDepsState: kotlinx.coroutines.flow.StateFlow<MapDeps?>,
    onRequestMapDeps: () -> Unit,
    networkService: NetworkService,
    fuelForecastRepository: FuelForecastRepository? = null,
    inAppUpdateHelper: InAppUpdateHelper? = null,
    onStartUpdate: (AppUpdateInfo) -> Unit = {},
    pendingNavDestinationFlow: kotlinx.coroutines.flow.MutableStateFlow<NavDestination?>? = null,
    pendingRememberParkedFlow: kotlinx.coroutines.flow.MutableStateFlow<RememberParkedRequest?>? = null,
    pendingOpenRadarMapFlow: kotlinx.coroutines.flow.MutableStateFlow<OpenRadarMapRequest?>? = null,
    pendingOpenNetworkInfoFlow: kotlinx.coroutines.flow.MutableStateFlow<Boolean>? = null,
    isPlaystoreDistribution: Boolean = false,
    hasLocationPermission: Boolean = false,
    onRequestLocationPermission: () -> Unit = {}
) {
    val pendingNavFlow = pendingNavDestinationFlow ?: remember { MutableStateFlow<NavDestination?>(null) }
    val pendingRememberFlow = pendingRememberParkedFlow ?: remember { MutableStateFlow<RememberParkedRequest?>(null) }
    val pendingOpenRadarFlow = pendingOpenRadarMapFlow ?: remember { MutableStateFlow<OpenRadarMapRequest?>(null) }
    val pendingOpenNetworkFlow = pendingOpenNetworkInfoFlow ?: remember { MutableStateFlow(false) }
    val mapDeps by mapDepsState.collectAsState()
    val errorLog by diagnostics.errorLog.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    /** Both flavors: dashboard home; map opens from there or from deep link. */
    var showMap by remember { mutableStateOf(false) }
    var showNetworkDiagnostics by remember { mutableStateOf(false) }
    var showAutoDebug by remember { mutableStateOf(false) }
    var showEmergency by remember { mutableStateOf(false) }
    var showAccident by remember { mutableStateOf(false) }
    var showMaintenance by remember { mutableStateOf(false) }
    var showParkedCar by remember { mutableStateOf(false) }
    var parkedRememberRequest by remember { mutableStateOf<RememberParkedRequest?>(null) }
    var showPlaystoreSettings by remember { mutableStateOf(false) }
    var playstoreSettingsInitialStack by remember { mutableStateOf<List<SettingsScreenPage>?>(null) }
    var showFavorites by remember { mutableStateOf(false) }
    var showRoutePlanning by remember { mutableStateOf(false) }
    var showDirectionsMap by remember { mutableStateOf(false) }
    var showFuelForecast by remember { mutableStateOf(false) }
    var pendingMapPoi by remember { mutableStateOf<Poi?>(null) }
    var pendingMapZoom by remember { mutableStateOf<Float?>(null) }
    var pendingMapLocation by remember { mutableStateOf<com.google.android.gms.maps.model.LatLng?>(null) }
    /** Bumped when a deep link must remount the map (e.g. radar notif → center). */
    var mapRemountKey by remember { mutableStateOf(0) }
    var dashboardSelectedLocation by remember { mutableStateOf<fr.geoking.gaston.api.geocoding.GeocodedPlace?>(null) }
    // Survives leave/return: dashboard is disposed when another top-level screen shows.
    val dashboardListState = rememberLazyListState()

    LaunchedEffect(dashboardSelectedLocation) {
        pendingMapLocation = dashboardSelectedLocation?.let {
            com.google.android.gms.maps.model.LatLng(it.latitude, it.longitude)
        }
    }

    var routeForDirections by remember { mutableStateOf<RouteResult?>(null) }
    var stationsForDirections by remember { mutableStateOf<List<Poi>>(emptyList()) }
    var initialNavDestination by remember { mutableStateOf<NavDestination?>(null) }
    var initialNavOrigin by remember { mutableStateOf<NavDestination?>(null) }
    var settingsInitialStack by remember { mutableStateOf<List<SettingsScreenPage>?>(null) }

    val context = LocalContext.current

    LaunchedEffect(Unit) {
        pendingNavFlow.collect { nav ->
            if (nav != null) {
                initialNavDestination = nav
                showRoutePlanning = true
                showMap = true
                pendingNavFlow.value = null
            }
        }
    }

    LaunchedEffect(Unit) {
        pendingRememberFlow.collect { request ->
            if (request != null) {
                parkedRememberRequest = request
                showParkedCar = true
                pendingRememberFlow.value = null
            }
        }
    }

    LaunchedEffect(Unit) {
        pendingOpenRadarFlow.collect { request ->
            if (request != null) {
                settingsManager.setOtherMode("speed_camera")
                val lat = request.latitude
                val lon = request.longitude
                if (lat != null && lon != null) {
                    pendingMapLocation = com.google.android.gms.maps.model.LatLng(lat, lon)
                }
                pendingMapZoom = 12.5f
                mapRemountKey++
                // Clear overlays that take precedence over showMap in the when{} below.
                showNetworkDiagnostics = false
                showAutoDebug = false
                showEmergency = false
                showAccident = false
                showMaintenance = false
                showParkedCar = false
                showSettings = false
                showPlaystoreSettings = false
                showFavorites = false
                showRoutePlanning = false
                showFuelForecast = false
                showMap = true
                pendingOpenRadarFlow.value = null
            }
        }
    }

    LaunchedEffect(Unit) {
        pendingOpenNetworkFlow.collect { open ->
            if (open) {
                showNetworkDiagnostics = true
                pendingOpenNetworkFlow.value = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val intent = (context as? Activity)?.intent
        if (intent?.data?.scheme == "gaston" && intent.data?.host == "map") {
            val path = intent.data?.path
            val currentSettings = settingsManager.settings.value
            if (path == "/gas_stations") {
                if (currentSettings.useVehicleFilter && (currentSettings.vehicleEnergy == "gas" || currentSettings.vehicleEnergy == "hybrid")) {
                    // Already configured for car, just show map
                } else if (currentSettings.vehicleBrand.isNotEmpty() && (currentSettings.vehicleEnergy == "gas" || currentSettings.vehicleEnergy == "hybrid")) {
                    settingsManager.setUseVehicleFilter(true)
                } else {
                    settingsManager.setPoiProviderTypes(setOf(PoiProviderType.Routex))
                    settingsManager.setUseVehicleFilter(false)
                }
            } else if (path == "/electric_stations") {
                if (currentSettings.useVehicleFilter && (currentSettings.vehicleEnergy == "electric" || currentSettings.vehicleEnergy == "hybrid")) {
                    // Already configured
                } else if (currentSettings.vehicleBrand.isNotEmpty() && (currentSettings.vehicleEnergy == "electric" || currentSettings.vehicleEnergy == "hybrid")) {
                    settingsManager.setUseVehicleFilter(true)
                } else {
                    settingsManager.setPoiProviderTypes(setOf(PoiProviderType.DataGouvElec))
                    settingsManager.setUseVehicleFilter(false)
                }
            } else if (path == "/libremap") {
                settingsManager.setPhoneMapEngine(MapEngine.MapLibre)
            }
            showMap = true
        }
    }
    val settings by settingsManager.settings.collectAsState()

    // Dashboard POI widgets + map need mapModule (PoiProvider, traffic, …). Load for every flavor.
    LaunchedEffect(Unit) {
        onRequestMapDeps()
    }
    val paletteIndex by AnimationPalettes.index.collectAsState()
    val palette = remember(paletteIndex) { AnimationPalettes.paletteFor(paletteIndex) }
    val fallbackUpdateFlow = remember { MutableStateFlow<AppUpdateInfo?>(null) }
    val fallbackAutoStartFlow = remember { MutableStateFlow(false) }
    val updateAvailable by (inAppUpdateHelper?.updateAvailable ?: fallbackUpdateFlow).collectAsState(initial = null)
    val autoStartUpdate by (inAppUpdateHelper?.autoStartUpdate ?: fallbackAutoStartFlow)
        .collectAsState(initial = false)

    GastonTheme(themeMode = settings.uiThemeMode) {
        // Notification tap auto-starts; skip the confirm dialog in that path.
        if (updateAvailable != null && !autoStartUpdate) {
            UpdateAvailableDialog(
                onCancel = { inAppUpdateHelper?.dismissUpdate() },
                onUpdate = { updateAvailable?.let { onStartUpdate(it) } }
            )
        }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                    showNetworkDiagnostics -> {
                        BackHandler { showNetworkDiagnostics = false }
                        PhoneNetworkLocationScreen(
                            networkService = networkService,
                            onBack = { showNetworkDiagnostics = false }
                        )
                    }
                    showAutoDebug || settings.testAaMapSurfaceEnabled -> {
                        BackHandler {
                            showAutoDebug = false
                            if (settings.testAaMapSurfaceEnabled) {
                                settingsManager.setTestAaMapSurfaceEnabled(false)
                            }
                        }
                        AutoDebugScreen(
                            settingsManager = settingsManager,
                            onBack = {
                                showAutoDebug = false
                                if (settings.testAaMapSurfaceEnabled) {
                                    settingsManager.setTestAaMapSurfaceEnabled(false)
                                }
                            }
                        )
                    }
                showEmergency -> {
                    BackHandler { showEmergency = false }
                    EmergencyScreen(
                        networkService = networkService,
                        onBack = { showEmergency = false }
                    )
                }
                showAccident -> {
                    BackHandler { showAccident = false }
                    AccidentFeatureScreen(
                        onBack = { showAccident = false },
                        onOpenEmergency = {
                            showAccident = false
                            showEmergency = true
                        },
                    )
                }
                showMaintenance -> {
                    BackHandler { showMaintenance = false }
                    MaintenanceFeatureScreen(
                        onBack = { showMaintenance = false },
                    )
                }
                showParkedCar -> {
                    BackHandler {
                        showParkedCar = false
                        parkedRememberRequest = null
                    }
                    ParkedCarFeatureScreen(
                        settingsManager = settingsManager,
                        onBack = {
                            showParkedCar = false
                            parkedRememberRequest = null
                        },
                        initialVehicleId = parkedRememberRequest?.vehicleId,
                        candidateLatitude = parkedRememberRequest?.latitude,
                        candidateLongitude = parkedRememberRequest?.longitude,
                    )
                }
                isPlaystoreDistribution && showPlaystoreSettings -> {
                    BackHandler { showPlaystoreSettings = false }
                    SettingsScreen(
                        settingsManager = settingsManager,
                        authManager = authManager,
                        errorLog = errorLog,
                        onDismiss = { showPlaystoreSettings = false },
                        initialScreenStack = playstoreSettingsInitialStack,
                        onInitialRouteConsumed = { playstoreSettingsInitialStack = null },
                        onClearErrorLog = { diagnostics.clearErrors() },
                        onOpenAutoDebug = { showAutoDebug = true },
                        onOpenMaintenanceLog = {
                            showPlaystoreSettings = false
                            showMaintenance = true
                        },
                    )
                }
                isPlaystoreDistribution && showFuelForecast -> {
                    BackHandler { showFuelForecast = false }
                    FuelForecastScreen(
                        repository = fuelForecastRepository!!,
                        onBack = { showFuelForecast = false },
                        showAds = isPlaystoreDistribution
                    )
                }
                isPlaystoreDistribution && showDirectionsMap && mapDeps != null -> {
                    BackHandler { showDirectionsMap = false }
                    DirectionsMapScreen(
                        route = routeForDirections,
                        pois = stationsForDirections,
                        settingsManager = settingsManager,
                        onBack = { showDirectionsMap = false }
                    )
                }
                isPlaystoreDistribution && showFavorites && mapDeps != null -> {
                    FavoritesScreen(
                        favoritesRepo = mapDeps!!.favoritesRepo,
                        settingsManager = settingsManager,
                        onBack = { showFavorites = false },
                        onSelectPoi = { poi ->
                            dashboardSelectedLocation = fr.geoking.gaston.api.geocoding.GeocodedPlace(poi.name, poi.latitude, poi.longitude)
                            showFavorites = false
                        },
                        onNavigateToPoi = { poi ->
                            pendingMapPoi = poi
                            showMap = true
                            showFavorites = false
                        },
                        onSelectLocation = { loc ->
                            dashboardSelectedLocation = loc
                            showFavorites = false
                        },
                        onNavigateToLocation = { loc ->
                            initialNavDestination = NavDestination(address = loc.label, latitude = loc.latitude, longitude = loc.longitude)
                            showRoutePlanning = true
                            showMap = true
                            showFavorites = false
                        }
                    )
                }
                isPlaystoreDistribution && showMap && showRoutePlanning && mapDeps != null -> {
                    RoutePlanningScreen(
                        routePlanner = mapDeps!!.routePlanner,
                        routingClient = mapDeps!!.routingClient,
                        tollEstimateService = mapDeps!!.tollEstimateService,
                        tollRouteComparer = mapDeps!!.tollRouteComparer,
                        osrmRoutingClient = mapDeps!!.osrmRoutingClient,
                        trafficProviderFactory = mapDeps!!.trafficProviderFactory,
                        poiProvider = mapDeps!!.poiProvider,
                        geocodingClient = mapDeps!!.geocodingClient,
                        settingsManager = settingsManager,
                        initialOrigin = initialNavOrigin,
                        onBack = {
                            showMap = false
                            showRoutePlanning = false
                            initialNavDestination = null
                            initialNavOrigin = null
                            pendingMapPoi = null
                            pendingMapLocation = null
                        },
                        onShowOnMap = { route, pois ->
                            routeForDirections = route
                            stationsForDirections = pois
                            showDirectionsMap = true
                        },
                        onSearchAtLocation = { lat, lon ->
                            pendingMapLocation = com.google.android.gms.maps.model.LatLng(lat, lon)
                            showRoutePlanning = false
                            showMap = true
                        },
                        initialDestination = initialNavDestination,
                        showAds = isPlaystoreDistribution
                    )
                }
                isPlaystoreDistribution && showMap && mapDeps == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                isPlaystoreDistribution && showMap && mapDeps != null -> {
                    BackHandler {
                        showMap = false
                        pendingMapPoi = null
                        pendingMapZoom = null
                        pendingMapLocation = null
                    }
                    key(mapRemountKey) {
                        MapFactory(
                            poiProvider = mapDeps!!.poiProvider,
                            availabilityProviderFactory = mapDeps!!.availabilityProviderFactory,
                            trafficProviderFactory = mapDeps!!.trafficProviderFactory,
                            settingsManager = settingsManager,
                            authManager = authManager,
                            diagnostics = diagnostics,
                            palette = palette,
                            onBack = {
                                showMap = false
                                pendingMapPoi = null
                                pendingMapZoom = null
                                pendingMapLocation = null
                            },
                            onPlanRoute = { showRoutePlanning = true },
                            geocodingClient = mapDeps!!.geocodingClient,
                            communityRepo = mapDeps!!.communityRepo,
                            favoritesRepo = mapDeps!!.favoritesRepo,
                            initialSelectedPoi = pendingMapPoi,
                            initialCenter = pendingMapLocation,
                            initialZoom = pendingMapZoom,
                            showAds = isPlaystoreDistribution
                        )
                    }
                }
                isPlaystoreDistribution && !showMap -> {
                    PhoneDashboardScreen(
                        settingsManager = settingsManager,
                        poiProvider = mapDeps?.poiProvider,
                        favoritesRepo = mapDeps?.favoritesRepo,
                        hasLocationPermission = hasLocationPermission,
                        mapDepsReady = mapDeps != null,
                        fuelForecastRepository = fuelForecastRepository,
                        geocodingClient = mapDeps?.geocodingClient,
                        showAds = true,
                        listState = dashboardListState,
                        onOpenMap = { poi, zoom ->
                            pendingMapPoi = poi
                            pendingMapZoom = zoom
                            showMap = true
                        },
                        onOpenRoutes = { destination, origin ->
                            initialNavDestination = destination
                            initialNavOrigin = origin
                            showRoutePlanning = true
                            showMap = true
                        },
                        onOpenFavorites = {
                            showFavorites = true
                        },
                        onOpenNetworkDiagnostics = { showNetworkDiagnostics = true },
                        onOpenAutoDebug = { showAutoDebug = true },
                        onOpenFuelForecast = { showFuelForecast = true },
                        onOpenEmergency = { showEmergency = true },
                        onOpenAccident = { showAccident = true },
                        onOpenMaintenance = { showMaintenance = true },
                        onOpenParkedCar = { showParkedCar = true },
                        onOpenSettings = { stack ->
                            playstoreSettingsInitialStack = stack
                            showPlaystoreSettings = true
                        },
                        onRequestLocationPermission = onRequestLocationPermission,
                        selectedSearchLocation = dashboardSelectedLocation,
                        onLocationSelected = { dashboardSelectedLocation = it }
                    )
                }
                showSettings && !isPlaystoreDistribution -> {
                    SettingsScreen(
                        settingsManager = settingsManager,
                        authManager = authManager,
                        errorLog = errorLog,
                        onDismiss = { showSettings = false },
                        initialScreenStack = settingsInitialStack,
                        onInitialRouteConsumed = { settingsInitialStack = null },
                        onClearErrorLog = { diagnostics.clearErrors() },
                        onOpenAutoDebug = { showAutoDebug = true },
                        onOpenMaintenanceLog = {
                            showSettings = false
                            showMaintenance = true
                        },
                    )
                }
                showDirectionsMap && mapDeps != null -> {
                    BackHandler { showDirectionsMap = false }
                    DirectionsMapScreen(
                        route = routeForDirections,
                        pois = stationsForDirections,
                        settingsManager = settingsManager,
                        onBack = { showDirectionsMap = false }
                    )
                }
                showFavorites && mapDeps != null -> {
                    FavoritesScreen(
                        favoritesRepo = mapDeps!!.favoritesRepo,
                        settingsManager = settingsManager,
                        onBack = { showFavorites = false },
                        onSelectPoi = { poi ->
                            dashboardSelectedLocation = fr.geoking.gaston.api.geocoding.GeocodedPlace(poi.name, poi.latitude, poi.longitude)
                            showFavorites = false
                        },
                        onNavigateToPoi = { poi ->
                            pendingMapPoi = poi
                            showMap = true
                            showFavorites = false
                        },
                        onSelectLocation = { loc ->
                            dashboardSelectedLocation = loc
                            showFavorites = false
                        },
                        onNavigateToLocation = { loc ->
                            initialNavDestination = NavDestination(address = loc.label, latitude = loc.latitude, longitude = loc.longitude)
                            showRoutePlanning = true
                            showMap = true
                            showFavorites = false
                        }
                    )
                }
                showMap && showRoutePlanning && mapDeps != null -> {
                    RoutePlanningScreen(
                        routePlanner = mapDeps!!.routePlanner,
                        routingClient = mapDeps!!.routingClient,
                        tollEstimateService = mapDeps!!.tollEstimateService,
                        tollRouteComparer = mapDeps!!.tollRouteComparer,
                        osrmRoutingClient = mapDeps!!.osrmRoutingClient,
                        trafficProviderFactory = mapDeps!!.trafficProviderFactory,
                        poiProvider = mapDeps!!.poiProvider,
                        geocodingClient = mapDeps!!.geocodingClient,
                        settingsManager = settingsManager,
                        initialOrigin = initialNavOrigin,
                        onBack = {
                            showMap = false
                            showRoutePlanning = false
                            initialNavDestination = null
                            initialNavOrigin = null
                            pendingMapPoi = null
                            pendingMapLocation = null
                        },
                        onShowOnMap = { route, pois ->
                            routeForDirections = route
                            stationsForDirections = pois
                            showDirectionsMap = true
                        },
                        onSearchAtLocation = { lat, lon ->
                            pendingMapLocation = com.google.android.gms.maps.model.LatLng(lat, lon)
                            showRoutePlanning = false
                            showMap = true
                        },
                        initialDestination = initialNavDestination,
                        showAds = isPlaystoreDistribution
                    )
                }
                showMap -> {
                    BackHandler {
                        showMap = false
                        pendingMapPoi = null
                        pendingMapZoom = null
                        pendingMapLocation = null
                    }
                    if (mapDeps != null) {
                        key(mapRemountKey) {
                            MapFactory(
                                poiProvider = mapDeps!!.poiProvider,
                                availabilityProviderFactory = mapDeps!!.availabilityProviderFactory,
                                trafficProviderFactory = mapDeps!!.trafficProviderFactory,
                                settingsManager = settingsManager,
                                authManager = authManager,
                                diagnostics = diagnostics,
                                palette = palette,
                                onBack = {
                                    showMap = false
                                    pendingMapPoi = null
                                    pendingMapZoom = null
                                    pendingMapLocation = null
                                },
                                onPlanRoute = { showRoutePlanning = true },
                                geocodingClient = mapDeps!!.geocodingClient,
                                communityRepo = mapDeps!!.communityRepo,
                                favoritesRepo = mapDeps!!.favoritesRepo,
                                initialSelectedPoi = pendingMapPoi,
                                initialCenter = pendingMapLocation,
                                initialZoom = pendingMapZoom,
                                showAds = isPlaystoreDistribution
                            )
                        }
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
                !isPlaystoreDistribution && showFuelForecast && fuelForecastRepository != null -> {
                    BackHandler { showFuelForecast = false }
                    FuelForecastScreen(
                        repository = fuelForecastRepository,
                        onBack = { showFuelForecast = false },
                        showAds = isPlaystoreDistribution
                    )
                }
                else -> {
                    PhoneDashboardScreen(
                            settingsManager = settingsManager,
                            poiProvider = mapDeps?.poiProvider,
                            favoritesRepo = mapDeps?.favoritesRepo,
                            hasLocationPermission = hasLocationPermission,
                            mapDepsReady = mapDeps != null,
                            fuelForecastRepository = fuelForecastRepository,
                            geocodingClient = mapDeps?.geocodingClient,
                            showAds = isPlaystoreDistribution,
                            listState = dashboardListState,
                            onOpenMap = { poi, zoom ->
                                pendingMapPoi = poi
                                pendingMapZoom = zoom
                                showMap = true
                            },
                        onOpenRoutes = { destination, origin ->
                                initialNavDestination = destination
                            initialNavOrigin = origin
                                showRoutePlanning = true
                                showMap = true
                            },
                            onOpenFavorites = {
                                showFavorites = true
                            },
                            onOpenNetworkDiagnostics = { showNetworkDiagnostics = true },
                            onOpenAutoDebug = { showAutoDebug = true },
                            onOpenFuelForecast = { showFuelForecast = true },
                            onOpenEmergency = { showEmergency = true },
                            onOpenAccident = { showAccident = true },
                            onOpenMaintenance = { showMaintenance = true },
                            onOpenParkedCar = { showParkedCar = true },
                            onOpenSettings = { stack ->
                                settingsInitialStack = stack
                                showSettings = true
                            },
                            onRequestLocationPermission = onRequestLocationPermission,
                            selectedSearchLocation = dashboardSelectedLocation,
                            onLocationSelected = { dashboardSelectedLocation = it }
                        )
                    }
                }

                if (settings.debugBarEnabled || settings.debugLoggingEnabled) {
                    // Sit below the layers FAB (TopEnd ~16+48dp), clear of the bottom
                    // compass / locate / zoom stack — previous 1/3-from-bottom bias overlapped compass.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 72.dp, end = 8.dp)
                            .zIndex(10f),
                        contentAlignment = Alignment.TopEnd
                    ) {
                        GastonDebugLogOverlay()
                    }
                }

                if (settings.networkFloatingBarEnabled) {
                    val networkStatus by networkService.status.collectAsState()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 80.dp, end = 16.dp),
                        contentAlignment = Alignment.TopEnd
                    ) {
                        NetworkStatusIcon(
                            status = networkStatus,
                            onClick = { showNetworkDiagnostics = true }
                        )
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun StartupErrorContent(error: Throwable) {
    val message = error.message ?: error.toString()
    val fullDetail = buildStartupErrorDetail(error)
    GastonTheme(themeMode = ThemeMode.System) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().padding(24.dp)) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        stringResource(R.string.startup_error),
                        color = Color(0xFFF87171),
                        fontSize = 20.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        message,
                        color = Color(0xFFE2E8F0),
                        fontSize = 14.sp
                    )
                    if (fullDetail.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            fullDetail,
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

private fun buildStartupErrorDetail(error: Throwable): String {
    val sb = StringBuilder()
    var t: Throwable? = error
    var depth = 0
    while (t != null && depth < 10) {
        if (depth > 0) sb.append("\n\nCaused by: ")
        sb.append(t.javaClass.name).append(": ").append(t.message ?: "(no message)")
        val stack = t.stackTrace
        val limit = (stack.size).coerceAtMost(20)
        for (i in 0 until limit) {
            sb.append("\n    at ").append(stack[i].toString())
        }
        if (stack.size > limit) sb.append("\n    ... ${stack.size - limit} more")
        t = t.cause
        depth++
    }
    return sb.toString()
}

