package fr.geoking.gaston.ui.map

import fr.geoking.gaston.R
import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.util.Log
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.effectiveAllowedCategories
import fr.geoking.gaston.isOtherModeActive
import fr.geoking.gaston.matchesAllowedCategories
import fr.geoking.gaston.primaryCategory
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.api.belib.matchAvailabilityToPois
import fr.geoking.gaston.api.traffic.TrafficInfo
import fr.geoking.gaston.api.traffic.TrafficProviderFactory
import fr.geoking.gaston.api.traffic.TrafficRequest
import fr.geoking.gaston.api.traffic.toPoi
import fr.geoking.gaston.community.FavoritesRepository
import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiMerger
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.PoiSearchRequest
import fr.geoking.gaston.poi.PoiProviderError
import fr.geoking.gaston.poi.blockingMapErrors
import fr.geoking.gaston.poi.isNonBlockingMapError
import fr.geoking.gaston.poi.radiusKmFromMapViewport
import fr.geoking.gaston.poi.calculateBoundsFromMapViewport
import fr.geoking.gaston.poi.resolvePoiFetchPlan
import fr.geoking.gaston.poi.wantsEvAvailabilityFetch
import fr.geoking.gaston.shared.diagnostics.DiagnosticStore
import fr.geoking.gaston.shared.location.approxDistanceKm
import fr.geoking.gaston.shared.network.NetworkException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Stable
data class MapCameraSample(
    val centerLat: Double,
    val centerLon: Double,
    val zoom: Float
)

private const val MAP_POI_LOG_TAG = "GastonMapPoi"

/** True when [next] is close enough that cancelling an in-flight POI search would be wasteful. */
private fun isNearSameViewport(current: MapCameraSample, next: MapCameraSample): Boolean {
    val latClose = abs(current.centerLat - next.centerLat) < 0.01
    val lonClose = abs(current.centerLon - next.centerLon) < 0.01
    val zoomClose = abs(current.zoom - next.zoom) < 0.35f
    return latClose && lonClose && zoomClose
}

/** Compact category histogram for runtime logs (no per-POI spam). */
internal fun poiCountByCategory(pois: List<Poi>): String {
    if (pois.isEmpty()) return "∅"
    return pois.groupingBy { it.primaryCategory().name }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .joinToString(",") { "${it.key}=${it.value}" }
}

@Stable
data class MapDataState(
    val cachedPois: List<Poi>,
    val availabilityByPoiId: Map<String, StationAvailabilitySummary>,
    val trafficInfo: TrafficInfo?,
    val isLoading: Boolean,
    val mapErrorMessage: String?,
    val isErrorPaused: Boolean,
    val retryCount: Int
)

