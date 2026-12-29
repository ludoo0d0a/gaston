package fr.geoking.gaston

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.roundToInt
import fr.geoking.gaston.api.geocoding.GeocodedPlace
import fr.geoking.gaston.feature.settings.FirestoreSettingsSync
import fr.geoking.gaston.poi.EnergyFilterMode
import fr.geoking.gaston.poi.PoiMergeVersion
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.poi.sanitizeUserPoiProviderSelection
import fr.geoking.gaston.entitlements.DefaultEntitlements
import fr.geoking.gaston.entitlements.Plan
import fr.geoking.gaston.shared.network.NetworkSettings
import fr.geoking.gaston.ui.preferredOtherAmenityType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Whether national CSV/JSON dump providers may download on the current network. */
enum class BulkFileDownloadPolicy {
    /** Never download bulk files (use cache only). Default. */
    Never,
    /** Download bulk files only on Wi‑Fi. */
    WifiOnly,
    /** Allow bulk file downloads on any network. */
    Allowed,
}

enum class CarMapMode {
  /** Host Google map on Android Auto ([fr.geoking.gaston.auto.map.NativeMapPoiScreen]). */
    Native,
  /** Raster OSM / OpenFreeMap tiles on AA surface — frozen reference implementation. */
    Raster,
  /** MapLibre vector (OpenFreeMap) rendered by MapSnapshotter, blitted with Canvas (never EGL). */
    MapLibreMapSnapshotter,
  /** MapLibre GL: a real MapView in a VirtualDisplay whose output is the AA Surface. */
    MapLibreVirtualDisplay,
  /** MapLibre native engine bound directly to the AA Surface via EGL. Not implemented yet. */
    MapLibreEglDirect,
  /** Mapbox native Android Auto extension (experimental stub). */
    Mapbox,
  /** Offline Mapsforge `.map` on AA surface. */
    Mapsforge;

    /** Modes that can be picked and cycled through; unfinished / feature-flagged-off ones are hidden. */
    val isSelectable: Boolean
        get() = this != MapLibreEglDirect && this != Mapbox && isEnabledByFeatureFlag()

    fun next(): CarMapMode {
        var candidate = entries[(ordinal + 1) % entries.size]
        while (!candidate.isSelectable) {
            candidate = entries[(candidate.ordinal + 1) % entries.size]
        }
        return candidate
    }

    val requiresOfflineMapFile: Boolean
        get() = this == Mapsforge

    fun isEnabledByFeatureFlag(): Boolean = when (this) {
        Native -> FeatureFlag.AA_MAP_NATIVE
        Raster -> FeatureFlag.AA_MAP_RASTER
        MapLibreMapSnapshotter -> FeatureFlag.AA_MAP_MAPLIBRE_SNAPSHOTTER
        MapLibreVirtualDisplay -> FeatureFlag.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY
        MapLibreEglDirect -> FeatureFlag.AA_MAP_MAPLIBRE_EGL_DIRECT
        Mapbox -> FeatureFlag.AA_MAP_MAPBOX
        Mapsforge -> FeatureFlag.AA_MAP_MAPSFORGE
    }

    companion object {
        /** Stock production default when no override disables it. */
        val DEFAULT_PRODUCTION: CarMapMode = Mapsforge

        /** First mode still allowed by [FeatureFlag] (falls back to [DEFAULT_PRODUCTION]). */
        fun defaultEnabled(): CarMapMode =
            entries.firstOrNull { it.isSelectable } ?: DEFAULT_PRODUCTION

        /** Maps a persisted name (including removed/renamed modes) to a current mode. */
        fun fromStored(name: String?): CarMapMode = when (name) {
            null -> defaultEnabled()
            "MapLibre" -> MapLibreMapSnapshotter
            "MapLibrePresentation" -> MapLibreVirtualDisplay
            "MapLibreEgl" -> MapLibreEglDirect
            else -> entries.firstOrNull { it.name == name } ?: defaultEnabled()
        }.let { mode -> if (mode.isSelectable) mode else defaultEnabled() }
    }
}

enum class MapEngine {
    Google,
    MapLibre,
    Raster,
    Mapsforge;

    fun isEnabledByFeatureFlag(): Boolean = when (this) {
        Google -> FeatureFlag.PHONE_MAP_GOOGLE
        MapLibre -> FeatureFlag.PHONE_MAP_MAPLIBRE
        Raster -> FeatureFlag.PHONE_MAP_RASTER
        Mapsforge -> FeatureFlag.PHONE_MAP_MAPSFORGE
    }

    companion object {
        /** Stock production default when no override disables it. */
        val DEFAULT_PRODUCTION: MapEngine = MapLibre

        /** First engine still allowed by [FeatureFlag] (falls back to [DEFAULT_PRODUCTION]). */
        fun defaultEnabled(): MapEngine =
            entries.firstOrNull { it.isEnabledByFeatureFlag() } ?: DEFAULT_PRODUCTION
    }
}
enum class ThemeMode { System, Light, Dark }

/** Phone map basemap: streets / photo / hybrid / terrain (Google map types + MapLibre equivalents). */
enum class MapBaseView {
    Streets,
    Satellite,
    Hybrid,
    Terrain,
}

