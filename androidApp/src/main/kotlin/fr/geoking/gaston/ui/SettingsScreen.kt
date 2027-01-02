package fr.geoking.gaston.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.annotation.StringRes
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.BulkFileDownloadPolicy
import fr.geoking.gaston.CarMapMode
import fr.geoking.gaston.DEFAULT_EV_RANGE_KM
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.FeatureFlagOverridesStore
import fr.geoking.gaston.FuelCard
import fr.geoking.gaston.MapEngine
import fr.geoking.gaston.MapTheme
import fr.geoking.gaston.PoiProviderSelectionMode
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.R
import fr.geoking.gaston.ThemeMode
import fr.geoking.gaston.activeVehicle
import fr.geoking.gaston.addEmptyVehicle
import fr.geoking.gaston.newUserVehicleId
import fr.geoking.gaston.removeVehicle
import fr.geoking.gaston.selectActiveVehicle
import fr.geoking.gaston.upsertVehicle
import fr.geoking.gaston.feature.auth.GoogleAuthManager
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.poi.isBulkFileDownload
import fr.geoking.gaston.poi.isUserSelectablePoiDataSource
import fr.geoking.gaston.CacheManager
import fr.geoking.gaston.premium.BillingManager
import fr.geoking.gaston.premium.PremiumSubscriptionNotice
import fr.geoking.gaston.radar.RadarDebugReport
import fr.geoking.gaston.radar.RadarDebugReportFormatter
import fr.geoking.gaston.update.InAppUpdateHelper
import fr.geoking.tools.inappupdate.CheckFeedback
import org.koin.compose.koinInject
import java.text.DateFormat
import fr.geoking.gaston.BuildConfig
import fr.geoking.gaston.UsedApisList
import fr.geoking.gaston.poi.FuelPriceRegistry
import fr.geoking.gaston.shared.diagnostics.DetailedError
import fr.geoking.gaston.shared.diagnostics.ErrorSeverity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll
import fr.geoking.gaston.ui.components.DisclaimerDialog
import fr.geoking.gaston.ui.components.FuelFilterChip
import fr.geoking.gaston.ui.map.maplibre.MapLibreView
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.camera.CameraPosition
import fr.geoking.gaston.ui.components.PowerFilterChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import fr.geoking.gaston.auto.map.mapsforge.MapsforgeMapManager
import fr.geoking.gaston.auto.map.mapsforge.MapsforgePresetServers
import fr.geoking.gaston.auto.map.pmtiles.PmtilesMapManager
import fr.geoking.gaston.auto.map.pmtiles.PmtilesPresetServers

enum class SettingsScreenPage {
    Main,
    TollData,
    ErrorLog,
    VehicleConfig,
    MapConfig,
    Sources,
    Theme,
    About,
    Developer,
    FeatureFlags,
    RadarDebug,
}

@Composable
private fun CarMapMode.displayLabel(): String = when (this) {
    CarMapMode.Native -> stringResource(R.string.map_mode_google)
    CarMapMode.Raster -> stringResource(R.string.map_mode_custom)
    CarMapMode.MapLibreMapSnapshotter -> stringResource(R.string.map_mode_maplibre_snapshotter)
    CarMapMode.Mapbox -> stringResource(R.string.map_mode_mapbox)
    CarMapMode.MapLibreVirtualDisplay -> stringResource(R.string.map_mode_maplibre_virtualdisplay)
    CarMapMode.MapLibreEglDirect -> stringResource(R.string.map_mode_maplibre_egl_direct)
    CarMapMode.Mapsforge -> stringResource(R.string.map_mode_mapsforge)
}

@Composable
private fun CarMapMode.displayDescription(): String = when (this) {
    CarMapMode.Native -> stringResource(R.string.map_mode_google_desc)
    CarMapMode.Raster -> stringResource(R.string.map_mode_custom_desc)
    CarMapMode.MapLibreMapSnapshotter -> stringResource(R.string.map_mode_maplibre_snapshotter_desc)
    CarMapMode.Mapbox -> stringResource(R.string.map_mode_mapbox_desc)
    CarMapMode.MapLibreVirtualDisplay -> stringResource(R.string.map_mode_maplibre_virtualdisplay_desc)
    CarMapMode.MapLibreEglDirect -> stringResource(R.string.map_mode_maplibre_egl_direct_desc)
    CarMapMode.Mapsforge -> stringResource(R.string.map_mode_mapsforge_desc)
}

@Composable
private fun MapEngine.displayLabel(): String = when (this) {
    MapEngine.Google -> stringResource(R.string.map_engine_google)
    MapEngine.MapLibre -> stringResource(R.string.map_engine_maplibre)
    MapEngine.Raster -> stringResource(R.string.map_engine_raster)
    MapEngine.Mapsforge -> stringResource(R.string.map_engine_mapsforge)
}

@Composable
private fun MapTheme.displayLabel(): String = when (this) {
    MapTheme.Dark -> stringResource(R.string.map_theme_dark_matter)
    MapTheme.Voyager -> stringResource(R.string.map_theme_voyager)
    MapTheme.Standard -> stringResource(R.string.map_theme_osm)
    MapTheme.Positron -> stringResource(R.string.map_theme_positron)
    MapTheme.Fiord -> stringResource(R.string.map_theme_fiord)
    MapTheme.OsmFr -> stringResource(R.string.map_theme_osm_fr)
    MapTheme.Hot -> stringResource(R.string.map_theme_hot)
    MapTheme.Bright -> stringResource(R.string.map_theme_bright)
    MapTheme.Liberty -> stringResource(R.string.map_theme_liberty)
}

@Composable
private fun MapTheme.displayDescription(): String = when (this) {
    MapTheme.Dark -> stringResource(R.string.map_theme_dark_matter_desc)
    MapTheme.Voyager -> stringResource(R.string.map_theme_voyager_desc)
    MapTheme.Standard -> stringResource(R.string.map_theme_osm_desc)
    MapTheme.Positron -> stringResource(R.string.map_theme_positron_desc)
    MapTheme.Fiord -> stringResource(R.string.map_theme_fiord_desc)
    MapTheme.OsmFr -> stringResource(R.string.map_theme_osm_fr_desc)
    MapTheme.Hot -> stringResource(R.string.map_theme_hot_desc)
    MapTheme.Bright -> stringResource(R.string.map_theme_bright_desc)
    MapTheme.Liberty -> stringResource(R.string.map_theme_liberty_desc)
}

@Composable
private fun ThemeMode.displayLabel(): String = when (this) {
    ThemeMode.System -> stringResource(R.string.theme_mode_system)
    ThemeMode.Light -> stringResource(R.string.theme_mode_light)
    ThemeMode.Dark -> stringResource(R.string.theme_mode_dark)
}

@Composable
private fun FuelCard.displayLabel(): String = when (this) {
    FuelCard.None -> stringResource(R.string.fuel_card_none)
    FuelCard.Routex -> stringResource(R.string.fuel_card_routex)
}