@Composable
fun rememberMapDataState(
    context: Context,
    poiProvider: PoiProvider,
    availabilityProviderFactory: BorneAvailabilityProviderFactory?,
    trafficProviderFactory: TrafficProviderFactory?,
    settingsManager: SettingsManager,
    diagnostics: DiagnosticStore,
    effectiveProvidersLabel: String,
    initialSelectedPoi: Poi?,
    cameraFlow: Flow<MapCameraSample>,
    mapWidthPx: Int,
    mapHeightPx: Int,
    isLocationPermissionGranted: Boolean,
    requestLocationPermission: () -> Unit
): Pair<MapDataState, MapDataActions> {
    var cachedPois by remember { mutableStateOf<List<Poi>>(initialSelectedPoi?.let { listOf(it) } ?: emptyList()) }
    var availabilityByPoiId by remember { mutableStateOf<Map<String, StationAvailabilitySummary>>(emptyMap()) }
    var trafficInfo by remember { mutableStateOf<TrafficInfo?>(null) }
    var mapErrorMessage by remember { mutableStateOf<String?>(null) }
    var isErrorPaused by remember { mutableStateOf(false) }
    var retryCount by remember { mutableStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var lastCameraSample by remember { mutableStateOf<MapCameraSample?>(null) }
    val refreshRequestFlow = remember { MutableSharedFlow<MapCameraSample>(extraBufferCapacity = 1) }

    val scope = rememberCoroutineScope()

    val actions = remember(context) {
        MapDataActions(
            refresh = { _, _ -> },
            clearError = { },
            retry = { _ -> },
            invalidate = { }
        )
    }
    actions.refresh = { clearCaches, atCenter ->
        scope.launch {
            if (clearCaches) {
                // Soft clear: markers + providers/Room. Lufop is preserved (30-day rate-limit cache);
                // full wipe including Lufop is only via CacheManager (debug / settings).
                PoiMarkerHelper.clearCache()
                poiProvider.clearCache()
            }
            cachedPois = emptyList()
            availabilityByPoiId = emptyMap()
            trafficInfo = null
            mapErrorMessage = null
            isErrorPaused = false
            retryCount++
            val sample = atCenter ?: lastCameraSample
            if (sample != null) {
                refreshRequestFlow.emit(sample)
            }
        }
    }
    actions.clearError = {
        mapErrorMessage = null
        // Ignoring the banner must resume camera-driven searches (was leaving isErrorPaused stuck).
        isErrorPaused = false
    }
    actions.retry = { atCenter ->
        mapErrorMessage = null
        isErrorPaused = false
        scope.launch {
            retryCount++
            val sample = atCenter ?: lastCameraSample
            if (sample != null) {
                refreshRequestFlow.emit(sample)
            }
        }
    }
    actions.invalidate = {
        retryCount++
    }

    // Read latest map size inside the collector; do not key LaunchedEffect on size.
    // Tiny height changes (loader, insets) used to cancel+restart search in a loop.
    val latestMapWidthPx by rememberUpdatedState(mapWidthPx)
    val latestMapHeightPx by rememberUpdatedState(mapHeightPx)

    // Phone map used to only re-search on camera moves — switching Other/speed_camera
    // (Lufop) never triggered api.lufop.net until the user panned. Mirror Auto screens.
    LaunchedEffect(settingsManager) {
        settingsManager.settings
            .map { s ->
                listOf(
                    s.poiProviderSelectionMode.name,
                    s.selectedPoiProviders.sortedBy { it.name }.joinToString(","),
                    s.selectedOverpassAmenityTypes.sorted().joinToString(","),
                    s.mapEnergyMode.name,
                    s.useVehicleFilter.toString(),
                    s.disableCache.toString(),
                    s.bulkFileDownloadPolicy.name,
                    s.mapTrafficEnabled.toString(),
                ).joinToString("|")
            }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                val settings = settingsManager.settings.value
                val allowed = settings.effectiveAllowedCategories()
                val before = cachedPois.size
                // Drop stale stations when switching to radar-only / Other amenities —
                // mergeInto alone would keep TotalEnergies pins from the previous Fuel /
                // cheapest-FAB session next to newly fetched radars.
                cachedPois = cachedPois.filter {
                    it.matchesAllowedCategories(allowed, primaryOnly = settings.isOtherModeActive())
                }
                val plan = settings.resolvePoiFetchPlan()
                Log.i(
                    MAP_POI_LOG_TAG,
                    "modeChange plan cats=${plan.categories.joinToString { it.name }} " +
                        "providers=${plan.providers.joinToString { it.name }} " +
                        "cache $before→${cachedPois.size} " +
                        "byCat=${poiCountByCategory(cachedPois)}",
                )
                if (!plan.wantsStations) {
                    availabilityByPoiId = emptyMap()
                }
                val sample = lastCameraSample ?: return@collect
                isErrorPaused = false
                mapErrorMessage = null
                refreshRequestFlow.emit(sample)
            }
    }

    LaunchedEffect(retryCount, isLocationPermissionGranted, cameraFlow) {
        if (!isLocationPermissionGranted) {
            requestLocationPermission()
        }

        snapshotFlow { latestMapWidthPx to latestMapHeightPx }
            .first { (w, h) -> w > 0 && h > 0 }

        // Avoid collectLatest: cancelling mid-flight dropped slower Lufop once Overpass/camera
        // re-emitted. Let nearby in-flight searches finish; only restart on a real move/refresh.
        // Traffic runs in its own job so a slow DATEX dump (Bison Futé ~4MB) is not stuck behind
        // POI search, and a POI-only restart does not cancel an in-flight traffic fetch for the
        // same viewport.
        var searchJob: Job? = null
        var trafficJob: Job? = null
        var searchingSample: MapCameraSample? = null
        var trafficSample: MapCameraSample? = null

        merge(cameraFlow, refreshRequestFlow).collect { sample ->
            lastCameraSample = sample
            if (isErrorPaused) return@collect

            val inFlight = searchingSample
            val searchNear = searchJob?.isActive == true && inFlight != null && isNearSameViewport(inFlight, sample)
            val trafficNear = trafficJob?.isActive == true && trafficSample != null && isNearSameViewport(trafficSample!!, sample)
            if (searchNear && trafficNear) {
                return@collect
            }

            val widthPx = latestMapWidthPx
            val heightPx = latestMapHeightPx
            if (widthPx <= 0 || heightPx <= 0) return@collect

            val centerLat = sample.centerLat
            val centerLng = sample.centerLon
            val zoom = sample.zoom

            val viewport = calculateBoundsFromMapViewport(
                centerLat,
                centerLng,
                zoom,
                widthPx,
                heightPx
            )

            val requiredRadiusKm = radiusKmFromMapViewport(
                centerLat,
                centerLng,
                viewport
            ).coerceIn(1, 50)

            if (!trafficNear) {
                trafficJob?.cancel()
                trafficSample = sample
                trafficJob = launch {
                    val trafficEnabled = settingsManager.settings.value.mapTrafficEnabled
                    if (!trafficEnabled || trafficProviderFactory == null) {
                        trafficInfo = null
                        return@launch
                    }
                    try {
                        val selected = settingsManager.settings.value.selectedPoiProviders
                        val trafficProviders = trafficProviderFactory.getProviders(
                            centerLat,
                            centerLng,
                            selectedProviders = selected,
                        )
                        val latMin = viewport.minLat ?: (centerLat - 0.15)
                        val latMax = viewport.maxLat ?: (centerLat + 0.15)
                        val lonMin = viewport.minLng ?: (centerLng - 0.15)
                        val lonMax = viewport.maxLng ?: (centerLng + 0.15)
                        val request = TrafficRequest.Bbox(
                            latMin = latMin,
                            lonMin = lonMin,
                            latMax = latMax,
                            lonMax = lonMax,
                        )
                        val fetchedInfo = TrafficProviderFactory.mergeTraffic(trafficProviders, request)
                        trafficInfo = fetchedInfo
                        if (fetchedInfo != null) {
                            val defaultProviderName = when (fetchedInfo.providerId) {
                                "bison_fute", "france_traffic" -> "Bison Futé"
                                "tomtom" -> "TomTom Traffic"
                                "cita" -> "CITA Traffic"
                                else -> "Traffic"
                            }
                            val trafficPois = fetchedInfo.events.map { it.toPoi(defaultProviderName) }
                            if (trafficPois.isNotEmpty()) {
                                cachedPois = PoiMerger.mergeInto(cachedPois, trafficPois)
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        diagnostics.recordError(
                            (e as? NetworkException)?.httpCode,
                            "Map traffic ($effectiveProvidersLabel): ${e.message ?: e}"
                        )
                    } finally {
                        if (trafficSample == sample) trafficSample = null
                    }
                }
            }

            if (searchNear) {
                return@collect
            }

            searchJob?.cancel()
            searchingSample = sample
            searchJob = launch {
                mapErrorMessage = null

                try {
                    isLoading = true
                    poiProvider.searchFlow(
                        PoiSearchRequest(
                            latitude = centerLat,
                            longitude = centerLng,
                            viewport = viewport,
                            categories = emptySet(),
                            skipFilters = true
                        )
                    ).collect { result ->
                        if (result.errors.isEmpty() || result.pois.isNotEmpty()) {
                            val previousPois = cachedPois
                            val settingsNow = settingsManager.settings.value
                            val allowed = settingsNow.effectiveAllowedCategories()
                            val otherMode = settingsNow.isOtherModeActive()
                            // Merge + distance trim can be O(n log n) on dense cities — keep off Main.
                            val merged = withContext(Dispatchers.Default) {
                                val raw = trimMapPois(
                                    PoiMerger.mergeInto(previousPois, result.pois),
                                    centerLat,
                                    centerLng,
                                )
                                // Belt-and-suspenders: never keep Gas/Irve in radar-only cache
                                // even if a stale merge left Radar in extraCategories.
                                raw.filter {
                                    it.matchesAllowedCategories(allowed, primaryOnly = otherMode)
                                }
                            }
                            cachedPois = merged
                            Log.i(
                                MAP_POI_LOG_TAG,
                                "searchSync fetched=${result.pois.size} " +
                                    "cache ${previousPois.size}→${merged.size} " +
                                    "other=$otherMode allowed=${allowed.joinToString { it.name }} " +
                                    "byCat=${poiCountByCategory(merged)}",
                            )
                            // Partial provider failures (e.g. Lufop) must not freeze later searches
                            // once another source (Overpass) has returned pins.
                            if (merged.isNotEmpty()) {
                                isErrorPaused = false
                                mapErrorMessage = null
                                isLoading = false
                            }

                            // EV availability is station-only — skip in radar / Other amenity modes.
                            if (settingsNow.wantsEvAvailabilityFetch()) {
                                val availabilityProvider = availabilityProviderFactory?.getProvider(centerLat, centerLng)
                                if (availabilityProvider != null) {
                                    val availabilityRadiusKm = requiredRadiusKm.coerceAtMost(20).coerceAtLeast(10)
                                    val availabilities = availabilityProvider.getAvailability(centerLat, centerLng, availabilityRadiusKm)
                                    // Filter + match can be heavy in dense cities — keep off Main.
                                    availabilityByPoiId = withContext(Dispatchers.Default) {
                                        val nearby = merged.filter { poi ->
                                            approxDistanceKm(centerLat, centerLng, poi.latitude, poi.longitude) <= availabilityRadiusKm * 1.05
                                        }
                                        matchAvailabilityToPois(availabilities, nearby)
                                    }
                                }
                            } else {
                                availabilityByPoiId = emptyMap()
                            }
                        }

                        // Only pause on hard failures when every provider failed and the map is empty.
                        // Soft rate-limit / throttle errors (e.g. Lufop) must not lock the map.
                        val blockingErrors = result.errors.blockingMapErrors()
                        if (blockingErrors.isNotEmpty() && result.pois.isEmpty() && cachedPois.isEmpty()) {
                            val firstError = blockingErrors.first()
                            val msg = firstError.message
                            val code = firstError.httpCode

                            mapErrorMessage = msg
                            isErrorPaused = true
                            diagnostics.recordError(code, "Map ($effectiveProvidersLabel): $msg")
                        } else if (result.errors.isNotEmpty()) {
                            // Keep searching; log soft/partial errors without locking the map.
                            result.errors.firstOrNull()?.let { err ->
                                diagnostics.recordError(err.httpCode, "Map ($effectiveProvidersLabel): ${err.message}")
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: e.toString()
                    val code = (e as? NetworkException)?.httpCode
                    diagnostics.recordError(code, "Map ($effectiveProvidersLabel): $msg")
                    // Same soft policy as flow emissions — throttle must not freeze the map.
                    if (!PoiProviderError("map", msg, code).isNonBlockingMapError()) {
                        mapErrorMessage = msg
                        isErrorPaused = true
                    }
                } finally {
                    isLoading = false
                    if (searchingSample == sample) searchingSample = null
                }
            }
        }
    }

    return MapDataState(
        cachedPois = cachedPois,
        availabilityByPoiId = availabilityByPoiId,
        trafficInfo = trafficInfo,
        isLoading = isLoading,
        mapErrorMessage = mapErrorMessage,
        isErrorPaused = isErrorPaused,
        retryCount = retryCount
    ) to actions
}

@Stable
class MapDataActions(
    refresh: (clearCaches: Boolean, atCenter: MapCameraSample?) -> Unit,
    clearError: () -> Unit,
    retry: (atCenter: MapCameraSample?) -> Unit,
    invalidate: () -> Unit
) {
    var refresh: (clearCaches: Boolean, atCenter: MapCameraSample?) -> Unit = refresh
    var clearError: () -> Unit = clearError
    var retry: (atCenter: MapCameraSample?) -> Unit = retry
    var invalidate: () -> Unit = invalidate
}

@Composable
fun MapErrorBanner(
    message: String,
    onCopy: () -> Unit,
    onViewFullError: () -> Unit,
    onIgnore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val configuration = LocalConfiguration.current
    val maxHeight = configuration.screenHeightDp.dp * 0.15f
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight),
        color = MaterialTheme.colorScheme.errorContainer,
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCopy) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onViewFullError) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = stringResource(R.string.action_view_full_error),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onRetry) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.action_retry),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onIgnore) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_ignore),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

private const val MAX_MAP_POIS = 200

private fun trimMapPois(pois: List<Poi>, lat: Double, lng: Double): List<Poi> {
    if (pois.size <= MAX_MAP_POIS) return pois
    return pois.sortedBy { approxDistanceKm(lat, lng, it.latitude, it.longitude) }.take(MAX_MAP_POIS)
}

@Composable
fun rememberErrorClipboardCopyHandler(message: String): () -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(message) {
        {
            scope.launch {
                clipboard.setClipEntry(ClipEntry(android.content.ClipData.newPlainText("error", message)))
            }
        }
    }
}