enum class MapTheme(val styleUrl: String, val rasterUrl: String, val isDark: Boolean) {
    Dark("https://tiles.openfreemap.org/styles/dark", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", true),
    Voyager("https://tiles.openfreemap.org/styles/bright", "https://a.tile.openstreetmap.fr/osmfr/{z}/{x}/{y}.png", false),
    Standard("https://tiles.openfreemap.org/styles/liberty", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", false),
    Positron("https://tiles.openfreemap.org/styles/positron", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", false),
    Fiord("https://tiles.openfreemap.org/styles/fiord", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", true),
    OsmFr("https://tiles.openfreemap.org/styles/bright", "https://a.tile.openstreetmap.fr/osmfr/{z}/{x}/{y}.png", false),
    Hot("https://tiles.openfreemap.org/styles/bright", "https://a.tile.openstreetmap.fr/hot/{z}/{x}/{y}.png", false),
    Bright("https://tiles.openfreemap.org/styles/bright", "https://a.tile.openstreetmap.fr/osmfr/{z}/{x}/{y}.png", false),
    Liberty("https://tiles.openfreemap.org/styles/liberty", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", false)
}

/** Energy/fuel types for map POI filter (multi-select). */
val DEFAULT_MAP_ENERGY_TYPES = emptySet<String>()

/** Type d'enseigne: "all", "major", "gms", "independant". */
const val DEFAULT_MAP_ENSEIGNE_TYPE = "all"

/** Power buckets for IRVE filter (kW). Empty = all. */
val DEFAULT_MAP_POWER_LEVELS = emptySet<Int>()

/** IRVE operator filter. Empty = all. */
val DEFAULT_MAP_IRVE_OPERATORS = emptySet<String>()

/** Brand filter. Empty = all. */
val DEFAULT_MAP_BRANDS = emptySet<String>()

/** Default EV range in km for route planning. */
const val DEFAULT_EV_RANGE_KM = 300

val PRELOADED_FAVORITES = listOf(
    GeocodedPlace("Paris", 48.8534, 2.3488),
    GeocodedPlace("London", 51.5085, -0.1257),
    GeocodedPlace("Rome", 41.8947, 12.4811),
    GeocodedPlace("Berlin", 52.5244, 13.4105),
    GeocodedPlace("Madrid", 40.4165, -3.7026),
    GeocodedPlace("Vienna", 48.2064, 16.3707),
    GeocodedPlace("Brussels", 50.8467, 4.3499),
    GeocodedPlace("Amsterdam", 52.3740, 4.8897),
    GeocodedPlace("Bern", 46.9481, 7.4474),
    GeocodedPlace("Luxembourg City", 49.6117, 6.1300),
    GeocodedPlace("Lisbon", 38.7169, -9.1399),
    GeocodedPlace("Oslo", 59.9127, 10.7461),
    GeocodedPlace("Stockholm", 59.3326, 18.0649),
    GeocodedPlace("Copenhagen", 55.6759, 12.5655),
    GeocodedPlace("Helsinki", 60.1692, 24.9402),
    GeocodedPlace("Dublin", 53.3331, -6.2489),
    GeocodedPlace("Athens", 37.9534, 23.7490),
    GeocodedPlace("Ljubljana", 46.0511, 14.5051),
    GeocodedPlace("Zagreb", 45.8144, 15.9780),
    GeocodedPlace("Bucharest", 44.4328, 26.1043),
    GeocodedPlace("Belgrade", 44.8176, 20.4633),
    GeocodedPlace("Chișinău", 47.0056, 28.8575),
    GeocodedPlace("Canberra", -35.2835, 149.1281),
    GeocodedPlace("Mexico City", 19.4273, -99.1419),
    GeocodedPlace("Buenos Aires", -34.6051, -58.4004),
    GeocodedPlace("Washington, D.C.", 38.8951, -77.0364),
    GeocodedPlace("New York", 40.7128, -74.0060),
    GeocodedPlace("Los Angeles", 34.0522, -118.2437),
    GeocodedPlace("Chicago", 41.8781, -87.6298),
    GeocodedPlace("Houston", 29.7604, -95.3698)
)

enum class FuelCard { None, Routex }

enum class PoiProviderSelectionMode { Manual, Auto }

data class AppSettings(
    /** App UI theme preference (affects phone surfaces and map styling). */
    val uiThemeMode: ThemeMode = ThemeMode.System,
    val vehicleBrand: String = "",
    val vehicleModel: String = "",
    val vehicleEnergy: String = "gas", // gas, electric, hybrid
    val vehicleGasTypes: Set<String> = DEFAULT_MAP_ENERGY_TYPES,
    val vehiclePowerLevels: Set<Int> = DEFAULT_MAP_POWER_LEVELS,
    val fuelCard: FuelCard = FuelCard.None,
    /** Shared "Ma voiture" garage (multi-vehicle). Active entry drives filter flat fields above. */
    val vehicles: List<UserVehicle> = emptyList(),
    val activeVehicleId: String = "",
    val useVehicleFilter: Boolean = false,
    /**
     * When [Auto], provider set is derived from current country (GPS / map position).
     * Default [Auto] so FR/LU get fuel + EV national feeds without manual picking.
     */
    val poiProviderSelectionMode: PoiProviderSelectionMode = PoiProviderSelectionMode.Auto,
    /** Manual fallback / unknown region: FR fuel + EV + Overpass (+ traffic overlays when flagged on). */
    val selectedPoiProviders: Set<PoiProviderType> = setOf(
        PoiProviderType.Etalab,
        PoiProviderType.DataGouvElec,
        PoiProviderType.Overpass,
        PoiProviderType.TipiBisonFute,
        PoiProviderType.TomTomTraffic,
        PoiProviderType.CitaTraffic,
    ),
    /**
     * Policy for bulk file providers (national CSV/JSON dumps).
     * Geo-filtered APIs (including Lufop) are unaffected.
     * Default [BulkFileDownloadPolicy.Never].
     */
    val bulkFileDownloadPolicy: BulkFileDownloadPolicy = BulkFileDownloadPolicy.Never,
    /** Default Hybrid so fuel + EV stations both appear on phone and AA maps. */
    val mapEnergyMode: EnergyFilterMode = EnergyFilterMode.Hybrid,
    val selectedMapEnergyTypes: Set<String> = DEFAULT_MAP_ENERGY_TYPES,
    val mapEnseigneType: String = DEFAULT_MAP_ENSEIGNE_TYPE,
    val mapBrands: Set<String> = DEFAULT_MAP_BRANDS,
    val selectedMapServices: Set<String> = emptySet(),
    val mapPowerLevels: Set<Int> = DEFAULT_MAP_POWER_LEVELS,
    val mapIrveOperators: Set<String> = DEFAULT_MAP_IRVE_OPERATORS,
    val selectedMapConnectorTypes: Set<String> = emptySet(),
    val mapTrafficEnabled: Boolean = false,
    /** Beep + TTS + HUN for nearby traffic incidents (AA dashboard toggle). */
    val trafficAlertEnabled: Boolean = false,
    val debugLoggingEnabled: Boolean = false,
    val disableCache: Boolean = false,
    val mapTileDebugEnabled: Boolean = false,
    val evRangeKm: Int = DEFAULT_EV_RANGE_KM,
    val evConsumptionKwhPer100km: Float? = null,
    val batteryCapacityKwh: Float? = null,
    val gasTankCapacityLiters: Float? = null,
    val gasConsumptionLper100km: Float? = null,
    val selectedOverpassAmenityTypes: Set<String> = emptySet(),
    /** Amenities to keep fetching in the background after the user leaves Other mode (cache warming). */
    val cacheWarmAmenityTypes: Set<String> = emptySet(),
    /**
     * Last amenity chip selection in Other mode (survives leaving Fuel/EV).
     * Used by [setOtherMode] with no argument to restore the previous category.
     */
    val lastOtherAmenityTypes: Set<String> = emptySet(),
    val phoneMapEngine: MapEngine = MapEngine.DEFAULT_PRODUCTION,
    val mapTheme: MapTheme = MapTheme.Voyager,
    val mapBaseView: MapBaseView = MapBaseView.Streets,
    val mapThemeMode: ThemeMode = ThemeMode.System,
    val vehicleType: VehicleType = VehicleType.Car,
    val carMapMode: CarMapMode = CarMapMode.DEFAULT_PRODUCTION,
    /** Absolute path to a local `.pmtiles` file (reserved for future offline MapLibre). Set manually on phone — never auto-downloaded. */
    val offlinePmtilesPath: String? = null,
    val offlineMapsforgePath: String? = null,
    val googleUserName: String? = null,
    val isLoggedIn: Boolean = false,
    val tollDataPath: String? = null,
    /** When true and GASTON_API_KEY is set, prefer Worker /v1/toll/estimate over local file. */
    val useBackendTollEstimate: Boolean = false,
    /** When true, fetch OSRM alternatives and compare toll vs duration. */
    val compareTollRouteVariants: Boolean = true,
    val routeHistory: List<GeocodedPlace> = emptyList(),
    val favoriteLocations: List<GeocodedPlace> = emptyList(),
    /** Last parked pin per garage vehicle ("remember my car"). Local + synced when present remotely. */
    val parkedPositions: List<ParkedVehiclePosition> = emptyList(),
    val isPremium: Boolean = false,
    /** Dev/test override: unlock premium features without a subscription. */
    val devSimulatePremium: Boolean = false,
    val devRawDetail: Boolean = false,
    val debugBarEnabled: Boolean = false,
    val networkFloatingBarEnabled: Boolean = false,
    val testAaMapSurfaceEnabled: Boolean = false,
    /**
     * AAC danger-zone / speed-camera alerts (beep + TTS + HUN) + radar layer.
     * Toggled from the AA dashboard header end actions (and map settings).
     * Loop also requires [BuildConfig.AAC_ALERTS_AVAILABLE] and is killed by
     * [BuildConfig.AAC_ALERTS_KILL_SWITCH]. Default off: no warning until opted in.
     */
    /** Automatically suggest/save parked vehicle position when Android Auto or car projection disconnects. */
    val autoParkOnAaDisconnectEnabled: Boolean = true,
    val radarWarningEnabled: Boolean = false,
    val radarWarningDistanceMeters: Int = 1000,
    val routeStationSearchRadiusMeters: Int = 2000,
    val filterOnlyHighwayStations: Boolean = false,
    val lastKnownLat: Double? = null,
    val lastKnownLon: Double? = null,
    val lastAcceptedDisclaimerVersion: Int = 0,
    val lastCountryCode: String? = null,
    val lastCountryName: String? = null,
    val lastOperatorName: String? = null,
    val lastIsConnected: Boolean = false,
    val lastIsRoaming: Boolean = false,
    val devModeOverride: Boolean? = null,
) {
    val hasPremiumFeatures: Boolean get() = isPremium || devSimulatePremium
    val isDevMode: Boolean get() = devModeOverride ?: (BuildConfig.DEBUG_DEV || devSimulatePremium || devRawDetail || debugBarEnabled)
}

/** Forces disabled [FeatureFlag] surfaces off and coerces map backends to production defaults. */
fun AppSettings.applyFeatureFlags(): AppSettings {
    var next = this
    if (!FeatureFlag.RADAR) {
        next = next.copy(
            radarWarningEnabled = false,
            selectedOverpassAmenityTypes = next.selectedOverpassAmenityTypes - "speed_camera",
            lastOtherAmenityTypes = next.lastOtherAmenityTypes - "speed_camera",
            selectedPoiProviders = next.selectedPoiProviders.filterNot { it.providesRadar }.toSet(),
        )
    }
    if (!FeatureFlag.TRAFFIC) {
        next = next.copy(mapTrafficEnabled = false, trafficAlertEnabled = false)
    }
    if (!FeatureFlag.METEO) {
        next = next.copy(
            selectedOverpassAmenityTypes = next.selectedOverpassAmenityTypes - "weather",
            cacheWarmAmenityTypes = next.cacheWarmAmenityTypes - "weather",
            lastOtherAmenityTypes = next.lastOtherAmenityTypes - "weather",
            selectedPoiProviders = next.selectedPoiProviders - PoiProviderType.OpenMeteoWeather,
        )
    }
    if (!FeatureFlag.PARKING) {
        next = next.copy(
            selectedOverpassAmenityTypes = next.selectedOverpassAmenityTypes - "parking",
            cacheWarmAmenityTypes = next.cacheWarmAmenityTypes - "parking",
            lastOtherAmenityTypes = next.lastOtherAmenityTypes - "parking",
        )
    }
    val phoneEngine = if (next.phoneMapEngine.isEnabledByFeatureFlag()) {
        next.phoneMapEngine
    } else {
        MapEngine.defaultEnabled()
    }
    val carMode = if (next.carMapMode.isSelectable) {
        next.carMapMode
    } else {
        CarMapMode.defaultEnabled()
    }
    return next.copy(phoneMapEngine = phoneEngine, carMapMode = carMode)
}

open class SettingsManager(
    context: Context,
    private val firestoreSync: FirestoreSettingsSync? = null
) : NetworkSettings {
    // Keep legacy name so existing installs keep settings.
    private val prefs: SharedPreferences = context.getSharedPreferences("voice_ai_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _settings = MutableStateFlow(loadSettings())
    open val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val entitlements = DefaultEntitlements(
        if (_settings.value.hasPremiumFeatures) Plan.PREMIUM else Plan.FREE
    )

    fun triggerPullAndMerge() {
        scope.launch {
            val remoteMerged = firestoreSync?.downloadAndMerge(_settings.value)
            if (remoteMerged != null && remoteMerged != _settings.value) {
                saveSettingsInternal(remoteMerged, upload = false)
            }
        }
    }

    private fun loadSettings(): AppSettings {
        val routeHistoryJson = prefs.getString("route_history", null)
        val routeHistory = try {
            if (routeHistoryJson.isNullOrBlank()) emptyList() else Json.decodeFromString<List<GeocodedPlace>>(routeHistoryJson)
        } catch (_: Exception) {
            emptyList()
        }

        val parkedPositions = run {
            val json = prefs.getString("parked_positions", null)
            try {
                if (json.isNullOrBlank()) emptyList()
                else Json.decodeFromString<List<ParkedVehiclePosition>>(json)
            } catch (_: Exception) {
                emptyList()
            }
        }

        val favoriteLocations = run {
            val storedJson = prefs.getString("favorite_locations", null)
            val stored = try {
                if (storedJson.isNullOrBlank()) emptyList() else Json.decodeFromString<List<GeocodedPlace>>(storedJson)
            } catch (_: Exception) {
                emptyList()
            }

            if (!prefs.getBoolean("favorites_preloaded_v1", false)) {
                val preloaded = PRELOADED_FAVORITES
                val merged = (stored + preloaded).distinctBy { "${it.latitude},${it.longitude}" }
                prefs.edit()
                    .putBoolean("favorites_preloaded_v1", true)
                    .putString("favorite_locations", Json.encodeToString(merged))
                    .apply()
                merged
            } else {
                stored
            }
        }

        val selectedProviders = run {
            val stored = prefs.getStringSet("poi_providers", null)?.mapNotNull { name ->
                if (name == "DataGouv" || name == "DataGouvPrixQuotidien") {
                    PoiProviderType.Etalab
                } else {
                    try { PoiProviderType.valueOf(name) } catch (_: Exception) { null }
                }
            }?.toSet()
            val base = (stored ?: setOf(
                PoiProviderType.Etalab,
                PoiProviderType.DataGouvElec,
                PoiProviderType.Overpass,
                PoiProviderType.TipiBisonFute,
                PoiProviderType.TomTomTraffic,
                PoiProviderType.CitaTraffic,
            ))
                .sanitizeUserPoiProviderSelection()
            // Older builds merged Overpass at runtime without persisting it; keep that once in prefs.
            var migrated = if (!prefs.getBoolean("poi_providers_overpass_migrated_v1", false)) {
                val merged = base + PoiProviderType.Overpass
                prefs.edit()
                    .putBoolean("poi_providers_overpass_migrated_v1", true)
                    .putStringSet("poi_providers", merged.map { it.name }.toSet())
                    .apply()
                merged
            } else {
                base
            }
            // Enable Tipi + TomTom + CITA traffic overlays (selectable in Settings → Sources).
            if (!prefs.getBoolean("poi_providers_traffic_migrated_v1", false)) {
                migrated = migrated +
                    PoiProviderType.TipiBisonFute +
                    PoiProviderType.TomTomTraffic +
                    PoiProviderType.CitaTraffic
                prefs.edit()
                    .putBoolean("poi_providers_traffic_migrated_v1", true)
                    .putStringSet("poi_providers", migrated.map { it.name }.toSet())
                    .apply()
            } else if (!prefs.getBoolean("poi_providers_cita_traffic_migrated_v1", false)) {
                migrated = migrated + PoiProviderType.CitaTraffic
                prefs.edit()
                    .putBoolean("poi_providers_cita_traffic_migrated_v1", true)
                    .putStringSet("poi_providers", migrated.map { it.name }.toSet())
                    .apply()
            }
            migrated
        }

        fun readIntSet(key: String, fallback: Set<Int>): Set<Int> =
            prefs.getStringSet(key, null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: fallback

        val phoneMapEngine = try {
            MapEngine.valueOf(
                prefs.getString("phone_map_engine", MapEngine.DEFAULT_PRODUCTION.name)
                    ?: MapEngine.DEFAULT_PRODUCTION.name,
            )
        } catch (_: Exception) {
            MapEngine.defaultEnabled()
        }.let { engine -> if (engine.isEnabledByFeatureFlag()) engine else MapEngine.defaultEnabled() }

        val mapTheme = try {
            MapTheme.valueOf(prefs.getString("map_theme", MapTheme.Voyager.name) ?: MapTheme.Voyager.name)
        } catch (_: Exception) { MapTheme.Voyager }

        val mapBaseView = try {
            MapBaseView.valueOf(prefs.getString("map_base_view", MapBaseView.Streets.name) ?: MapBaseView.Streets.name)
        } catch (_: Exception) { MapBaseView.Streets }

        val carMapMode = CarMapMode.fromStored(
            prefs.getString("car_map_mode", CarMapMode.DEFAULT_PRODUCTION.name),
        )
        val offlinePmtilesPath = prefs.getString("offline_pmtiles_path", null)?.takeIf { it.isNotBlank() }
        val offlineMapsforgePath = prefs.getString("offline_mapsforge_path", null)?.takeIf { it.isNotBlank() }

        val vehicleType = try {
            VehicleType.valueOf(prefs.getString("vehicle_type", VehicleType.Car.name) ?: VehicleType.Car.name)
        } catch (_: Exception) { VehicleType.Car }

        val fuelCard = try {
            FuelCard.valueOf(prefs.getString("fuel_card", FuelCard.None.name) ?: FuelCard.None.name)
        } catch (_: Exception) { FuelCard.None }

        val vehicles = run {
            val json = prefs.getString("user_vehicles", null)
            try {
                if (json.isNullOrBlank()) emptyList()
                else Json.decodeFromString<List<UserVehicle>>(json)
            } catch (_: Exception) {
                emptyList()
            }
        }
        val activeVehicleId = prefs.getString("active_vehicle_id", null)
            ?.takeIf { id -> vehicles.any { it.id == id } }
            ?: vehicles.firstOrNull()?.id
            ?: ""

        val poiProviderSelectionMode = try {
            PoiProviderSelectionMode.valueOf(
                prefs.getString("poi_provider_selection_mode", PoiProviderSelectionMode.Auto.name)
                    ?: PoiProviderSelectionMode.Auto.name
            )
        } catch (_: Exception) { PoiProviderSelectionMode.Auto }

        val uiThemeMode = try {
            ThemeMode.valueOf(prefs.getString("ui_theme_mode", ThemeMode.System.name) ?: ThemeMode.System.name)
        } catch (_: Exception) { ThemeMode.System }

        val mapThemeMode = try {
            ThemeMode.valueOf(prefs.getString("map_theme_mode", ThemeMode.System.name) ?: ThemeMode.System.name)
        } catch (_: Exception) { ThemeMode.System }

        val selectedMapEnergyTypes = prefs.getStringSet("map_energy_types", null)?.toSet() ?: DEFAULT_MAP_ENERGY_TYPES

        val mapEnergyMode = try {
            val stored = prefs.getString("map_energy_mode", null)
            if (stored != null) {
                EnergyFilterMode.valueOf(stored)
            } else if (selectedMapEnergyTypes.isEmpty()) {
                // Fresh install / no legacy chips: show fuel + EV by default.
                EnergyFilterMode.Hybrid
            } else {
                // Infer from legacy selectedMapEnergyTypes
                val hasElectric = selectedMapEnergyTypes.contains("electric")
                val hasFuel = selectedMapEnergyTypes.any { it != "electric" }
                when {
                    hasElectric && hasFuel -> EnergyFilterMode.Hybrid
                    hasElectric -> EnergyFilterMode.Electric
                    else -> EnergyFilterMode.Fuel
                }
            }
        } catch (_: Exception) { EnergyFilterMode.Hybrid }

        val useVehicleFilter = prefs.getBoolean("use_vehicle_filter", false)

        // One-shot: previous stock defaults were Fuel + Manual (EV hidden; LU under-served).
        // Upgrade untouched stock installs to Hybrid + Auto so FR/LU show fuel + EV.
        var resolvedEnergyMode = mapEnergyMode
        var resolvedProviderMode = poiProviderSelectionMode
        var resolvedProviders = selectedProviders
        if (!prefs.getBoolean("default_fuel_and_ev_stations_v1", false)) {
            val stillStockFuelManual =
                mapEnergyMode == EnergyFilterMode.Fuel &&
                    selectedMapEnergyTypes.isEmpty() &&
                    !useVehicleFilter &&
                    poiProviderSelectionMode == PoiProviderSelectionMode.Manual
            if (stillStockFuelManual) {
                resolvedEnergyMode = EnergyFilterMode.Hybrid
                resolvedProviderMode = PoiProviderSelectionMode.Auto
                resolvedProviders = (selectedProviders + PoiProviderType.DataGouvElec)
                    .sanitizeUserPoiProviderSelection()
            }
            prefs.edit()
                .putBoolean("default_fuel_and_ev_stations_v1", true)
                .putString("map_energy_mode", resolvedEnergyMode.name)
                .putString("poi_provider_selection_mode", resolvedProviderMode.name)
                .putStringSet("poi_providers", resolvedProviders.map { it.name }.toSet())
                .apply()
        }

        return AppSettings(
            uiThemeMode = uiThemeMode,
            vehicleBrand = prefs.getString("vehicle_brand", "") ?: "",
            vehicleModel = prefs.getString("vehicle_model", "") ?: "",
            vehicleEnergy = prefs.getString("vehicle_energy", "gas") ?: "gas",
            vehicleGasTypes = prefs.getStringSet("vehicle_gas_types", null)?.toSet() ?: DEFAULT_MAP_ENERGY_TYPES,
            vehiclePowerLevels = readIntSet("vehicle_power_levels", DEFAULT_MAP_POWER_LEVELS),
            fuelCard = fuelCard,
            vehicles = vehicles,
            activeVehicleId = activeVehicleId,
            useVehicleFilter = useVehicleFilter,
            poiProviderSelectionMode = resolvedProviderMode,
            selectedPoiProviders = resolvedProviders,
            bulkFileDownloadPolicy = SettingsManager.readBulkFileDownloadPolicy(prefs),
            mapEnergyMode = resolvedEnergyMode,
            selectedMapEnergyTypes = selectedMapEnergyTypes,
            mapEnseigneType = prefs.getString("map_enseigne_type", DEFAULT_MAP_ENSEIGNE_TYPE) ?: DEFAULT_MAP_ENSEIGNE_TYPE,
            mapBrands = prefs.getStringSet("map_brands", null)?.toSet() ?: DEFAULT_MAP_BRANDS,
            selectedMapServices = prefs.getStringSet("map_services", null)?.toSet() ?: emptySet(),
            mapPowerLevels = readIntSet("map_power_levels", DEFAULT_MAP_POWER_LEVELS),
            mapIrveOperators = prefs.getStringSet("map_irve_operators", null)?.toSet() ?: DEFAULT_MAP_IRVE_OPERATORS,
            selectedMapConnectorTypes = prefs.getStringSet("map_connector_types", null)?.toSet() ?: emptySet(),
            mapTrafficEnabled = prefs.getBoolean("map_traffic_enabled", false),
            trafficAlertEnabled = prefs.getBoolean("traffic_alert_enabled", false),
            debugLoggingEnabled = prefs.getBoolean("debug_logging_enabled", false),
            disableCache = prefs.getBoolean("disable_cache", false),
            mapTileDebugEnabled = prefs.getBoolean("map_tile_debug_enabled", false),
            evRangeKm = prefs.getInt("ev_range_km", DEFAULT_EV_RANGE_KM),
            evConsumptionKwhPer100km = sanitizeConsumption(prefs.getString("ev_consumption_kwh_per_100km", null)?.toFloatOrNull()),
            batteryCapacityKwh = prefs.getString("battery_capacity_kwh", null)?.toFloatOrNull(),
            gasTankCapacityLiters = prefs.getString("gas_tank_capacity_liters", null)?.toFloatOrNull(),
            gasConsumptionLper100km = sanitizeConsumption(prefs.getString("gas_consumption_l_per_100km", null)?.toFloatOrNull()),
            selectedOverpassAmenityTypes = prefs.getStringSet("overpass_amenity_types", null)?.toSet()
                ?: emptySet(),
            cacheWarmAmenityTypes = prefs.getStringSet("cache_warm_amenity_types", null)?.toSet()
                ?: emptySet(),
            lastOtherAmenityTypes = prefs.getStringSet("last_other_amenity_types", null)?.toSet()
                ?: emptySet(),
            phoneMapEngine = phoneMapEngine,
            mapTheme = mapTheme,
            mapBaseView = mapBaseView,
            mapThemeMode = mapThemeMode,
            vehicleType = vehicleType,
            carMapMode = carMapMode,
            googleUserName = prefs.getString("google_user_name", null),
            isLoggedIn = prefs.getBoolean("is_logged_in", false),
            tollDataPath = prefs.getString("toll_data_path", null),
            useBackendTollEstimate = prefs.getBoolean("use_backend_toll_estimate", false),
            compareTollRouteVariants = prefs.getBoolean("compare_toll_route_variants", true),
            routeHistory = routeHistory,
            favoriteLocations = favoriteLocations,
            parkedPositions = parkedPositions,
            isPremium = prefs.getBoolean("is_premium", false),
            devSimulatePremium = prefs.getBoolean("dev_simulate_premium", false),
            devRawDetail = prefs.getBoolean("dev_raw_detail", false),
            debugBarEnabled = prefs.getBoolean("debug_bar_enabled", false),
            networkFloatingBarEnabled = prefs.getBoolean("network_floating_bar_enabled", false),
            testAaMapSurfaceEnabled = prefs.getBoolean("test_aa_map_surface_enabled", false),
            autoParkOnAaDisconnectEnabled = prefs.getBoolean("auto_park_on_aa_disconnect_enabled", true),
            radarWarningEnabled = prefs.getBoolean("radar_warning_enabled", false),
            radarWarningDistanceMeters = prefs.getInt("radar_warning_distance_m", 1000),
            routeStationSearchRadiusMeters = prefs.getInt("route_station_radius_m", 2000),
            filterOnlyHighwayStations = prefs.getBoolean("filter_only_highway", false),
            lastKnownLat = prefs.getString("last_known_lat", null)?.toDoubleOrNull(),
            lastKnownLon = prefs.getString("last_known_lon", null)?.toDoubleOrNull(),
            lastAcceptedDisclaimerVersion = prefs.getInt("last_accepted_disclaimer_version", 0),
            lastCountryCode = prefs.getString("last_country_code", null),
            lastCountryName = prefs.getString("last_country_name", null),
            lastOperatorName = prefs.getString("last_operator_name", null),
            lastIsConnected = prefs.getBoolean("last_is_connected", false),
            lastIsRoaming = prefs.getBoolean("last_is_roaming", false),
            offlinePmtilesPath = offlinePmtilesPath,
            offlineMapsforgePath = offlineMapsforgePath,
        ).ensureVehicleGarageConsistent().applyFeatureFlags()
    }

    /** True when merge/brand rules advanced past the version stored on disk. */
    open fun needsPoiMergeVersionBump(current: Int = PoiMergeVersion.CURRENT): Boolean =
        prefs.getInt(PoiMergeVersion.PREFS_KEY, 0) != current

    /** Persist [current] after Room/memory caches were cleared for a merge-version bump. */
    open fun markPoiMergeVersionCurrent(current: Int = PoiMergeVersion.CURRENT) {
        prefs.edit().putInt(PoiMergeVersion.PREFS_KEY, current).apply()
    }

    open fun saveSettings(settings: AppSettings) {
        saveSettingsInternal(settings, upload = true)
    }

    open fun saveSettingsWithThemeCheck(settings: AppSettings) {
        // Kept for compatibility with existing UI calls.
        saveSettings(settings)
    }

    private fun saveSettingsInternal(settings: AppSettings, upload: Boolean) {
        val withGarage = settings.ensureVehicleGarageConsistent()
        val sanitizedVehicles = withGarage.vehicles.map { vehicle ->
            vehicle.copy(
                evConsumptionKwhPer100km = sanitizeConsumption(vehicle.evConsumptionKwhPer100km),
                gasConsumptionLper100km = sanitizeConsumption(vehicle.gasConsumptionLper100km),
            )
        }
        val active = sanitizedVehicles.firstOrNull { it.id == withGarage.activeVehicleId }
            ?: sanitizedVehicles.firstOrNull()
        val sanitizedBase = if (active != null) {
            withGarage.copy(vehicles = sanitizedVehicles).withFlatFieldsFrom(active)
        } else {
            withGarage.copy(
                vehicles = sanitizedVehicles,
                evConsumptionKwhPer100km = sanitizeConsumption(withGarage.evConsumptionKwhPer100km),
                gasConsumptionLper100km = sanitizeConsumption(withGarage.gasConsumptionLper100km),
            )
        }
        val sanitized = sanitizedBase.applyFeatureFlags()
        _settings.value = sanitized

        val newPlan = if (sanitized.hasPremiumFeatures) Plan.PREMIUM else Plan.FREE
        if (entitlements.plan.value != newPlan) {
            entitlements.setPlan(newPlan)
        }

        prefs.edit()
            .putString("ui_theme_mode", sanitized.uiThemeMode.name)
            .putString("map_theme_mode", sanitized.mapThemeMode.name)
            .putString("vehicle_brand", sanitized.vehicleBrand)
            .putString("vehicle_model", sanitized.vehicleModel)
            .putString("vehicle_energy", sanitized.vehicleEnergy)
            .putStringSet("vehicle_gas_types", sanitized.vehicleGasTypes)
            .putStringSet("vehicle_power_levels", sanitized.vehiclePowerLevels.map { it.toString() }.toSet())
            .putString("fuel_card", sanitized.fuelCard.name)
            .putString("user_vehicles", Json.encodeToString(sanitized.vehicles))
            .putString("active_vehicle_id", sanitized.activeVehicleId)
            .putBoolean("use_vehicle_filter", sanitized.useVehicleFilter)
            .putString("poi_provider_selection_mode", settings.poiProviderSelectionMode.name)
            .putStringSet("poi_providers", settings.selectedPoiProviders.map { it.name }.toSet())
            .putString("bulk_file_download_policy", sanitized.bulkFileDownloadPolicy.name)
            .remove("bulk_file_downloads_wifi_only")
            .putString("map_energy_mode", settings.mapEnergyMode.name)
            .putStringSet("map_energy_types", settings.selectedMapEnergyTypes)
            .putString("map_enseigne_type", settings.mapEnseigneType)
            .putStringSet("map_brands", settings.mapBrands)
            .putStringSet("map_services", settings.selectedMapServices)
            .putStringSet("map_power_levels", settings.mapPowerLevels.map { it.toString() }.toSet())
            .putStringSet("map_irve_operators", settings.mapIrveOperators)
            .putStringSet("map_connector_types", settings.selectedMapConnectorTypes)
            .putBoolean("map_traffic_enabled", settings.mapTrafficEnabled)
            .putBoolean("traffic_alert_enabled", settings.trafficAlertEnabled)
            .putBoolean("debug_logging_enabled", settings.debugLoggingEnabled)
            .putBoolean("disable_cache", settings.disableCache)
            .putBoolean("map_tile_debug_enabled", settings.mapTileDebugEnabled)
            .putInt("ev_range_km", sanitized.evRangeKm)
            .putString("ev_consumption_kwh_per_100km", sanitized.evConsumptionKwhPer100km?.toString())
            .putString("battery_capacity_kwh", sanitized.batteryCapacityKwh?.toString())
            .putString("gas_tank_capacity_liters", sanitized.gasTankCapacityLiters?.toString())
            .putString("gas_consumption_l_per_100km", sanitized.gasConsumptionLper100km?.toString())
            .putStringSet("overpass_amenity_types", settings.selectedOverpassAmenityTypes)
            .putStringSet("cache_warm_amenity_types", settings.cacheWarmAmenityTypes)
            .putStringSet("last_other_amenity_types", settings.lastOtherAmenityTypes)
            .putString("phone_map_engine", settings.phoneMapEngine.name)
            .putString("map_theme", settings.mapTheme.name)
            .putString("map_base_view", settings.mapBaseView.name)
            .putString("vehicle_type", settings.vehicleType.name)
            .putString("car_map_mode", settings.carMapMode.name)
            .putString("offline_pmtiles_path", settings.offlinePmtilesPath)
            .putString("offline_mapsforge_path", settings.offlineMapsforgePath)
            .putString("google_user_name", sanitized.googleUserName)
            .putBoolean("is_logged_in", sanitized.isLoggedIn)
            .putString("toll_data_path", sanitized.tollDataPath)
            .putBoolean("use_backend_toll_estimate", sanitized.useBackendTollEstimate)
            .putBoolean("compare_toll_route_variants", sanitized.compareTollRouteVariants)
            .putString("route_history", Json.encodeToString(sanitized.routeHistory))
            .putString("favorite_locations", Json.encodeToString(sanitized.favoriteLocations))
            .putString("parked_positions", Json.encodeToString(sanitized.parkedPositions))
            .putBoolean("is_premium", sanitized.isPremium)
            .putBoolean("dev_simulate_premium", sanitized.devSimulatePremium)
            .putBoolean("dev_raw_detail", sanitized.devRawDetail)
            .putBoolean("debug_bar_enabled", sanitized.debugBarEnabled)
            .putBoolean("network_floating_bar_enabled", sanitized.networkFloatingBarEnabled)
            .putBoolean("test_aa_map_surface_enabled", sanitized.testAaMapSurfaceEnabled)
            .putBoolean("auto_park_on_aa_disconnect_enabled", sanitized.autoParkOnAaDisconnectEnabled)
            .putBoolean("radar_warning_enabled", sanitized.radarWarningEnabled)
            .putInt("radar_warning_distance_m", sanitized.radarWarningDistanceMeters)
            .putInt("route_station_radius_m", sanitized.routeStationSearchRadiusMeters)
            .putBoolean("filter_only_highway", sanitized.filterOnlyHighwayStations)
            .putString("last_known_lat", sanitized.lastKnownLat?.toString())
            .putString("last_known_lon", sanitized.lastKnownLon?.toString())
            .putInt("last_accepted_disclaimer_version", sanitized.lastAcceptedDisclaimerVersion)
            .putString("last_country_code", sanitized.lastCountryCode)
            .putString("last_country_name", sanitized.lastCountryName)
            .putString("last_operator_name", sanitized.lastOperatorName)
            .putBoolean("last_is_connected", sanitized.lastIsConnected)
            .putBoolean("last_is_roaming", sanitized.lastIsRoaming)
            .apply()

        if (upload) {
            scope.launch { firestoreSync?.uploadSettings(sanitized) }
        }
    }

    // Convenience setters used across phone + Android Auto screens
    open fun setPoiProviderSelectionMode(mode: PoiProviderSelectionMode) {
        saveSettings(_settings.value.copy(poiProviderSelectionMode = mode))
    }

    open fun setPoiProviderTypes(types: Set<PoiProviderType>) {
        saveSettings(_settings.value.copy(selectedPoiProviders = types.sanitizeUserPoiProviderSelection()))
    }

    open fun setBulkFileDownloadPolicy(policy: BulkFileDownloadPolicy) {
        saveSettings(_settings.value.copy(bulkFileDownloadPolicy = policy))
    }

    @Deprecated("Use setBulkFileDownloadPolicy", ReplaceWith("setBulkFileDownloadPolicy(if (enabled) BulkFileDownloadPolicy.WifiOnly else BulkFileDownloadPolicy.Allowed)"))
    open fun setBulkFileDownloadsWifiOnly(enabled: Boolean) {
        setBulkFileDownloadPolicy(
            if (enabled) BulkFileDownloadPolicy.WifiOnly else BulkFileDownloadPolicy.Allowed,
        )
    }

    open fun setUseVehicleFilter(enabled: Boolean) {
        saveSettings(_settings.value.copy(useVehicleFilter = enabled))
    }

    open fun setPhoneMapEngine(engine: MapEngine) {
        if (!engine.isEnabledByFeatureFlag()) return
        saveSettings(_settings.value.copy(phoneMapEngine = engine))
    }

    open fun setCarMapMode(mode: CarMapMode) {
        if (!mode.isSelectable) return
        saveSettings(_settings.value.copy(carMapMode = mode))
    }

    open fun setOfflinePmtilesPath(path: String?) {
        saveSettings(_settings.value.copy(offlinePmtilesPath = path?.takeIf { it.isNotBlank() }))
    }

    open fun setOfflineMapsforgePath(path: String?) {
        saveSettings(_settings.value.copy(offlineMapsforgePath = path?.takeIf { it.isNotBlank() }))
    }

    open fun setMapTheme(theme: MapTheme) {
        saveSettings(_settings.value.copy(mapTheme = theme))
    }

    open fun setMapBaseView(view: MapBaseView) {
        saveSettings(_settings.value.copy(mapBaseView = view))
    }

    open fun setMapTrafficEnabled(enabled: Boolean) {
        if (enabled && !FeatureFlag.TRAFFIC) return
        saveSettings(_settings.value.copy(mapTrafficEnabled = enabled))
    }

    open fun setTrafficAlertEnabled(enabled: Boolean) {
        if (enabled && !FeatureFlag.TRAFFIC) return
        saveSettings(_settings.value.copy(trafficAlertEnabled = enabled))
    }

    /**
     * AA detection toggle: traffic map layer + approach alerts together.
     * When off (and meteo/radar also off), no traffic warning/alert fires.
     */
    open fun setTrafficDetectionEnabled(enabled: Boolean) {
        if (enabled && !FeatureFlag.TRAFFIC) return
        saveSettings(
            _settings.value.copy(
                mapTrafficEnabled = enabled,
                trafficAlertEnabled = enabled,
            )
        )
    }

    /**
     * AA detection toggle: weather / RainViewer layer (Open-Meteo POIs).
     * Non-destructive: keeps current energy/search mode; only adds/removes weather.
     */
    open fun setMeteoDetectionEnabled(enabled: Boolean) {
        if (enabled && !FeatureFlag.METEO) return
        val current = _settings.value
        val types = if (enabled) {
            current.selectedOverpassAmenityTypes + "weather"
        } else {
            current.selectedOverpassAmenityTypes - "weather"
        }
        val providers = if (enabled) {
            current.selectedPoiProviders + PoiProviderType.OpenMeteoWeather
        } else {
            current.selectedPoiProviders - PoiProviderType.OpenMeteoWeather
        }
        saveSettings(
            current.copy(
                selectedOverpassAmenityTypes = types,
                selectedPoiProviders = providers,
                cacheWarmAmenityTypes = (current.cacheWarmAmenityTypes + types) - "weather",
            )
        )
    }

    /**
     * AA detection toggle: radar / danger-zone layer + alerts together.
     * Non-destructive: keeps current energy/search mode; only adds/removes radar amenities.
     */
    open fun setRadarDetectionEnabled(enabled: Boolean) {
        if (enabled && !FeatureFlag.RADAR) return
        val current = _settings.value
        val types = if (enabled) {
            current.selectedOverpassAmenityTypes + "speed_camera"
        } else {
            current.selectedOverpassAmenityTypes - "speed_camera"
        }
        val providers = current.selectedPoiProviders.toMutableSet()
        if (enabled) {
            providers += PoiProviderType.LufopOpenSpeedCam
            providers += PoiProviderType.LuxembourgRadars
        } else if ("speed_camera" !in types) {
            // Drop dedicated radar feeds when radar detection is off.
            providers -= PoiProviderType.LufopOpenSpeedCam
            providers -= PoiProviderType.LuxembourgRadars
        }
        saveSettings(
            current.copy(
                radarWarningEnabled = enabled,
                selectedOverpassAmenityTypes = types,
                selectedPoiProviders = providers,
                cacheWarmAmenityTypes = current.cacheWarmAmenityTypes + types,
            )
        )
    }

    open fun setDisableCache(disabled: Boolean) {
        saveSettings(_settings.value.copy(disableCache = disabled))
    }

    open fun setMapTileDebugEnabled(enabled: Boolean) {
        saveSettings(_settings.value.copy(mapTileDebugEnabled = enabled))
    }

    open fun setSelectedMapEnergyTypes(types: Set<String>) {
        val filtered = types.filter { it != "electric" }.toSet()
        val currentMode = _settings.value.mapEnergyMode
        val nextMode = if (currentMode == EnergyFilterMode.Electric) EnergyFilterMode.Fuel else currentMode
        saveSettings(_settings.value.copy(
            selectedMapEnergyTypes = filtered,
            mapEnergyMode = nextMode,
            useVehicleFilter = false
        ))
    }

    // Backwards-compatible name used by various UI screens
    open fun setMapEnergyTypes(types: Set<String>) = setSelectedMapEnergyTypes(types)

    open fun setEnergyFilterMode(mode: EnergyFilterMode) {
        val current = _settings.value
        val leavingOther = current.isOtherModeActive()
        saveSettings(
            current.copy(
                useVehicleFilter = false,
                poiProviderSelectionMode = if (leavingOther) {
                    PoiProviderSelectionMode.Auto
                } else {
                    current.poiProviderSelectionMode
                },
                mapEnergyMode = mode,
                selectedOverpassAmenityTypes = if (leavingOther) emptySet() else current.selectedOverpassAmenityTypes,
                cacheWarmAmenityTypes = if (leavingOther) {
                    (current.cacheWarmAmenityTypes + current.selectedOverpassAmenityTypes) - "weather"
                } else {
                    current.cacheWarmAmenityTypes - "weather"
                },
                lastOtherAmenityTypes = if (leavingOther && current.selectedOverpassAmenityTypes.isNotEmpty()) {
                    current.selectedOverpassAmenityTypes
                } else {
                    current.lastOtherAmenityTypes
                },
            )
        )
    }

    open fun setMyVehicleMode() {
        val current = _settings.value
        val leavingOther = current.isOtherModeActive()
        saveSettings(
            current.copy(
                useVehicleFilter = true,
                poiProviderSelectionMode = if (leavingOther) {
                    PoiProviderSelectionMode.Auto
                } else {
                    current.poiProviderSelectionMode
                },
                selectedOverpassAmenityTypes = if (leavingOther) emptySet() else current.selectedOverpassAmenityTypes,
                cacheWarmAmenityTypes = if (leavingOther) {
                    (current.cacheWarmAmenityTypes + current.selectedOverpassAmenityTypes) - "weather"
                } else {
                    current.cacheWarmAmenityTypes - "weather"
                },
                lastOtherAmenityTypes = if (leavingOther && current.selectedOverpassAmenityTypes.isNotEmpty()) {
                    current.selectedOverpassAmenityTypes
                } else {
                    current.lastOtherAmenityTypes
                },
            )
        )
    }

    /**
     * Enter Other (Lieux) mode with [amenityType], or with a resolved default when null.
     *
     * No-arg / null always enters Other: restores the last allowed amenity from
     * [AppSettings.selectedOverpassAmenityTypes] or [AppSettings.cacheWarmAmenityTypes],
     * else the first allowed non-radar, non-weather chip from [overpassAmenityOptionsForUi].
     * Explicit requests for a FeatureFlag-gated category still no-op when that flag is off.
     */
    open fun setOtherMode(amenityType: String? = null) {
        val current = _settings.value
        val resolved = if (amenityType == null) {
            preferredOtherAmenityType(
                selected = current.selectedOverpassAmenityTypes,
                lastOther = current.lastOtherAmenityTypes,
                cacheWarm = current.cacheWarmAmenityTypes,
            )
        } else {
            if (amenityType == "speed_camera" && !FeatureFlag.RADAR) return
            if (amenityType == "weather" && !FeatureFlag.METEO) return
            if (amenityType == "parking" && !FeatureFlag.PARKING) return
            amenityType
        }
        // Radar uses Lufop / Luxembourg (+ R2 tiles) only — do not select Overpass for
        // speed_camera or highway=speed_camera quota storms fire on every map open.
        val providers = when (resolved) {
            "speed_camera" -> setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.LuxembourgRadars,
            )
            "weather" -> setOf(PoiProviderType.OpenMeteoWeather)
            else -> setOf(PoiProviderType.Overpass)
        }
        saveSettings(
            current.copy(
                useVehicleFilter = false,
                poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
                selectedPoiProviders = providers,
                selectedOverpassAmenityTypes = setOf(resolved),
                cacheWarmAmenityTypes = (current.cacheWarmAmenityTypes + resolved) - "weather",
                lastOtherAmenityTypes = setOf(resolved),
                // Exclusive amenity view: hide traffic event markers.
                mapTrafficEnabled = false,
            )
        )
    }

    /**
     * Lieux → Trafic: show traffic event markers only (no fuel/EV/amenity POIs).
     * Uses Other mode with an empty amenity set so [StationMapFilters] drops all POIs.
     */
    open fun setTrafficMode() {
        if (!FeatureFlag.TRAFFIC) return
        val current = _settings.value
        val trafficProviders = current.selectedPoiProviders
            .filter { it.providesTraffic }
            .toSet()
            .ifEmpty {
                setOf(
                    PoiProviderType.TipiBisonFute,
                    PoiProviderType.TomTomTraffic,
                    PoiProviderType.CitaTraffic,
                )
            }
        saveSettings(
            current.copy(
                useVehicleFilter = false,
                poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
                // Overpass + empty amenities hides station POIs; keep selected traffic overlays.
                selectedPoiProviders = trafficProviders + PoiProviderType.Overpass,
                selectedOverpassAmenityTypes = emptySet(),
                mapTrafficEnabled = true,
            )
        )
    }

    /**
     * AA dashboard "Ouvrir la carte" when radar and/or traffic toggles are on:
     * exclusive Other-mode map showing only those layers (menu lists mixed POIs by distance).
     * No-op when neither toggle is enabled (caller opens a plain map instead).
     */
    open fun prepareDetectionLayersMapMode() {
        val current = _settings.value
        val radar = current.radarWarningEnabled
        val traffic = current.mapTrafficEnabled || current.trafficAlertEnabled
        if (!radar && !traffic) return

        val types = linkedSetOf<String>()
        val providers = linkedSetOf<PoiProviderType>()
        if (radar) {
            types += "speed_camera"
            providers += PoiProviderType.LufopOpenSpeedCam
            providers += PoiProviderType.LuxembourgRadars
        }
        if (traffic) {
            val trafficProviders = current.selectedPoiProviders
                .filter { it.providesTraffic }
                .toSet()
                .ifEmpty {
                    setOf(
                        PoiProviderType.TipiBisonFute,
                        PoiProviderType.TomTomTraffic,
                        PoiProviderType.CitaTraffic,
                    )
                }
            providers += trafficProviders
            providers += PoiProviderType.Overpass
        }

        saveSettings(
            current.copy(
                useVehicleFilter = false,
                poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
                selectedPoiProviders = providers,
                selectedOverpassAmenityTypes = types,
                cacheWarmAmenityTypes = current.cacheWarmAmenityTypes + types,
                mapTrafficEnabled = traffic,
                trafficAlertEnabled = traffic,
                radarWarningEnabled = radar,
            )
        )
    }

    open fun setMapEnseigneType(type: String) {
        saveSettings(_settings.value.copy(mapEnseigneType = type))
    }

    open fun setMapBrands(brands: Set<String>) {
        saveSettings(_settings.value.copy(mapBrands = brands))
    }

    open fun setSelectedMapServices(services: Set<String>) {
        saveSettings(_settings.value.copy(selectedMapServices = services))
    }

    // Backwards-compatible name used by Android Auto screens
    open fun setMapServices(services: Set<String>) = setSelectedMapServices(services)

    open fun setMapPowerLevels(levels: Set<Int>) {
        val currentMode = _settings.value.mapEnergyMode
        val nextMode = if (currentMode == EnergyFilterMode.Fuel) EnergyFilterMode.Electric else currentMode
        saveSettings(_settings.value.copy(
            mapPowerLevels = levels,
            mapEnergyMode = nextMode,
            useVehicleFilter = false
        ))
    }

    open fun setMapIrveOperators(ops: Set<String>) {
        saveSettings(_settings.value.copy(mapIrveOperators = ops))
    }

    open fun setSelectedMapConnectorTypes(types: Set<String>) {
        saveSettings(_settings.value.copy(selectedMapConnectorTypes = types))
    }

    // Backwards-compatible name used by Android Auto / phone filter screens
    open fun setMapConnectorTypes(types: Set<String>) = setSelectedMapConnectorTypes(types)

    open fun setFuelCard(card: FuelCard) {
        updateActiveVehicle { it.copy(fuelCard = card) }
    }

    open fun setEvRangeKm(km: Int) {
        updateActiveVehicle { it.copy(evRangeKm = km) }
    }

    private fun sanitizeConsumption(value: Float?): Float? {
        if (value == null) return null
        val rounded = (value * 10).roundToInt() / 10f
        return rounded.coerceIn(1.0f, 99.0f)
    }

    private fun updateActiveVehicle(transform: (UserVehicle) -> UserVehicle) {
        val current = _settings.value
        val vehicle = current.activeVehicle() ?: UserVehicle(id = newUserVehicleId())
        saveSettings(current.upsertVehicle(transform(vehicle), makeActive = true))
    }

    open fun setEvConsumptionKwhPer100km(value: Float?) {
        updateActiveVehicle { it.copy(evConsumptionKwhPer100km = sanitizeConsumption(value)) }
    }

    open fun setBatteryCapacityKwh(value: Float?) {
        updateActiveVehicle { it.copy(batteryCapacityKwh = value) }
    }

    open fun setVehicleBrand(value: String) {
        updateActiveVehicle { it.copy(brand = value) }
    }

    open fun setVehicleModel(value: String) {
        updateActiveVehicle { it.copy(model = value) }
    }

    open fun setGasTankCapacityLiters(value: Float?) {
        updateActiveVehicle { it.copy(gasTankCapacityLiters = value) }
    }

    open fun setGasConsumptionLper100km(value: Float?) {
        updateActiveVehicle { it.copy(gasConsumptionLper100km = sanitizeConsumption(value)) }
    }

    open fun setRouteStationSearchRadiusMeters(value: Int) {
        saveSettings(_settings.value.copy(routeStationSearchRadiusMeters = value))
    }

    open fun setFilterOnlyHighwayStations(enabled: Boolean) {
        saveSettings(_settings.value.copy(filterOnlyHighwayStations = enabled))
    }

    open fun setAutoParkOnAaDisconnectEnabled(enabled: Boolean) {
        saveSettings(_settings.value.copy(autoParkOnAaDisconnectEnabled = enabled))
    }

    open fun setRadarWarningEnabled(enabled: Boolean) {
        // Prefer [setRadarDetectionEnabled] from AA (layer + alert). This keeps alert-only callers working.
        if (enabled && !FeatureFlag.RADAR) return
        saveSettings(_settings.value.copy(radarWarningEnabled = enabled))
    }

    open fun setRadarWarningDistanceMeters(distanceMeters: Int) {
        saveSettings(_settings.value.copy(radarWarningDistanceMeters = distanceMeters))
    }

    open fun saveLastKnownLocation(lat: Double, lon: Double) {
        if (_settings.value.lastKnownLat != lat || _settings.value.lastKnownLon != lon) {
            saveSettings(_settings.value.copy(lastKnownLat = lat, lastKnownLon = lon))
        }
    }

    /**
     * Saves (or replaces) the parked pin for [vehicleId] at the given coordinates.
     * Defaults to the active garage vehicle when [vehicleId] is blank.
     */
    open fun saveParkedPosition(
        latitude: Double,
        longitude: Double,
        vehicleId: String = _settings.value.activeVehicleId,
        savedAtEpochMs: Long = System.currentTimeMillis(),
        isUnderground: Boolean = false,
        level: String? = null,
        spotNumber: String? = null,
        spotColor: String? = null,
        photoUri: String? = null,
    ) {
        val settings = _settings.value
        val id = vehicleId.ifBlank { settings.activeVehicleId }
            .ifBlank { settings.vehicles.firstOrNull()?.id.orEmpty() }
            .ifBlank { "default" }
        saveSettings(
            settings.upsertParkedPosition(
                ParkedVehiclePosition(
                    vehicleId = id,
                    latitude = latitude,
                    longitude = longitude,
                    savedAtEpochMs = savedAtEpochMs,
                    isUnderground = isUnderground,
                    level = level?.takeIf { it.isNotBlank() },
                    spotNumber = spotNumber?.takeIf { it.isNotBlank() },
                    spotColor = spotColor?.takeIf { it.isNotBlank() },
                    photoUri = photoUri?.takeIf { it.isNotBlank() },
                )
            )
        )
    }

    open fun clearParkedPosition(vehicleId: String) {
        val id = vehicleId.ifBlank { _settings.value.activeVehicleId }
        if (id.isBlank()) return
        saveSettings(_settings.value.clearParkedPosition(id))
    }

    open fun setVehicleType(type: VehicleType) {
        updateActiveVehicle { it.copy(vehicleType = type) }
    }

    open fun setPremium(premium: Boolean) {
        if (_settings.value.isPremium != premium) {
            saveSettings(_settings.value.copy(isPremium = premium))
        }
    }

    open fun setDevSimulatePremium(enabled: Boolean) {
        if (_settings.value.devSimulatePremium != enabled) {
            saveSettings(_settings.value.copy(devSimulatePremium = enabled))
        }
    }

    open fun setOverpassAmenityTypes(types: Set<String>) {
        val current = _settings.value
        val gatedTypes = types
            .let { if (FeatureFlag.RADAR) it else it - "speed_camera" }
            .let { if (FeatureFlag.METEO) it else it - "weather" }
            .let { if (FeatureFlag.PARKING) it else it - "parking" }
        // Keep radar / weather API sources in sync when toggling amenities in Other mode
        // (phone chips only call this; Auto uses setOtherMode(amenityId)).
        val providers = if (current.isOtherModeActive()) {
            buildSet {
                if ("speed_camera" in gatedTypes) {
                    add(PoiProviderType.LufopOpenSpeedCam)
                    add(PoiProviderType.LuxembourgRadars)
                }
                if ("weather" in gatedTypes) {
                    add(PoiProviderType.OpenMeteoWeather)
                }
                // OSM amenities only — exclude speed_camera / weather (dedicated feeds).
                val osmAmenities = gatedTypes - "weather" - "speed_camera"
                if (osmAmenities.isNotEmpty()) {
                    add(PoiProviderType.Overpass)
                }
                if (isEmpty()) add(PoiProviderType.Overpass)
            }
        } else {
            current.selectedPoiProviders
        }
        saveSettings(
            current.copy(
                selectedOverpassAmenityTypes = gatedTypes,
                cacheWarmAmenityTypes = (current.cacheWarmAmenityTypes + gatedTypes) - "weather",
                lastOtherAmenityTypes = gatedTypes.ifEmpty { current.lastOtherAmenityTypes },
                selectedPoiProviders = providers,
                // Amenity chips are exclusive with the traffic overlay (dashboard / phone chip).
                mapTrafficEnabled = false,
            )
        )
    }

    open fun togglePoiProviderType(type: PoiProviderType) {
        val current = _settings.value.selectedPoiProviders
        val next = if (type in current) current - type else current + type
        setPoiProviderTypes(next)
    }

    open fun addRouteHistory(place: GeocodedPlace) {
        val current = _settings.value.routeHistory
        val deduped = (listOf(place) + current.filterNot { it == place }).distinct()
        saveSettings(_settings.value.copy(routeHistory = deduped.take(10)))
    }

    open fun toggleFavoriteLocation(place: GeocodedPlace) {
        val current = _settings.value.favoriteLocations
        val exists = current.any { it.latitude == place.latitude && it.longitude == place.longitude }
        val next = if (exists) {
            current.filterNot { it.latitude == place.latitude && it.longitude == place.longitude }
        } else {
            current + place
        }
        saveSettings(_settings.value.copy(favoriteLocations = next))
    }

    /**
     * Local-only user rating for a POI. Not synced to Firestore (personal preference).
     * Stored as a JSON map in shared preferences.
     */
    open fun getPoiRating(poiId: String): Int {
        val raw = prefs.getString("poi_ratings", null) ?: return 0
        val map = try {
            Json.decodeFromString<Map<String, Int>>(raw)
        } catch (_: Exception) {
            return 0
        }
        return map[poiId] ?: 0
    }

    override var lastCountryCode: String?
        get() = _settings.value.lastCountryCode
        set(value) {
            if (_settings.value.lastCountryCode != value) {
                saveSettings(_settings.value.copy(lastCountryCode = value))
            }
        }

    override var lastCountryName: String?
        get() = _settings.value.lastCountryName
        set(value) {
            if (_settings.value.lastCountryName != value) {
                saveSettings(_settings.value.copy(lastCountryName = value))
            }
        }

    override var lastOperatorName: String?
        get() = _settings.value.lastOperatorName
        set(value) {
            if (_settings.value.lastOperatorName != value) {
                saveSettings(_settings.value.copy(lastOperatorName = value))
            }
        }

    override var lastIsConnected: Boolean
        get() = _settings.value.lastIsConnected
        set(value) {
            if (_settings.value.lastIsConnected != value) {
                saveSettings(_settings.value.copy(lastIsConnected = value))
            }
        }

    override var lastIsRoaming: Boolean
        get() = _settings.value.lastIsRoaming
        set(value) {
            if (_settings.value.lastIsRoaming != value) {
                saveSettings(_settings.value.copy(lastIsRoaming = value))
            }
        }

    open fun setDebugBarEnabled(enabled: Boolean) {
        saveSettings(_settings.value.copy(debugBarEnabled = enabled))
    }

    open fun setNetworkFloatingBarEnabled(enabled: Boolean) {
        saveSettings(_settings.value.copy(networkFloatingBarEnabled = enabled))
    }

    open fun setTestAaMapSurfaceEnabled(enabled: Boolean) {
        saveSettings(_settings.value.copy(testAaMapSurfaceEnabled = enabled))
    }

    open fun setPoiRating(poiId: String, rating: Int) {
        val raw = prefs.getString("poi_ratings", null)
        val map = try {
            if (raw.isNullOrBlank()) emptyMap() else Json.decodeFromString<Map<String, Int>>(raw)
        } catch (_: Exception) {
            emptyMap()
        }.toMutableMap()

        if (rating <= 0) map.remove(poiId) else map[poiId] = rating.coerceIn(1, 5)

        // Keep the prefs small: cap to 200 entries (arbitrary, user-level).
        val capped = map.entries.take(200).associate { it.key to it.value }
        prefs.edit().putString("poi_ratings", Json.encodeToString(capped)).apply()
    }

    companion object {
        /**
         * Migrates legacy `bulk_file_downloads_wifi_only` boolean into [BulkFileDownloadPolicy].
         * New installs default to [BulkFileDownloadPolicy.Never].
         */
        fun readBulkFileDownloadPolicy(prefs: SharedPreferences): BulkFileDownloadPolicy {
            prefs.getString("bulk_file_download_policy", null)?.let { stored ->
                return try {
                    BulkFileDownloadPolicy.valueOf(stored)
                } catch (_: Exception) {
                    BulkFileDownloadPolicy.Never
                }
            }
            // Legacy boolean: true = WifiOnly, false = Allowed (old default was "always allow").
            if (prefs.contains("bulk_file_downloads_wifi_only")) {
                return if (prefs.getBoolean("bulk_file_downloads_wifi_only", false)) {
                    BulkFileDownloadPolicy.WifiOnly
                } else {
                    BulkFileDownloadPolicy.Allowed
                }
            }
            return BulkFileDownloadPolicy.Never
        }
    }
}