@StringRes
private fun poiProviderLabelRes(type: PoiProviderType): Int = when (type) {
    PoiProviderType.DataGouvElec -> R.string.provider_datagouv_elec
    PoiProviderType.QualiCharge -> R.string.provider_qualicharge
    PoiProviderType.Gireve -> R.string.provider_gireve
    PoiProviderType.IrveFrCloudflareTiles -> R.string.provider_irve_fr_cloudflare
    PoiProviderType.Atlante -> R.string.provider_atlante
    PoiProviderType.Freshmile -> R.string.provider_freshmile
    PoiProviderType.Chargy -> R.string.provider_chargy
    PoiProviderType.CharGyUk -> R.string.provider_chargy_uk
    PoiProviderType.OpenChargeMap -> R.string.provider_openchargemap
    PoiProviderType.Fastned -> R.string.provider_fastned
    PoiProviderType.Dkv -> R.string.provider_dkv
    PoiProviderType.EcoMovement -> R.string.provider_ecomovement
    PoiProviderType.Overpass -> R.string.provider_overpass
    PoiProviderType.Routex -> R.string.provider_routex
    PoiProviderType.Etalab -> R.string.provider_etalab
    PoiProviderType.GasApi -> R.string.provider_gasapi
    PoiProviderType.CloudflareFuelFr -> R.string.provider_cloudflare_fuel_fr
    PoiProviderType.DataGouvPrixQuotidien -> R.string.provider_datagouv
    PoiProviderType.UkCma -> R.string.provider_uk_cma
    PoiProviderType.ItalyMimit -> R.string.provider_italy_mimit
    PoiProviderType.SloveniaGorivaSi -> R.string.provider_slovenia_goriva
    PoiProviderType.NorwayDrivstoffAppen -> R.string.provider_norway_drivstoff
    PoiProviderType.SwedenDrivstoffAppen -> R.string.provider_sweden_drivstoff
    PoiProviderType.PortugalDgeg -> R.string.provider_portugal_dgeg
    PoiProviderType.NetherlandsAnwb -> R.string.provider_netherlands_anwb
    PoiProviderType.DenmarkFuelpricesDk -> R.string.provider_denmark_fuelprices
    PoiProviderType.Fuelo -> R.string.provider_fuelo
    PoiProviderType.AustraliaNswFuelCheck -> R.string.provider_australia_nsw
    PoiProviderType.AustraliaFuelWatch -> R.string.provider_australia_fuelwatch
    PoiProviderType.AustraliaPetrolSpy -> R.string.provider_australia_petrolspy
    PoiProviderType.SwitzerlandComparis -> R.string.provider_switzerland_comparis
    PoiProviderType.CroatiaMzoe -> R.string.provider_croatia_mzoe
    PoiProviderType.FinlandPolttoaine -> R.string.provider_finland_polttoaine
    PoiProviderType.GreeceFuelGr -> R.string.provider_greece_fuelgr
    PoiProviderType.IrelandPickAPump -> R.string.provider_ireland_pickapump
    PoiProviderType.MoldovaAnre -> R.string.provider_moldova_anre
    PoiProviderType.RomaniaPeco -> R.string.provider_romania_peco
    PoiProviderType.SerbiaNis -> R.string.provider_serbia_nis
    PoiProviderType.MexicoCre -> R.string.provider_mexico_cre
    PoiProviderType.ArgentinaEnergia -> R.string.provider_argentina_energia
    PoiProviderType.OpenVanCamp -> R.string.provider_openvan_camp
    PoiProviderType.SpainMinetur -> R.string.provider_spain_minetur
    PoiProviderType.GermanyTankerkoenig -> R.string.provider_germany_tankerkoenig
    PoiProviderType.AustriaEControl -> R.string.provider_austria_econtrol
    PoiProviderType.BelgiumOfficial -> R.string.provider_belgium_official
    PoiProviderType.UsaEia -> R.string.provider_usa_eia
    PoiProviderType.FranceRadars -> R.string.provider_france_radars
    PoiProviderType.LufopOpenSpeedCam -> R.string.provider_lufop_openspeedcam
    PoiProviderType.LuxembourgRadars -> R.string.provider_luxembourg_radars
    PoiProviderType.OpenMeteoWeather -> R.string.provider_open_meteo
    PoiProviderType.TipiBisonFute -> R.string.provider_tipi_bison_fute
    PoiProviderType.TomTomTraffic -> R.string.provider_tomtom_traffic
    PoiProviderType.CitaTraffic -> R.string.provider_cita_traffic
    else -> R.string.provider_overpass
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SettingsScreen(
    settingsManager: SettingsManager,
    authManager: GoogleAuthManager?,
    errorLog: List<DetailedError>,
    onDismiss: () -> Unit,
    initialScreenStack: List<SettingsScreenPage>? = null,
    onInitialRouteConsumed: () -> Unit = {},
    onClearErrorLog: () -> Unit = {},
    onOpenAutoDebug: () -> Unit = {},
    onOpenMaintenanceLog: () -> Unit = {},
    /** Map camera when settings were opened from the phone map (radar debug viewport). */
    mapCamera: fr.geoking.gaston.ui.map.MapCameraSample? = null,
) {
    val current by settingsManager.settings.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var screenStack by remember { mutableStateOf(listOf(SettingsScreenPage.Main)) }
    val currentScreen = screenStack.last()
    var showDisclaimer by remember { mutableStateOf(false) }
    // Survives leave/return within Settings: Main is disposed when another page shows.
    val mainMenuScrollState = rememberScrollState()
    var radarDebugReport by remember { mutableStateOf<RadarDebugReport?>(null) }
    val radarDebugCopiedLabel = stringResource(R.string.dev_radar_debug_copied)
    val radarDebugCopyLabel = stringResource(R.string.action_copy)

    if (showDisclaimer) {
        DisclaimerDialog(onAccept = { showDisclaimer = false })
    }

    LaunchedEffect(initialScreenStack) {
        val stack = initialScreenStack
        if (stack != null && stack.isNotEmpty()) {
            screenStack = stack
            onInitialRouteConsumed()
        }
    }

    LaunchedEffect(currentScreen) {
        if (currentScreen != SettingsScreenPage.RadarDebug) {
            radarDebugReport = null
        }
    }

    BackHandler {
        if (screenStack.size > 1) {
            screenStack = screenStack.dropLast(1)
        } else {
            onDismiss()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (currentScreen) {
                            SettingsScreenPage.Main -> stringResource(R.string.screen_settings)
                            SettingsScreenPage.TollData -> stringResource(R.string.screen_highway_toll)
                            SettingsScreenPage.ErrorLog -> stringResource(R.string.screen_error_log)
                            SettingsScreenPage.About -> stringResource(R.string.screen_about)
                            SettingsScreenPage.VehicleConfig -> stringResource(R.string.screen_vehicle)
                            SettingsScreenPage.Sources -> stringResource(R.string.screen_sources)
                            SettingsScreenPage.Theme -> stringResource(R.string.screen_theme)
                            SettingsScreenPage.MapConfig -> stringResource(R.string.screen_map)
                            SettingsScreenPage.Developer -> stringResource(R.string.screen_developer)
                            SettingsScreenPage.FeatureFlags -> stringResource(R.string.screen_feature_flags)
                            SettingsScreenPage.RadarDebug -> stringResource(R.string.dev_radar_debug_title)
                        }
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (screenStack.size > 1) {
                                screenStack = screenStack.dropLast(1)
                            } else {
                                onDismiss()
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (currentScreen == SettingsScreenPage.RadarDebug) {
                        IconButton(
                            onClick = {
                                val report = radarDebugReport ?: return@IconButton
                                val text = RadarDebugReportFormatter.format(report)
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipEntry(ClipData.newPlainText("Debug radar", text)),
                                    )
                                    // Android 13+ shows its own clipboard confirmation — avoid a duplicate.
                                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                        snackbarHostState.showSnackbar(radarDebugCopiedLabel)
                                    }
                                }
                            },
                            enabled = radarDebugReport != null,
                            modifier = Modifier.testTag("radar_debug_copy"),
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = radarDebugCopyLabel,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (currentScreen) {
                SettingsScreenPage.Main -> MainMenu(
                    settings = current,
                    authManager = authManager,
                    scrollState = mainMenuScrollState,
                    onNavigate = { screenStack = screenStack + it }
                )
                SettingsScreenPage.VehicleConfig -> VehicleConfig(
                    settings = current,
                    onUpdate = { save(settingsManager, it) },
                    onOpenMaintenanceLog = onOpenMaintenanceLog,
                )
                SettingsScreenPage.TollData -> TollDataSection(
                    settings = current,
                    onUpdate = { save(settingsManager, it) }
                )
                SettingsScreenPage.ErrorLog -> ErrorLog(
                    errorLog = errorLog,
                    onClear = onClearErrorLog
                )
                SettingsScreenPage.About -> AboutContent(
                    settings = current,
                    onUpdate = { save(settingsManager, it) },
                    onShowDisclaimer = { showDisclaimer = true }
                )
                SettingsScreenPage.MapConfig -> MapConfig(
                    settings = current,
                    onUpdate = { save(settingsManager, it) }
                )
                SettingsScreenPage.Sources -> SourcesConfig(
                    settings = current,
                    onUpdate = { save(settingsManager, it) }
                )
                SettingsScreenPage.Theme -> ThemeConfig(
                    settings = current,
                    onUpdate = { save(settingsManager, it) }
                )
                SettingsScreenPage.Developer -> DeveloperSection(
                    settings = current,
                    errorLog = errorLog,
                    onNavigate = { screenStack = screenStack + it },
                    onUpdate = { save(settingsManager, it) },
                    onClearErrorLog = onClearErrorLog,
                    onOpenAutoDebug = onOpenAutoDebug
                )
                SettingsScreenPage.FeatureFlags -> FeatureFlagsConfig(
                    onFlagsChanged = {
                        FeatureFlagOverridesStore.persist(context)
                        // Re-coerce map backends / clear gated layers against the new flags.
                        save(settingsManager, settingsManager.settings.value)
                    },
                )
                SettingsScreenPage.RadarDebug -> fr.geoking.gaston.ui.radar.RadarDebugScreen(
                    onBack = {
                        if (screenStack.size > 1) {
                            screenStack = screenStack.dropLast(1)
                        } else {
                            onDismiss()
                        }
                    },
                    mapCamera = mapCamera,
                    onReportChanged = { radarDebugReport = it },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MapConfig(
    settings: AppSettings,
    onUpdate: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    // Recompose when developer FeatureFlag overrides change.
    val featureFlagOverrides by FeatureFlag.overrides.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        val enabledPhoneEngines = remember(featureFlagOverrides) {
            MapEngine.entries.filter { it.isEnabledByFeatureFlag() }
        }
        val selectableCarModes = remember(featureFlagOverrides) {
            CarMapMode.entries.filter { it.isSelectable }
        }
        val showMapsforgeOffline = remember(featureFlagOverrides) {
            FeatureFlag.AA_MAP_MAPSFORGE || FeatureFlag.PHONE_MAP_MAPSFORGE
        }
        val showPmtilesOffline = remember(featureFlagOverrides) {
            FeatureFlag.AA_MAP_MAPLIBRE_SNAPSHOTTER ||
                FeatureFlag.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY ||
                FeatureFlag.AA_MAP_MAPLIBRE_EGL_DIRECT
        }

        // Map Engine — hidden when FeatureFlag leaves a single production backend.
        if (enabledPhoneEngines.size > 1) {
            Column {
                Text(
                    stringResource(R.string.settings_map_engine),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    enabledPhoneEngines.forEach { engine ->
                        FilterChip(
                            selected = settings.phoneMapEngine == engine,
                            onClick = { onUpdate(settings.copy(phoneMapEngine = engine)) },
                            label = { Text(engine.displayLabel()) },
                        )
                    }
                }
            }
        }

        // Offline maps by region — only backends enabled by FeatureFlag.
        if (showMapsforgeOffline || showPmtilesOffline) {
        Column {
            Text(
                stringResource(R.string.offline_maps_by_region_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                stringResource(R.string.offline_maps_by_region_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            // Mapsforge (.map)
            if (showMapsforgeOffline) run {
                val mapManager = remember(context) { MapsforgeMapManager(context) }
                val installedMaps by mapManager.installedMaps.collectAsState()
                val downloadProgress by mapManager.downloadProgress.collectAsState()
                val scope = rememberCoroutineScope()
                var showDownloadDialog by remember { mutableStateOf(false) }
                var mapsforgeSearch by remember { mutableStateOf("") }
                val activeMap = remember(installedMaps, settings.offlineMapsforgePath) {
                    settings.offlineMapsforgePath?.let { File(it) }?.takeIf { it.exists() }
                        ?: mapManager.getActiveMapFile()
                }
                val usedBytes = remember(installedMaps) { mapManager.getUsedStorageBytes() }
                val onMapsforgeChanged: () -> Unit = {
                    val newActive = mapManager.getActiveMapFile()
                    onUpdate(settings.copy(offlineMapsforgePath = newActive?.absolutePath))
                }
                val mapsforgeRows = remember(mapsforgeSearch) {
                    if (mapsforgeSearch.isBlank()) {
                        MapsforgePresetServers.PRIORITY_REGIONS
                    } else {
                        MapsforgePresetServers.filterPresets(mapsforgeSearch)
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.mapsforge_offline_maps),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            stringResource(R.string.mapsforge_active_map) + ": " + (activeMap?.name ?: stringResource(R.string.network_none)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            stringResource(R.string.offline_maps_storage_used, fr.geoking.gaston.util.formatStorageSize(usedBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = mapsforgeSearch,
                            onValueChange = { mapsforgeSearch = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(R.string.offline_maps_search_hint)) },
                        )

                        if (mapsforgeSearch.isNotBlank() && mapsforgeRows.isEmpty()) {
                            Text(
                                stringResource(R.string.offline_maps_search_empty, mapsforgeSearch.trim()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            mapsforgeRows.forEach { preset ->
                                fr.geoking.gaston.ui.map.MapsforgePresetDownloadRow(
                                    preset = preset,
                                    progress = downloadProgress,
                                    scope = scope,
                                    mapManager = mapManager,
                                    onMapFileChanged = onMapsforgeChanged,
                                )
                            }
                        }

                        Button(
                            onClick = { showDownloadDialog = true },
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            Text(stringResource(R.string.offline_maps_other_regions))
                        }
                    }
                }

                if (showDownloadDialog) {
                    fr.geoking.gaston.ui.map.MapsforgeMapDownloadDialog(
                        mapManager = mapManager,
                        onDismiss = { showDownloadDialog = false },
                        onMapFileChanged = onMapsforgeChanged,
                        initialQuery = mapsforgeSearch,
                    )
                }
            }

            // Protomaps / PMTiles (.pmtiles) — MapLibre AA offline only
            if (showPmtilesOffline) run {
                val pmtilesManager = remember(context) {
                    PmtilesMapManager(
                        context,
                        settingsManager = null
                    )
                }
                val installedMaps by pmtilesManager.installedMaps.collectAsState()
                val downloadProgress by pmtilesManager.downloadProgress.collectAsState()
                val scope = rememberCoroutineScope()
                var showPmtilesDownloadDialog by remember { mutableStateOf(false) }
                var pmtilesSearch by remember { mutableStateOf("") }
                val activeMap = remember(installedMaps, settings.offlinePmtilesPath) {
                    settings.offlinePmtilesPath?.let { File(it) }?.takeIf { it.exists() } ?: pmtilesManager.getActiveMapFile()
                }
                val usedBytes = remember(installedMaps) { pmtilesManager.getUsedStorageBytes() }
                val onPmtilesChanged: () -> Unit = {
                    val newActive = pmtilesManager.getActiveMapFile()
                    onUpdate(settings.copy(offlinePmtilesPath = newActive?.absolutePath))
                }
                val pmtilesRows = remember(pmtilesSearch) {
                    if (pmtilesSearch.isBlank()) {
                        PmtilesPresetServers.PRIORITY_REGIONS
                    } else {
                        PmtilesPresetServers.filterPresets(pmtilesSearch)
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Cartes PMTiles hors-ligne (Protomaps)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Carte PMTiles active: " + (activeMap?.name ?: stringResource(R.string.network_none)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            stringResource(R.string.offline_maps_storage_used, fr.geoking.gaston.util.formatStorageSize(usedBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = pmtilesSearch,
                            onValueChange = { pmtilesSearch = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(R.string.offline_maps_search_hint)) },
                        )

                        if (pmtilesSearch.isNotBlank() && pmtilesRows.isEmpty()) {
                            Text(
                                stringResource(R.string.offline_maps_search_empty, pmtilesSearch.trim()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            pmtilesRows.forEach { preset ->
                                fr.geoking.gaston.ui.map.PmtilesPresetDownloadRow(
                                    preset = preset,
                                    installedMaps = installedMaps,
                                    progress = downloadProgress,
                                    scope = scope,
                                    mapManager = pmtilesManager,
                                    onMapFileChanged = onPmtilesChanged,
                                )
                            }
                        }

                        Button(
                            onClick = { showPmtilesDownloadDialog = true },
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            Text(stringResource(R.string.offline_maps_other_regions))
                        }
                    }
                }

                if (showPmtilesDownloadDialog) {
                    fr.geoking.gaston.ui.map.PmtilesMapDownloadDialog(
                        mapManager = pmtilesManager,
                        onDismiss = { showPmtilesDownloadDialog = false },
                        onMapFileChanged = onPmtilesChanged,
                        initialQuery = pmtilesSearch,
                    )
                }
            }
        }
        }

        // Android Auto map mode — hidden when FeatureFlag leaves a single production mode.
        if (selectableCarModes.size > 1) {
            Column {
                Text(
                    stringResource(R.string.settings_aa_map_mode),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                selectableCarModes.forEach { mode ->
                    val selected = settings.carMapMode == mode
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clickable {
                                if (mode.isSelectable) onUpdate(settings.copy(carMapMode = mode))
                            },
                        border = androidx.compose.foundation.BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(mode.displayLabel(), style = MaterialTheme.typography.titleSmall)
                            Text(
                                mode.displayDescription(),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        if (showMapsforgeOffline || showPmtilesOffline) {
            Column {
                Text(
                    stringResource(R.string.settings_offline_maps),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                if (showPmtilesOffline) {
                    OutlinedTextField(
                        value = settings.offlinePmtilesPath.orEmpty(),
                        onValueChange = { onUpdate(settings.copy(offlinePmtilesPath = it.ifBlank { null })) },
                        label = { Text(stringResource(R.string.settings_offline_pmtiles_path)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                if (showMapsforgeOffline) {
                    OutlinedTextField(
                        value = settings.offlineMapsforgePath.orEmpty(),
                        onValueChange = { onUpdate(settings.copy(offlineMapsforgePath = it.ifBlank { null })) },
                        label = { Text(stringResource(R.string.settings_offline_mapsforge_path)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                TextButton(
                    onClick = {
                        onUpdate(
                            settings.copy(
                                offlinePmtilesPath = if (showPmtilesOffline) null else settings.offlinePmtilesPath,
                                offlineMapsforgePath = if (showMapsforgeOffline) null else settings.offlineMapsforgePath,
                            )
                        )
                    },
                ) {
                    Text(stringResource(R.string.settings_offline_clear))
                }
            }
        }

        if (settings.phoneMapEngine == MapEngine.MapLibre || settings.phoneMapEngine == MapEngine.Mapsforge) {
            val showMapLibrePreview = settings.phoneMapEngine == MapEngine.MapLibre
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.settings_map_theme),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 4.dp)
                )

                val previewCenter = remember(settings.lastKnownLat, settings.lastKnownLon) {
                    if (settings.lastKnownLat != null && settings.lastKnownLon != null) {
                        LatLng(settings.lastKnownLat, settings.lastKnownLon)
                    } else {
                        LatLng(48.8566, 2.3522) // Paris as default
                    }
                }

                MapTheme.entries.forEach { theme ->
                    val isSelected = settings.mapTheme == theme
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdate(settings.copy(mapTheme = theme)) },
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.15f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (showMapLibrePreview) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 90.dp, height = 70.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    MapLibreView(
                                        modifier = Modifier.fillMaxSize(),
                                        styleUrl = theme.styleUrl,
                                        cameraPosition = CameraPosition.Builder()
                                            .target(previewCenter)
                                            .zoom(9.5)
                                            .build()
                                    )
                                }
                            } else {
                                // Mapsforge: colour swatch (no MapLibre preview)
                                Box(
                                    modifier = Modifier
                                        .size(width = 48.dp, height = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (theme.isDark) {
                                                androidx.compose.ui.graphics.Color(0xFF1A1A2E)
                                            } else {
                                                androidx.compose.ui.graphics.Color(0xFFF5F2E9)
                                            }
                                        )
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp)
                            ) {
                                Text(
                                    text = theme.displayLabel(),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = theme.displayDescription(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            RadioButton(
                                selected = isSelected,
                                onClick = { onUpdate(settings.copy(mapTheme = theme)) }
                            )
                        }
                    }
                }
            }
        }

        // AAC / danger-zone alerts (FeatureFlag.RADAR + BuildConfig kill switch)
        if (FeatureFlag.RADAR && BuildConfig.AAC_ALERTS_AVAILABLE && !BuildConfig.AAC_ALERTS_KILL_SWITCH) {
            Column {
                Text(
                    stringResource(R.string.aac_settings_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                Text(
                    stringResource(R.string.aac_settings_switch_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    stringResource(R.string.aac_settings_switch_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    stringResource(R.string.aac_settings_distance_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.aac_settings_safety_tip),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Auto-memorize parking on AA disconnect
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    stringResource(R.string.settings_auto_park_on_aa_disconnect_title),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    stringResource(R.string.settings_auto_park_on_aa_disconnect_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.autoParkOnAaDisconnectEnabled,
                onCheckedChange = { onUpdate(settings.copy(autoParkOnAaDisconnectEnabled = it)) },
            )
        }

        // Traffic
        if (FeatureFlag.TRAFFIC) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.filter_show_traffic), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.filter_google_traffic), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.mapTrafficEnabled,
                    onCheckedChange = { onUpdate(settings.copy(mapTrafficEnabled = it)) },
                )
            }
        }

        // Itinerary
        Column {
            Text(
                stringResource(R.string.filter_itinerary),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            Text(
                stringResource(R.string.filter_search_radius, settings.routeStationSearchRadiusMeters),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Slider(
                value = settings.routeStationSearchRadiusMeters.toFloat(),
                onValueChange = { onUpdate(settings.copy(routeStationSearchRadiusMeters = it.toInt())) },
                valueRange = 0f..2000f,
                steps = 19,
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.filter_only_highway), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.filter_only_highway_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.filterOnlyHighwayStations,
                    onCheckedChange = { onUpdate(settings.copy(filterOnlyHighwayStations = it)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesConfig(
    settings: AppSettings,
    onUpdate: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    data class ProviderUiInfo(
        val type: PoiProviderType,
        /** ISO country codes (e.g. "FR", "BE") or special values ("GLOBAL", "EU"). */
        val supportedCountries: List<String>,
        val providesFuel: Boolean = type.providesFuel,
        val providesElectric: Boolean = type.providesElectric,
        val providesSwap: Boolean = type.providesSwap,
        val providesTraffic: Boolean = type.providesTraffic,
        val providesMeteo: Boolean = type == PoiProviderType.OpenMeteoWeather,
        val providesRadar: Boolean = type.providesRadar,
    )

    fun providerLabel(type: PoiProviderType): String =
        context.getString(poiProviderLabelRes(type))

    fun providerFetchKindLabel(type: PoiProviderType): String =
        context.getString(
            if (type.isBulkFileDownload) R.string.provider_fetch_kind_file
            else R.string.provider_fetch_kind_api
        )

    fun providerChipLabel(type: PoiProviderType): String =
        "${providerLabel(type)} · ${providerFetchKindLabel(type)}"

    fun countryLabel(code: String): String {
        val c = code.uppercase()
        return when (c) {
            "GLOBAL" -> context.getString(R.string.country_global)
            "EU" -> context.getString(R.string.country_europe)
            "PT-AC" -> context.getString(R.string.country_portugal_azores)
            "PT-MA" -> context.getString(R.string.country_portugal_madeira)
            "ES-CN" -> context.getString(R.string.country_spain_canary)
            "ES-IB" -> context.getString(R.string.country_spain_balearic)
            else -> {
                if (c.length == 2) {
                    // Prefer device locale for display names.
                    fr.geoking.gaston.displayCountryName(c).ifBlank { c }
                } else {
                    c
                }
            }
        }
    }

    // Keep in sync with FueloProvider.getConfigForLocation()
    // (only countries without a dedicated fuel provider)
    val fueloSupported = listOf(
        "BG", "CZ", "HU", "PL", "SK",
        "EE", "LV", "LT",
        "BA", "TR", "MK",
    )

    val providers = listOf(
        // Electric
        ProviderUiInfo(PoiProviderType.DataGouvElec, listOf("FR")),
        ProviderUiInfo(PoiProviderType.QualiCharge, listOf("FR")),
        ProviderUiInfo(PoiProviderType.Gireve, listOf("FR")),
        ProviderUiInfo(PoiProviderType.IrveFrCloudflareTiles, listOf("FR")),
        ProviderUiInfo(PoiProviderType.Atlante, listOf("IT", "FR", "ES", "PT")),
        ProviderUiInfo(PoiProviderType.Freshmile, listOf("FR", "DE", "IT", "ES", "PT", "BE", "NL", "LU", "CH", "AT", "UK", "GB", "IE", "SE", "NO", "FI", "DK", "PL", "CZ", "SK", "HU", "RO", "BG", "GR", "HR", "SI", "EE", "LV", "LT", "AD", "MC", "SM", "VA", "LI", "MT", "CY")),
        ProviderUiInfo(PoiProviderType.Chargy, listOf("LU")),
        ProviderUiInfo(PoiProviderType.CharGyUk, listOf("GB")),
        ProviderUiInfo(PoiProviderType.OpenChargeMap, listOf("GLOBAL")),
        ProviderUiInfo(PoiProviderType.Fastned, listOf("GB")),
        ProviderUiInfo(PoiProviderType.Dkv, listOf("EU")),
        ProviderUiInfo(PoiProviderType.EcoMovement, listOf("GLOBAL")),
        ProviderUiInfo(PoiProviderType.Overpass, listOf("GLOBAL")),

        // Fuel
        ProviderUiInfo(PoiProviderType.Routex, listOf("EU")),
        ProviderUiInfo(PoiProviderType.Etalab, listOf("FR")),
        ProviderUiInfo(PoiProviderType.GasApi, listOf("FR")),
        ProviderUiInfo(PoiProviderType.UkCma, listOf("GB")),
        ProviderUiInfo(PoiProviderType.ItalyMimit, listOf("IT")),
        ProviderUiInfo(PoiProviderType.SloveniaGorivaSi, listOf("SI")),
        ProviderUiInfo(PoiProviderType.NorwayDrivstoffAppen, listOf("NO")),
        ProviderUiInfo(PoiProviderType.SwedenDrivstoffAppen, listOf("SE")),
        ProviderUiInfo(PoiProviderType.PortugalDgeg, listOf("PT")),
        ProviderUiInfo(PoiProviderType.NetherlandsAnwb, listOf("NL", "BE", "LU")),
        ProviderUiInfo(PoiProviderType.DenmarkFuelpricesDk, listOf("DK")),
        ProviderUiInfo(PoiProviderType.Fuelo, fueloSupported),
        ProviderUiInfo(PoiProviderType.AustraliaNswFuelCheck, listOf("AU-NSW")),
        ProviderUiInfo(PoiProviderType.AustraliaFuelWatch, listOf("AU-WA")),
        ProviderUiInfo(PoiProviderType.AustraliaPetrolSpy, listOf("AU")),
        ProviderUiInfo(PoiProviderType.SwitzerlandComparis, listOf("CH")),
        ProviderUiInfo(PoiProviderType.CroatiaMzoe, listOf("HR")),
        ProviderUiInfo(PoiProviderType.FinlandPolttoaine, listOf("FI")),
        ProviderUiInfo(PoiProviderType.GreeceFuelGr, listOf("GR")),
        ProviderUiInfo(PoiProviderType.IrelandPickAPump, listOf("IE")),
        ProviderUiInfo(PoiProviderType.MoldovaAnre, listOf("MD")),
        ProviderUiInfo(PoiProviderType.RomaniaPeco, listOf("RO")),
        ProviderUiInfo(PoiProviderType.SerbiaNis, listOf("RS")),
        ProviderUiInfo(PoiProviderType.MexicoCre, listOf("MX")),
        ProviderUiInfo(PoiProviderType.ArgentinaEnergia, listOf("AR")),
        ProviderUiInfo(
            PoiProviderType.OpenVanCamp,
            FuelPriceRegistry.REFERENCE_PRICE_COUNTRIES.toList().sorted(),
        ),
        ProviderUiInfo(PoiProviderType.SpainMinetur, listOf("ES")),
        ProviderUiInfo(PoiProviderType.GermanyTankerkoenig, listOf("DE")),
        ProviderUiInfo(PoiProviderType.AustriaEControl, listOf("AT")),
        ProviderUiInfo(PoiProviderType.BelgiumOfficial, listOf("BE")),
        ProviderUiInfo(PoiProviderType.UsaEia, listOf("US")),
        ProviderUiInfo(PoiProviderType.FranceRadars, listOf("FR")),
        ProviderUiInfo(PoiProviderType.LufopOpenSpeedCam, listOf("GLOBAL")),
        ProviderUiInfo(PoiProviderType.LuxembourgRadars, listOf("LU")),
        ProviderUiInfo(PoiProviderType.OpenMeteoWeather, listOf("GLOBAL")),
        ProviderUiInfo(PoiProviderType.TipiBisonFute, listOf("FR")),
        ProviderUiInfo(PoiProviderType.TomTomTraffic, listOf("FR", "GLOBAL")),
        ProviderUiInfo(PoiProviderType.CitaTraffic, listOf("LU")),
    )
        .filter { it.type.isUserSelectablePoiDataSource() }
        .filter { info ->
            when {
                info.providesRadar && !FeatureFlag.RADAR -> false
                info.providesMeteo && !FeatureFlag.METEO -> false
                info.providesTraffic && !FeatureFlag.TRAFFIC -> false
                else -> true
            }
        }
        .distinctBy { it.type }

    val providersByCountry: Map<String, List<ProviderUiInfo>> = remember(providers) {
        providers
            .flatMap { p -> p.supportedCountries.map { c -> c.uppercase() to p } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) ->
                list.distinctBy { it.type }.sortedBy { providerLabel(it.type).lowercase() }
            }
    }

    val sortedCountryKeys = remember(providersByCountry) {
        val keys = providersByCountry.keys.filter { key ->
            key == "GLOBAL" || key == "EU" || FeatureFlag.isCountryEnabled(key)
        }
        buildList {
            if ("GLOBAL" in keys) add("GLOBAL")
            if ("EU" in keys) add("EU")
            if ("FR" in keys) add("FR")
            addAll(
                (keys - setOf("FR", "EU", "GLOBAL"))
                    .sortedBy { countryLabel(it).lowercase() }
            )
        }
    }

    var countryFilterText by remember { mutableStateOf("") }
    var energyFilter by remember { mutableStateOf("all") }
    var pendingBulkEnable by remember { mutableStateOf<Set<PoiProviderType>?>(null) }
    val filteredCountryKeys = remember(sortedCountryKeys, countryFilterText, energyFilter, providersByCountry) {
        val q = countryFilterText.trim().lowercase()
        val baseKeys = if (q.isEmpty()) sortedCountryKeys
        else sortedCountryKeys.filter { key ->
            countryLabel(key).lowercase().contains(q) ||
                key.lowercase().contains(q)
        }

        if (energyFilter == "all") baseKeys
        else baseKeys.filter { key ->
            providersByCountry[key].orEmpty().any { p ->
                when (energyFilter) {
                    "fuel" -> p.providesFuel
                    "electric" -> p.providesElectric
                    "swap" -> p.providesSwap
                    "traffic" -> p.providesTraffic
                    "meteo" -> p.providesMeteo
                    "radar" -> p.providesRadar
                    else -> true
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Column {
            Text(
                stringResource(R.string.filter_selection_mode),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 12.dp)
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilterChip(
                    selected = settings.poiProviderSelectionMode == PoiProviderSelectionMode.Manual,
                    onClick = { onUpdate(settings.copy(poiProviderSelectionMode = PoiProviderSelectionMode.Manual)) },
                    label = { Text(stringResource(R.string.action_manual)) }
                )
                FilterChip(
                    selected = settings.poiProviderSelectionMode == PoiProviderSelectionMode.Auto,
                    onClick = { onUpdate(settings.copy(poiProviderSelectionMode = PoiProviderSelectionMode.Auto)) },
                    label = { Text(stringResource(R.string.action_auto_by_country)) }
                )
            }
            if (settings.poiProviderSelectionMode == PoiProviderSelectionMode.Auto) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.filter_auto_sources_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.settings_bulk_file_policy),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(R.string.settings_bulk_file_policy_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = settings.bulkFileDownloadPolicy == BulkFileDownloadPolicy.Never,
                    onClick = { onUpdate(settings.copy(bulkFileDownloadPolicy = BulkFileDownloadPolicy.Never)) },
                    label = { Text(stringResource(R.string.settings_bulk_file_never)) },
                )
                FilterChip(
                    selected = settings.bulkFileDownloadPolicy == BulkFileDownloadPolicy.WifiOnly,
                    onClick = { onUpdate(settings.copy(bulkFileDownloadPolicy = BulkFileDownloadPolicy.WifiOnly)) },
                    label = { Text(stringResource(R.string.settings_bulk_file_wifi_only)) },
                )
                FilterChip(
                    selected = settings.bulkFileDownloadPolicy == BulkFileDownloadPolicy.Allowed,
                    onClick = { onUpdate(settings.copy(bulkFileDownloadPolicy = BulkFileDownloadPolicy.Allowed)) },
                    label = { Text(stringResource(R.string.settings_bulk_file_allowed)) },
                )
            }
        }

        Column {
            Text(
                stringResource(R.string.filter_data_sources),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text(
                stringResource(R.string.filter_data_sources_fetch_kind_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                buildList {
                    add("all" to stringResource(R.string.action_all))
                    add("fuel" to stringResource(R.string.search_mode_fuel))
                    add("electric" to stringResource(R.string.search_mode_ev))
                    add("swap" to "Swap")
                    if (FeatureFlag.TRAFFIC) {
                        add("traffic" to stringResource(R.string.search_mode_traffic))
                    }
                    if (FeatureFlag.METEO) {
                        add("meteo" to stringResource(R.string.search_mode_meteo))
                    }
                    if (FeatureFlag.RADAR) {
                        add("radar" to stringResource(R.string.search_mode_radar))
                    }
                }.forEach { (id, label) ->
                    FilterChip(
                        selected = energyFilter == id,
                        onClick = { energyFilter = id },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            OutlinedTextField(
                value = countryFilterText,
                onValueChange = { countryFilterText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.filter_by_country)) },
                placeholder = { Text(stringResource(R.string.filter_country_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )
            if (filteredCountryKeys.isEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.filter_no_country_match),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            filteredCountryKeys.forEach { countryKey ->
                val list = providersByCountry[countryKey].orEmpty().filter { p ->
                    when (energyFilter) {
                        "fuel" -> p.providesFuel
                        "electric" -> p.providesElectric
                        "swap" -> p.providesSwap
                        "traffic" -> p.providesTraffic
                        "meteo" -> p.providesMeteo
                        "radar" -> p.providesRadar
                        else -> true
                    }
                }
                if (list.isEmpty()) return@forEach

                val allTypesInCountry = list.map { it.type }.toSet()
                val selectedInCountry = allTypesInCountry.count { it in settings.selectedPoiProviders }
                val allOn = selectedInCountry == allTypesInCountry.size
                val chipLabelStyle = MaterialTheme.typography.labelSmall

                Column(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (allOn) {
                                    onUpdate(
                                        settings.copy(
                                            selectedPoiProviders = settings.selectedPoiProviders - allTypesInCountry
                                        )
                                    )
                                } else {
                                    val newlyEnabled = allTypesInCountry - settings.selectedPoiProviders
                                    val bulkNew = newlyEnabled.filter { it.isBulkFileDownload }.toSet()
                                    if (bulkNew.isNotEmpty()) {
                                        pendingBulkEnable = allTypesInCountry
                                    } else {
                                        onUpdate(
                                            settings.copy(
                                                selectedPoiProviders = settings.selectedPoiProviders + allTypesInCountry
                                            )
                                        )
                                    }
                                }
                            }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                countryLabel(countryKey),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                when {
                                    allOn -> stringResource(R.string.filter_sources_on, list.size)
                                    selectedInCountry == 0 -> stringResource(R.string.filter_sources_off, list.size)
                                    else -> stringResource(R.string.filter_sources_partial, selectedInCountry, list.size)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (allOn) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        list
                            .sortedWith(
                                compareBy<ProviderUiInfo> { !it.providesElectric }
                                    .thenBy { providerLabel(it.type).lowercase() }
                            )
                            .forEach { p ->
                                val isMultiCountry =
                                    p.supportedCountries.size > 1 ||
                                        p.supportedCountries.any { it == "GLOBAL" || it == "EU" }
                                FilterChip(
                                    selected = settings.selectedPoiProviders.contains(p.type),
                                    onClick = {
                                        if (settings.selectedPoiProviders.contains(p.type)) {
                                            onUpdate(
                                                settings.copy(
                                                    selectedPoiProviders = settings.selectedPoiProviders - p.type
                                                )
                                            )
                                        } else if (p.type.isBulkFileDownload) {
                                            pendingBulkEnable = setOf(p.type)
                                        } else {
                                            onUpdate(
                                                settings.copy(
                                                    selectedPoiProviders = settings.selectedPoiProviders + p.type
                                                )
                                            )
                                        }
                                    },
                                    label = {
                                        Text(
                                            providerChipLabel(p.type),
                                            maxLines = 1,
                                            style = chipLabelStyle,
                                        )
                                    },
                                    leadingIcon = if (isMultiCountry) {
                                        {
                                            Icon(
                                                Icons.Default.Public,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.heightIn(min = 30.dp),
                                )
                            }
                    }
                }
            }

        }

        pendingBulkEnable?.let { typesToEnable ->
            val names = typesToEnable
                .filter { it.isBulkFileDownload }
                .joinToString(", ") { providerLabel(it) }
            AlertDialog(
                onDismissRequest = { pendingBulkEnable = null },
                title = { Text(stringResource(R.string.dialog_bulk_file_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.dialog_bulk_file_message,
                            names.ifBlank { providerLabel(typesToEnable.first()) },
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onUpdate(
                                settings.copy(
                                    selectedPoiProviders = settings.selectedPoiProviders + typesToEnable
                                )
                            )
                            pendingBulkEnable = null
                        }
                    ) {
                        Text(stringResource(R.string.action_enable))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingBulkEnable = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun ThemeConfig(
    settings: AppSettings,
    onUpdate: (AppSettings) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Column {
            Text(
                stringResource(R.string.screen_app_theme),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 12.dp)
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.uiThemeMode == mode,
                        onClick = { onUpdate(settings.copy(uiThemeMode = mode)) },
                        label = { Text(mode.displayLabel()) },
                    )
                }
            }
            Text(
                stringResource(R.string.settings_theme_night_maps),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

private fun save(settingsManager: SettingsManager, s: AppSettings) {
    settingsManager.saveSettingsWithThemeCheck(s)
}

@Composable
private fun PremiumSubscriptionNoticeCard(notice: PremiumSubscriptionNotice) {
    val (containerColor, contentColor, message) = when (notice) {
        PremiumSubscriptionNotice.BillingIssue -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            stringResource(R.string.premium_billing_issue),
        )
        is PremiumSubscriptionNotice.ExpiresOn -> {
            val formattedDate = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(notice.expirationDateMillis))
            Triple(
                MaterialTheme.colorScheme.tertiaryContainer,
                MaterialTheme.colorScheme.onTertiaryContainer,
                stringResource(R.string.premium_expires_on, formattedDate),
            )
        }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = contentColor,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun MainMenu(
    settings: AppSettings,
    authManager: GoogleAuthManager?,
    scrollState: ScrollState,
    onNavigate: (SettingsScreenPage) -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val billingManager = koinInject<BillingManager>()
    val inAppUpdateHelper = koinInject<InAppUpdateHelper>()
    val subscriptionNotice by billingManager.subscriptionNotice.collectAsState()
    val checkFeedback by inAppUpdateHelper.checkFeedback.collectAsState()

    when (val feedback = checkFeedback) {
        is CheckFeedback.UpToDate -> {
            UpdateCheckFeedbackDialog(
                isError = false,
                onDismiss = { inAppUpdateHelper.resetCheckFeedback() },
            )
        }
        is CheckFeedback.Error -> {
            UpdateCheckFeedbackDialog(
                isError = true,
                errorMessage = feedback.message,
                onDismiss = { inAppUpdateHelper.resetCheckFeedback() },
            )
        }
        CheckFeedback.None -> Unit
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (settings.hasPremiumFeatures) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1D4ED8)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = Color(0xFFFACC15),
                            shape = CircleShape,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black)
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column {
                            val title = when {
                                settings.isPremium -> stringResource(R.string.premium_active)
                                else -> stringResource(R.string.premium_simulated)
                            }
                            val subtitle = when {
                                settings.isPremium -> stringResource(R.string.premium_thanks)
                                else -> stringResource(R.string.premium_dev_override)
                            }
                            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
                        }
                    }
                }
            }

            if (settings.isPremium && subscriptionNotice != null) {
                PremiumSubscriptionNoticeCard(notice = subscriptionNotice!!)
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                ListItem(
                    headlineContent = {
                        Text(
                            text = if (settings.isLoggedIn) {
                                stringResource(R.string.hello_user, settings.googleUserName.orEmpty())
                            } else {
                                stringResource(R.string.not_signed_in)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    supportingContent = {
                        Text(
                            text = if (settings.isLoggedIn) {
                                stringResource(R.string.google_account_connected)
                            } else {
                                stringResource(R.string.sign_in_sync_profile)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    trailingContent = {
                        when {
                            authManager == null -> Text(stringResource(R.string.settings_auth_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            settings.isLoggedIn -> {
                                TextButton(
                                    onClick = {
                                        authManager.signOut { success ->
                                            if (!success) {
                                                scope.launch {
                                                    snackbarHostState.showSnackbar(
                                                        context.getString(R.string.sign_out_failed)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                ) { Text(stringResource(R.string.action_sign_out)) }
                            }
                            else -> {
                                Button(
                                    onClick = {
                                        authManager.signIn(context) { success, error ->
                                            if (!success) {
                                                scope.launch {
                                                    snackbarHostState.showSnackbar(
                                                        error ?: context.getString(R.string.sign_in_failed)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                ) { Text(stringResource(R.string.action_sign_in)) }
                            }
                        }
                    }
                )
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                SettingsItem(
                    label = stringResource(R.string.screen_vehicle),
                    value = when {
                        settings.vehicles.size > 1 -> stringResource(
                            R.string.vehicle_garage_count,
                            settings.vehicles.size,
                        )
                        settings.vehicleBrand.isNotEmpty() ->
                            "${settings.vehicleBrand} ${settings.vehicleModel}".trim()
                        else -> stringResource(R.string.vehicle_not_configured)
                    },
                    onClick = { onNavigate(SettingsScreenPage.VehicleConfig) }
                )
                SettingsItem(
                    label = stringResource(R.string.screen_map),
                    value = stringResource(R.string.settings_map_subtitle),
                    onClick = { onNavigate(SettingsScreenPage.MapConfig) }
                )
                SettingsItem(
                    label = stringResource(R.string.screen_sources),
                    value = when (settings.poiProviderSelectionMode) {
                        PoiProviderSelectionMode.Auto -> stringResource(R.string.action_auto_by_country)
                        PoiProviderSelectionMode.Manual -> stringResource(R.string.selection_manual_full)
                    },
                    onClick = { onNavigate(SettingsScreenPage.Sources) }
                )
                SettingsItem(
                    label = stringResource(R.string.screen_highway_toll),
                    value = if (!settings.tollDataPath.isNullOrBlank()) {
                        stringResource(R.string.toll_downloaded)
                    } else {
                        stringResource(R.string.toll_not_downloaded)
                    },
                    onClick = { onNavigate(SettingsScreenPage.TollData) }
                )
                SettingsItem(
                    label = stringResource(R.string.screen_theme),
                    value = settings.uiThemeMode.displayLabel(),
                    onClick = { onNavigate(SettingsScreenPage.Theme) }
                )
                SettingsItem(
                    label = stringResource(R.string.settings_check_update),
                    onClick = { inAppUpdateHelper.checkForUpdate(manual = true) }
                )
                SettingsItem(
                    label = stringResource(R.string.screen_about),
                    value = stringResource(R.string.settings_about_subtitle),
                    onClick = { onNavigate(SettingsScreenPage.About) }
                )
                if (BuildConfig.DEBUG_DEV) {
                    SettingsItem(
                        label = stringResource(R.string.screen_developer),
                        value = "Developer options & testing tools",
                        onClick = { onNavigate(SettingsScreenPage.Developer) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun TollDataSection(
    settings: AppSettings,
    onUpdate: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    val helper = koinInject<OpenTollDataHelper>()
    val scope = rememberCoroutineScope()
    var downloadProgress by remember { mutableStateOf<Pair<Long, Long?>?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    val downloaded = helper.isTollDataDownloaded(settings)
    val displayPath = helper.getDisplayPath(settings)

    val fileInfo = remember(settings.tollDataPath, context) {
        settings.tollDataPath?.let { path ->
            val file = File(path)
            if (file.exists()) {
                val size = file.length()
                val lastModified = file.lastModified()
                val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(lastModified))
                val sizeStr = if (size > 1024 * 1024) "${size / (1024 * 1024)} MB" else "${size / 1024} KB"
                context.getString(R.string.toll_file_info, sizeStr, dateStr)
            } else null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        Text(
            text = stringResource(R.string.toll_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.toll_use_backend),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.toll_use_backend_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.useBackendTollEstimate,
                onCheckedChange = { onUpdate(settings.copy(useBackendTollEstimate = it)) },
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.toll_compare_variants),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.toll_compare_variants_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.compareTollRouteVariants,
                onCheckedChange = { onUpdate(settings.copy(compareTollRouteVariants = it)) },
            )
        }
        Text(
            text = if (downloaded) {
                stringResource(R.string.toll_status_downloaded)
            } else {
                stringResource(R.string.toll_status_not_downloaded)
            },
            color = if (downloaded) Color(0xFF7FFF7F) else Color(0xFFFFB366),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(bottom = 2.dp)
        )
        fileInfo?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 2.dp)
            )
        }
        Text(
            text = stringResource(R.string.toll_path, displayPath),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        if (!downloaded || downloadProgress != null) {
            when (val progress = downloadProgress) {
                null -> {
                    Button(
                        onClick = {
                            downloadError = null
                            downloadProgress = 0L to null
                            scope.launch {
                                val result = helper.download { bytes, total ->
                                    scope.launch(Dispatchers.Main) {
                                        downloadProgress = bytes to total
                                    }
                                }
                                withContext(Dispatchers.Main) { downloadProgress = null }
                                result.fold(
                                    onSuccess = { path ->
                                        withContext(Dispatchers.Main) {
                                            onUpdate(
                                                settings.copy(
                                                    tollDataPath = path
                                                )
                                            )
                                        }
                                    },
                                    onFailure = { e ->
                                        withContext(Dispatchers.Main) {
                                            downloadError = e.message
                                                ?: context.getString(R.string.download_failed)
                                        }
                                    }
                                )
                            }
                        },
                    ) {
                        Text(stringResource(R.string.screen_download_toll_data))
                    }
                }

                else -> {
                    val (bytes, total) = progress
                    val pct = if (total != null && total > 0) (100 * bytes / total).toInt() else null
                    Text(
                        text = if (pct != null) {
                            stringResource(R.string.toll_downloading_percent, pct)
                        } else {
                            stringResource(R.string.toll_downloading_mb, bytes / (1024 * 1024))
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        downloadError?.let { err ->
            Text(
                text = stringResource(R.string.toll_error, err),
                color = Color(0xFFFF6B6B),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun AboutContent(
    settings: AppSettings,
    onUpdate: (AppSettings) -> Unit,
    onShowDisclaimer: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(24.dp))
        AboutRow(stringResource(R.string.about_version_name), BuildConfig.VERSION_NAME)
        AboutRow(stringResource(R.string.about_version_code), BuildConfig.VERSION_CODE.toString())
        AboutRow(stringResource(R.string.about_build_date), BuildConfig.BUILD_DATE)

        Spacer(modifier = Modifier.height(16.dp))
        AboutRowClickable(
            label = stringResource(id = R.string.about_view_disclaimer),
            onClick = onShowDisclaimer
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.aac_about_blurb),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.aac_support_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(32.dp))
        Text(
            text = stringResource(R.string.about_used_apis),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(12.dp))
        UsedApisList.forEach { api ->
            AboutApiRow(
                name = api.name,
                url = api.url,
                logoUrl = api.logoUrl,
                attributionRes = api.attributionRes,
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(api.url))
                    context.startActivity(intent)
                }
            )
        }
    }
}

@Composable
private fun AboutApiRow(
    name: String,
    url: String,
    logoUrl: String?,
    @StringRes attributionRes: Int? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (logoUrl != null) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp)
                )
            } else {
                Text(
                    text = name.first().uppercaseChar().toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = Uri.parse(url).host ?: url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (attributionRes != null) {
                Text(
                    text = stringResource(attributionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = stringResource(R.string.action_open_website),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun AboutRowClickable(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SettingsItem(
    label: String,
    value: String? = null,
    onClick: () -> Unit
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(label, style = MaterialTheme.typography.titleSmall) },
        supportingContent = {
            if (value != null) {
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingContent = {
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun SelectionItem(
    label: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    extra: @Composable (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            extra?.invoke()
            if (isSelected) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 8.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleConfig(
    settings: AppSettings,
    onUpdate: (AppSettings) -> Unit,
    onOpenMaintenanceLog: () -> Unit = {},
) {
    var gasConsumptionText by remember(settings.activeVehicleId) {
        mutableStateOf(settings.gasConsumptionLper100km?.toString() ?: "")
    }
    var evConsumptionText by remember(settings.activeVehicleId) {
        mutableStateOf(settings.evConsumptionKwhPer100km?.toString() ?: "")
    }
    val activeVehicle = settings.activeVehicle()
    val maintenanceRepository = koinInject<fr.geoking.gaston.feature.maintenance.MaintenanceRepository>()
    val scope = rememberCoroutineScope()

    LaunchedEffect(settings.activeVehicleId, settings.gasConsumptionLper100km) {
        val next = settings.gasConsumptionLper100km?.toString() ?: ""
        if (next != gasConsumptionText && next.replace(',', '.') != gasConsumptionText.replace(',', '.')) {
            gasConsumptionText = next
        }
    }

    LaunchedEffect(settings.activeVehicleId, settings.evConsumptionKwhPer100km) {
        val next = settings.evConsumptionKwhPer100km?.toString() ?: ""
        if (next != evConsumptionText && next.replace(',', '.') != evConsumptionText.replace(',', '.')) {
            evConsumptionText = next
        }
    }

    fun handleConsumptionInput(input: String, onTextUpdate: (String) -> Unit, onValueUpdate: (Float?) -> Unit) {
        val normalized = input.replace(',', '.')
        if (normalized.isEmpty()) {
            onTextUpdate("")
            onValueUpdate(null)
            return
        }

        // Regex for 1-2 digits, optional dot/comma, optional 1 digit
        val regex = Regex("""^(\d{0,2})([.,]\d{0,1})?$""")
        if (regex.matches(input)) {
            onTextUpdate(input)
            val value = normalized.toFloatOrNull()
            if (value != null && value >= 1.0f && value <= 99.0f) {
                onValueUpdate(value)
            }
        }
    }

    fun updateActiveVehicle(transform: (fr.geoking.gaston.UserVehicle) -> fr.geoking.gaston.UserVehicle) {
        val current = settings.activeVehicle()
            ?: fr.geoking.gaston.UserVehicle(id = newUserVehicleId())
        val updated = transform(current)
        onUpdate(settings.upsertVehicle(updated, makeActive = true))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Garage: multiple vehicles (shared with accident prefill)
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.vehicle_garage_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stringResource(R.string.vehicle_garage_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (settings.vehicles.isEmpty()) {
                    Text(
                        stringResource(R.string.vehicle_not_configured),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        settings.vehicles.forEachIndexed { index, vehicle ->
                            val label = vehicle.displayLabel()
                                .ifBlank { stringResource(R.string.vehicle_unnamed, index + 1) }
                            FilterChip(
                                selected = vehicle.id == settings.activeVehicleId,
                                onClick = { onUpdate(settings.selectActiveVehicle(vehicle.id)) },
                                label = { Text(label) },
                                leadingIcon = {
                                    Icon(Icons.Default.DirectionsCar, null, Modifier.size(18.dp))
                                }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onUpdate(settings.addEmptyVehicle(makeActive = true)) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.vehicle_add))
                    }
                    if (settings.vehicles.size > 1 && activeVehicle != null) {
                        OutlinedButton(
                            onClick = {
                                val id = activeVehicle.id
                                onUpdate(settings.removeVehicle(id))
                                scope.launch {
                                    maintenanceRepository.deleteAllForVehicle(id)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.vehicle_remove))
                        }
                    }
                }
            }
        }

        if (FeatureFlag.MAINTENANCE) {
            OutlinedButton(
                onClick = onOpenMaintenanceLog,
                modifier = Modifier.fillMaxWidth().testTag("settings_open_maintenance"),
            ) {
                Text(stringResource(R.string.maintenance_open_from_settings))
            }
        }

        // Identity Section
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.vehicle_identity),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                ConfigTextField(
                    label = stringResource(R.string.vehicle_brand),
                    value = settings.vehicleBrand,
                    leadingIcon = Icons.Default.DirectionsCar
                ) { value -> updateActiveVehicle { it.copy(brand = value) } }
                ConfigTextField(
                    label = stringResource(R.string.vehicle_model),
                    value = settings.vehicleModel,
                    leadingIcon = Icons.Default.Badge
                ) { value -> updateActiveVehicle { it.copy(model = value) } }
                ConfigTextField(
                    label = stringResource(R.string.vehicle_plate),
                    value = activeVehicle?.plate.orEmpty(),
                    leadingIcon = Icons.Default.Badge
                ) { value -> updateActiveVehicle { it.copy(plate = value) } }
                ConfigTextField(
                    label = stringResource(R.string.vehicle_color),
                    value = activeVehicle?.color.orEmpty(),
                ) { value -> updateActiveVehicle { it.copy(color = value) } }
                ConfigTextField(
                    label = stringResource(R.string.vehicle_serial_number),
                    value = activeVehicle?.serialNumber.orEmpty(),
                    leadingIcon = Icons.Default.Numbers
                ) { value -> updateActiveVehicle { it.copy(serialNumber = value) } }

                Text(
                    stringResource(R.string.screen_vehicle_type),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    fr.geoking.gaston.VehicleType.entries.forEach { type ->
                        val icon = when (type) {
                            fr.geoking.gaston.VehicleType.Car -> Icons.Default.DirectionsCar
                            fr.geoking.gaston.VehicleType.Truck -> Icons.Default.LocalShipping
                            fr.geoking.gaston.VehicleType.Motorcycle -> Icons.Default.TwoWheeler
                            fr.geoking.gaston.VehicleType.Motorhome -> Icons.Default.Home
                            fr.geoking.gaston.VehicleType.Bicycle -> Icons.AutoMirrored.Filled.DirectionsBike
                        }
                        val label = when (type) {
                            fr.geoking.gaston.VehicleType.Car -> stringResource(R.string.vehicle_type_car)
                            fr.geoking.gaston.VehicleType.Truck -> stringResource(R.string.vehicle_type_truck)
                            fr.geoking.gaston.VehicleType.Motorcycle -> stringResource(R.string.vehicle_type_motorcycle)
                            fr.geoking.gaston.VehicleType.Motorhome -> stringResource(R.string.vehicle_type_motorhome)
                            fr.geoking.gaston.VehicleType.Bicycle -> stringResource(R.string.vehicle_type_bicycle)
                        }
                        FilterChip(
                            selected = settings.vehicleType == type,
                            onClick = { updateActiveVehicle { it.copy(vehicleType = type) } },
                            label = { Text(label) },
                            leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) }
                        )
                    }
                }

                Text(
                    stringResource(R.string.vehicle_energy_type),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "gas" to (R.string.energy_gas to Icons.Default.LocalGasStation),
                        "electric" to (R.string.vehicle_energy_electric to Icons.Default.EvStation),
                        "hybrid" to (R.string.energy_hybrid to Icons.Default.SettingsInputComponent),
                    ).forEach { (id, info) ->
                        val (labelRes, icon) = info
                        FilterChip(
                            selected = settings.vehicleEnergy == id,
                            onClick = { updateActiveVehicle { it.copy(energy = id) } },
                            label = { Text(stringResource(labelRes)) },
                            leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Constat insurance (per vehicle in garage)
        if (FeatureFlag.ACCIDENT) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.vehicle_insurance_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    ConfigTextField(
                        label = stringResource(R.string.accident_field_insurer),
                        value = activeVehicle?.insurerName.orEmpty(),
                    ) { value -> updateActiveVehicle { it.copy(insurerName = value) } }
                    ConfigTextField(
                        label = stringResource(R.string.accident_field_policy),
                        value = activeVehicle?.policyNumber.orEmpty(),
                    ) { value -> updateActiveVehicle { it.copy(policyNumber = value) } }
                    ConfigTextField(
                        label = stringResource(R.string.accident_field_green_card),
                        value = activeVehicle?.greenCardNumber.orEmpty(),
                    ) { value -> updateActiveVehicle { it.copy(greenCardNumber = value) } }
                    ConfigTextField(
                        label = stringResource(R.string.accident_field_insurer_phone),
                        value = activeVehicle?.insurerPhone.orEmpty(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    ) { value -> updateActiveVehicle { it.copy(insurerPhone = value) } }
                    ConfigTextField(
                        label = stringResource(R.string.accident_field_agency),
                        value = activeVehicle?.agencyName.orEmpty(),
                    ) { value -> updateActiveVehicle { it.copy(agencyName = value) } }
                    ConfigTextField(
                        label = stringResource(R.string.accident_field_agency_phone),
                        value = activeVehicle?.agencyPhone.orEmpty(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    ) { value -> updateActiveVehicle { it.copy(agencyPhone = value) } }
                }
            }
        }

        // Specifications Section
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.vehicle_specifications),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                if (settings.vehicleEnergy == "gas" || settings.vehicleEnergy == "hybrid") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ConfigTextField(
                            label = stringResource(R.string.vehicle_tank_liters),
                            value = settings.gasTankCapacityLiters?.toString() ?: "",
                            modifier = Modifier.weight(1f),
                            leadingIcon = Icons.Default.WaterDrop,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        ) { value ->
                            updateActiveVehicle { it.copy(gasTankCapacityLiters = value.toFloatOrNull()) }
                        }

                        ConfigTextField(
                            label = stringResource(R.string.vehicle_consumption_l100),
                            value = gasConsumptionText,
                            modifier = Modifier.weight(1f),
                            leadingIcon = Icons.Default.Speed,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        ) { input ->
                            handleConsumptionInput(
                                input = input,
                                onTextUpdate = { gasConsumptionText = it },
                                onValueUpdate = { value ->
                                    updateActiveVehicle { it.copy(gasConsumptionLper100km = value) }
                                }
                            )
                        }
                    }
                }

                if (settings.vehicleEnergy == "electric" || settings.vehicleEnergy == "hybrid") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ConfigTextField(
                            label = stringResource(R.string.vehicle_battery_kwh),
                            value = settings.batteryCapacityKwh?.toString() ?: "",
                            modifier = Modifier.weight(1f),
                            leadingIcon = Icons.Default.BatteryChargingFull,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        ) { value ->
                            updateActiveVehicle { it.copy(batteryCapacityKwh = value.toFloatOrNull()) }
                        }

                        ConfigTextField(
                            label = stringResource(R.string.vehicle_range_km_label),
                            value = settings.evRangeKm.toString(),
                            modifier = Modifier.weight(1f),
                            leadingIcon = Icons.Default.Map,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        ) { value ->
                            updateActiveVehicle {
                                it.copy(evRangeKm = value.toIntOrNull() ?: DEFAULT_EV_RANGE_KM)
                            }
                        }
                    }
                    ConfigTextField(
                        label = stringResource(R.string.vehicle_consumption_kwh100),
                        value = evConsumptionText,
                        leadingIcon = Icons.Default.Bolt,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    ) { input ->
                        handleConsumptionInput(
                            input = input,
                            onTextUpdate = { evConsumptionText = it },
                            onValueUpdate = { value ->
                                updateActiveVehicle { it.copy(evConsumptionKwhPer100km = value) }
                            }
                        )
                    }
                }
            }
        }

        // Preferences Section
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.vehicle_preferences),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                if (settings.vehicleEnergy == "gas" || settings.vehicleEnergy == "hybrid") {
                    Text(
                        stringResource(R.string.vehicle_preferred_gas_types),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MAP_ENERGY_OPTIONS.filter { it.first != "electric" }.forEach { (id, label) ->
                            FuelFilterChip(
                                id = id,
                                label = label,
                                isSelected = settings.vehicleGasTypes.contains(id),
                                onClick = {
                                    val newTypes = if (settings.vehicleGasTypes.contains(id)) {
                                        settings.vehicleGasTypes - id
                                    } else {
                                        settings.vehicleGasTypes + id
                                    }
                                    updateActiveVehicle { it.copy(gasTypes = newTypes) }
                                }
                            )
                        }
                    }

                    Text(
                        stringResource(R.string.vehicle_fuel_card),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    FuelCard.entries.forEach { card ->
                        SelectionItem(
                            label = card.displayLabel(),
                            isSelected = settings.fuelCard == card,
                            onSelect = { updateActiveVehicle { it.copy(fuelCard = card) } }
                        )
                    }
                }

                if (settings.vehicleEnergy == "electric" || settings.vehicleEnergy == "hybrid") {
                    Text(
                        stringResource(R.string.vehicle_preferred_power_range),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MAP_IRVE_POWER_OPTIONS.forEach { (id, label) ->
                            PowerFilterChip(
                                kw = id,
                                label = label,
                                isSelected = settings.vehiclePowerLevels.contains(id),
                                onClick = {
                                    val newLevels = if (settings.vehiclePowerLevels.contains(id)) {
                                        settings.vehiclePowerLevels - id
                                    } else {
                                        settings.vehiclePowerLevels + id
                                    }
                                    updateActiveVehicle { it.copy(powerLevels = newLevels) }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigTextField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        leadingIcon = leadingIcon?.let {
            { Icon(it, contentDescription = null, modifier = Modifier.size(20.dp)) }
        },
        keyboardOptions = keyboardOptions,
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        textStyle = MaterialTheme.typography.bodyLarge
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ErrorLogContent(
    errorLog: List<DetailedError>,
    onClear: () -> Unit,
    snackbarHostState: SnackbarHostState? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var selectedFilter by remember { mutableStateOf<ErrorSeverity?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val genericErrorLabel = stringResource(R.string.error_log_generic)
    val errorCopiedLabel = stringResource(R.string.error_copied_to_clipboard)

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_error_log_title)) },
            text = { Text(stringResource(R.string.settings_clear_error_log_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClear()
                        showClearConfirm = false
                    }
                ) {
                    Text(stringResource(R.string.action_clear), color = Color(0xFFFF6B6B))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val filteredLog = remember(errorLog, selectedFilter) {
        val list = if (selectedFilter == null) errorLog else errorLog.filter { it.level == selectedFilter }
        list.sortedByDescending { it.timestamp }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.developer_errors_section_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedFilter == null,
                onClick = { selectedFilter = null },
                label = { Text("${stringResource(R.string.filter_all)} (${errorLog.size})") }
            )
            FilterChip(
                selected = selectedFilter == ErrorSeverity.CRASH,
                onClick = { selectedFilter = if (selectedFilter == ErrorSeverity.CRASH) null else ErrorSeverity.CRASH },
                label = { Text("${stringResource(R.string.filter_crash)} (${errorLog.count { it.level == ErrorSeverity.CRASH }})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFFEF4444),
                    selectedLabelColor = Color.White
                )
            )
            FilterChip(
                selected = selectedFilter == ErrorSeverity.ERROR,
                onClick = { selectedFilter = if (selectedFilter == ErrorSeverity.ERROR) null else ErrorSeverity.ERROR },
                label = { Text("${stringResource(R.string.filter_error)} (${errorLog.count { it.level == ErrorSeverity.ERROR }})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFFFF9800),
                    selectedLabelColor = Color.White
                )
            )
            FilterChip(
                selected = selectedFilter == ErrorSeverity.WARNING,
                onClick = { selectedFilter = if (selectedFilter == ErrorSeverity.WARNING) null else ErrorSeverity.WARNING },
                label = { Text("${stringResource(R.string.filter_warning)} (${errorLog.count { it.level == ErrorSeverity.WARNING }})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFFEAB308),
                    selectedLabelColor = Color.White
                )
            )
        }

        if (errorLog.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = {
                        val allErrors = filteredLog.joinToString("\n\n---\n\n") { error ->
                            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(error.timestamp))
                            val httpCode = error.httpCode?.let { context.getString(R.string.error_log_http, it) } ?: genericErrorLabel
                            val header = "[${error.level.name}] [$timestamp] $httpCode"
                            val body = error.message
                            val stack = if (!error.stackTrace.isNullOrBlank()) "\nStacktrace:\n${error.stackTrace}" else ""
                            "$header\n$body$stack"
                        }
                        scope.launch {
                            clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("All Errors", allErrors)))
                            snackbarHostState?.showSnackbar(errorCopiedLabel)
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_copy_all))
                }

                OutlinedButton(
                    onClick = { showClearConfirm = true },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF6B6B))
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_clear_logs))
                }
            }
        }

        if (filteredLog.isEmpty()) {
            Text(
                text = stringResource(R.string.settings_no_errors),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            filteredLog.forEach { error ->
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(error.timestamp))
                val httpCode = error.httpCode?.let { stringResource(R.string.error_log_http, it) } ?: genericErrorLabel

                val badgeColor = when (error.level) {
                    ErrorSeverity.CRASH -> Color(0xFFEF4444)
                    ErrorSeverity.ERROR -> Color(0xFFFF9800)
                    ErrorSeverity.WARNING -> Color(0xFFEAB308)
                }

                val fullText = buildString {
                    append("[${error.level.name}] [$timestamp] $httpCode\nMessage: ${error.message}")
                    if (!error.stackTrace.isNullOrBlank()) {
                        append("\n\nStacktrace:\n${error.stackTrace}")
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            scope.launch {
                                clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Error Detail", fullText)))
                                snackbarHostState?.showSnackbar(errorCopiedLabel)
                            }
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = badgeColor,
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = error.level.name,
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = "[$timestamp] $httpCode",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Error Detail", fullText)))
                                        snackbarHostState?.showSnackbar(errorCopiedLabel)
                                    }
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = stringResource(R.string.cd_copy_error),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = error.message,
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        if (!error.stackTrace.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 160.dp)
                                    .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                                    .padding(8.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = error.stackTrace!!,
                                    color = Color(0xFF00FF66),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorLog(
    errorLog: List<DetailedError>,
    onClear: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            ErrorLogContent(
                errorLog = errorLog,
                onClear = onClear,
                snackbarHostState = snackbarHostState
            )
        }
    }
}

@Composable
private fun DeveloperSection(
    settings: AppSettings,
    errorLog: List<DetailedError>,
    onNavigate: (SettingsScreenPage) -> Unit,
    onUpdate: (AppSettings) -> Unit,
    onClearErrorLog: () -> Unit = {},
    onOpenAutoDebug: () -> Unit = {}
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cacheClearedLabel = stringResource(R.string.cache_cleared)
    var showClearCacheConfirm by remember { mutableStateOf(false) }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_cache_title)) },
            text = { Text(stringResource(R.string.settings_clear_cache_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearCacheConfirm = false
                        scope.launch {
                            CacheManager.clearAllCaches(context)
                            snackbarHostState.showSnackbar(cacheClearedLabel)
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_clear), color = Color(0xFFFF6B6B))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. Premium Simulation (first control)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.dev_premium_mode), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.dev_premium_mode_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.devSimulatePremium,
                    onCheckedChange = { onUpdate(settings.copy(devSimulatePremium = it)) }
                )
            }

            // Raw Station Detail toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.dev_raw_detail), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.dev_raw_detail_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.devRawDetail,
                    onCheckedChange = { onUpdate(settings.copy(devRawDetail = it)) }
                )
            }

            HorizontalDivider()

            // 2. Developer actions & options card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                SettingsItem(
                    label = stringResource(R.string.screen_feature_flags),
                    value = stringResource(R.string.dev_feature_flags_subtitle),
                    onClick = { onNavigate(SettingsScreenPage.FeatureFlags) },
                )
                SettingsItem(
                    label = stringResource(R.string.dev_test_aa_map_surface),
                    value = stringResource(R.string.dev_test_aa_map_surface_subtitle),
                    onClick = onOpenAutoDebug
                )
                if (FeatureFlag.RADAR) {
                    SettingsItem(
                        label = stringResource(R.string.dev_test_danger_zone_notification),
                        value = stringResource(R.string.dev_test_danger_zone_notification_subtitle),
                        onClick = {
                            // Process-wide: beep + TTS + HUN (DangerZoneAlertCoordinator).
                            org.koin.core.context.GlobalContext.get()
                                .get<fr.geoking.gaston.radar.DangerZoneAlertTester>()
                                .trigger()
                        }
                    )
                }
                if (FeatureFlag.RADAR_DEBUG) {
                    SettingsItem(
                        label = stringResource(R.string.dev_radar_debug_title),
                        value = stringResource(R.string.dev_radar_debug_subtitle),
                        onClick = { onNavigate(SettingsScreenPage.RadarDebug) },
                    )
                }
                SettingsItem(
                    label = stringResource(R.string.screen_clear_cache),
                    value = stringResource(R.string.settings_clear_cache_subtitle),
                    onClick = { showClearCacheConfirm = true }
                )
            }

            // 3. Debug bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.dev_debug_bar), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.dev_debug_bar_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.debugBarEnabled,
                    onCheckedChange = { onUpdate(settings.copy(debugBarEnabled = it)) }
                )
            }

            // 4. Network floating bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.dev_network_floating_bar), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.dev_network_floating_bar_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.networkFloatingBarEnabled,
                    onCheckedChange = { onUpdate(settings.copy(networkFloatingBarEnabled = it)) }
                )
            }

            // 4. Debug grid in map
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.dev_debug_grid), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.dev_debug_grid_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.mapTileDebugEnabled,
                    onCheckedChange = { onUpdate(settings.copy(mapTileDebugEnabled = it)) }
                )
            }

            // 5. Debug logging
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.filter_debug_logging), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.filter_capture_network_logs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.debugLoggingEnabled,
                    onCheckedChange = { onUpdate(settings.copy(debugLoggingEnabled = it)) }
                )
            }

            // 6. Disable cache
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_debug_disable_cache), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.dev_disable_cache_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = settings.disableCache,
                    onCheckedChange = { onUpdate(settings.copy(disableCache = it)) }
                )
            }

            HorizontalDivider()

            // 7. Errors & Crashes Section
            ErrorLogContent(
                errorLog = errorLog,
                onClear = onClearErrorLog,
                snackbarHostState = snackbarHostState
            )
        }
    }
}

@Composable
private fun FeatureFlagsConfig(
    onFlagsChanged: () -> Unit,
) {
    val overrides by FeatureFlag.overrides.collectAsState()
    // Functional flags first; countries last as a compact chip grid.
    val groupsInDisplayOrder = listOf(
        FeatureFlag.Group.Layer,
        FeatureFlag.Group.Feature,
        FeatureFlag.Group.PhoneMap,
        FeatureFlag.Group.AaMap,
        FeatureFlag.Group.Country,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            stringResource(R.string.dev_feature_flags_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TextButton(
            onClick = {
                FeatureFlag.clearOverrides()
                onFlagsChanged()
            },
            enabled = overrides.isNotEmpty(),
        ) {
            Text(stringResource(R.string.dev_feature_flags_reset))
        }

        groupsInDisplayOrder.forEach { group ->
            val keys = FeatureFlag.Key.entries.filter { it.group == group }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when (group) {
                        FeatureFlag.Group.Country -> stringResource(R.string.dev_feature_flags_group_countries)
                        FeatureFlag.Group.Layer -> stringResource(R.string.dev_feature_flags_group_layers)
                        FeatureFlag.Group.Feature -> stringResource(R.string.dev_feature_flags_group_features)
                        FeatureFlag.Group.PhoneMap -> stringResource(R.string.dev_feature_flags_group_phone_map)
                        FeatureFlag.Group.AaMap -> stringResource(R.string.dev_feature_flags_group_aa_map)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (group == FeatureFlag.Group.Country) {
                    FeatureFlagCountryChips(
                        keys = keys,
                        overrides = overrides,
                        onFlagsChanged = onFlagsChanged,
                    )
                } else {
                    keys.forEach { key ->
                        // Read overrides so Compose invalidates when a toggle changes.
                        val enabled = overrides[key] ?: key.default
                        val overridden = key in overrides
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    featureFlagLabel(key),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                if (overridden) {
                                    Text(
                                        stringResource(R.string.dev_feature_flags_overridden),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = { checked ->
                                    FeatureFlag.setResolved(key, checked)
                                    onFlagsChanged()
                                },
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

/** Compact country toggles — same [FeatureFlag.setResolved] / override semantics as switch rows. */
@Composable
private fun FeatureFlagCountryChips(
    keys: List<FeatureFlag.Key>,
    overrides: Map<FeatureFlag.Key, Boolean>,
    onFlagsChanged: () -> Unit,
) {
    CompositionLocalProvider(
        LocalMinimumInteractiveComponentSize provides 24.dp,
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            keys.forEach { key ->
                val enabled = overrides[key] ?: key.default
                val overridden = key in overrides
                FilterChip(
                    selected = enabled,
                    onClick = {
                        FeatureFlag.setResolved(key, !enabled)
                        onFlagsChanged()
                    },
                    label = {
                        Text(
                            text = featureFlagLabel(key),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    },
                    modifier = Modifier.height(28.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = enabled,
                        borderColor = if (overridden) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                        },
                        selectedBorderColor = if (overridden) {
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.55f)
                        } else {
                            Color.Transparent
                        },
                        borderWidth = if (overridden) 1.5.dp else 1.dp,
                        selectedBorderWidth = if (overridden) 1.5.dp else 0.dp,
                    ),
                )
            }
        }
    }
}

private fun featureFlagLabel(key: FeatureFlag.Key): String {
    key.countryCode?.let { return it }
    return when (key) {
        FeatureFlag.Key.CLOUDFLARE_FUEL_FR_API ->
            "Essence FR — API Cloudflare (tuiles R2) ↔ full local"
        FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES ->
            "IRVE FR — API Cloudflare (tuiles R2) ↔ full local"
        else -> key.name
            .lowercase()
            .split('_')
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0F172A)
@Composable
fun SettingsScreenPreview() {
    val context = LocalContext.current
    val mockSettingsManager = remember(context) {
        object : SettingsManager(context) {
            private val mockSettings = MutableStateFlow(
                AppSettings(
                    selectedPoiProviders = setOf(
                        PoiProviderType.Etalab,
                        PoiProviderType.DataGouvElec,
                        PoiProviderType.Overpass,
                    ),
                )
            )
            override val settings: StateFlow<AppSettings> = mockSettings.asStateFlow()
            override fun saveSettings(settings: AppSettings) {
                mockSettings.value = settings
            }
        }
    }
    val diagnostics = remember { fr.geoking.gaston.shared.diagnostics.DiagnosticStore() }
    val mockAuthManager = GoogleAuthManager(
        context,
        mockSettingsManager,
        diagnostics,
        com.google.firebase.auth.FirebaseAuth.getInstance()
    )

    SettingsScreen(
        settingsManager = mockSettingsManager,
        authManager = mockAuthManager,
        errorLog = emptyList(),
        onDismiss = {}
    )
}
