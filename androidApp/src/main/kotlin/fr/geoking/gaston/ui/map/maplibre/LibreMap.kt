package fr.geoking.gaston.ui.map.maplibre

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.api.traffic.TrafficEvent
import fr.geoking.gaston.api.weather.RainViewerMapsClient
import fr.geoking.gaston.isRadarMapLayerOn
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.radar.RadarCorridorStore
import fr.geoking.gaston.radar.RadarCorridorUnavailableUi
import fr.geoking.gaston.radar.RadarMapOverlayPolicy
import fr.geoking.gaston.ui.map.PhoneMapPoiHitTest
import fr.geoking.gaston.ui.map.RadarCorridorsUnavailableHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

private const val LIBRE_CORRIDOR_LOG = "GastonCorridorMap"

@Composable
fun LibreMap(
    modifier: Modifier = Modifier,
    styleUrl: String,
    styleJson: String? = null,
    initialCameraPosition: Pair<LatLng, Double>,
    contentPaddingBottom: Dp,
    onMapReady: (MapLibreMap) -> Unit,
    poisInView: List<Poi>,
    selectedPoiId: String?,
    availabilityByPoiId: Map<String, StationAvailabilitySummary>,
    onPoiClick: (Poi?) -> Unit,
    effectiveEnergyTypes: Set<String>,
    effectivePowerLevels: Set<Int>,
    userLat: Double? = null,
    userLon: Double? = null,
    userHeading: Float = 0f,
    /** When true, fetch RainViewer radar tiles and show as a raster under POIs. */
    weatherRadarEnabled: Boolean = false,
    /** Traffic incident/segment overlays (France Bison Futé, Luxembourg CITA, …). */
    trafficEvents: List<TrafficEvent> = emptyList(),
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val paddingBottomPx = with(density) { contentPaddingBottom.roundToPx() }
    val rainViewerClient = koinInject<RainViewerMapsClient>()
    val settingsManager = koinInject<SettingsManager>()
    val settings by settingsManager.settings.collectAsState()
    val radarMapLayerOn = settings.isRadarMapLayerOn()
    val drawCorridors = RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(radarMapLayerOn)

    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    /** Bumped after every MapLibre setStyle; overlay LaunchedEffects must key on this. */
    var styleEpoch by remember { mutableIntStateOf(0) }
    val lastPaddingBottomPx = remember { intArrayOf(-1) }
    var rainViewerTileUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(weatherRadarEnabled) {
        if (!weatherRadarEnabled) {
            rainViewerTileUrl = null
            return@LaunchedEffect
        }
        rainViewerTileUrl = withContext(Dispatchers.IO) {
            runCatching { rainViewerClient.latestRadarFrame()?.tileUrlTemplate }.getOrNull()
        }
    }

    // Amenity gate only — do not clear on every GPS tick.
    LaunchedEffect(drawCorridors) {
        if (!drawCorridors) {
            RadarCorridorStore.clear(reason = "amenityOff")
        } else {
            // Entering Zone de danger: drop throttle so the first request always fetches.
            RadarCorridorStore.clear(reason = "amenityOn")
            Log.i(LIBRE_CORRIDOR_LOG, "corridorFetch armed radarLayer=$radarMapLayerOn")
        }
    }

    // Prefer camera center so panning loads corridors for the view; fall back to user GPS.
    LaunchedEffect(mapLibreMap, drawCorridors, userLat, userLon) {
        if (!drawCorridors) return@LaunchedEffect
        val map = mapLibreMap
        if (map != null) {
            val listener = MapLibreMap.OnCameraIdleListener {
                val target = map.cameraPosition.target ?: return@OnCameraIdleListener
                RadarCorridorStore.request(target.latitude, target.longitude)
            }
            map.addOnCameraIdleListener(listener)
            map.cameraPosition.target?.let { t ->
                RadarCorridorStore.request(t.latitude, t.longitude)
            }
            try {
                awaitCancellation()
            } finally {
                map.removeOnCameraIdleListener(listener)
            }
        } else {
            val lat = userLat ?: initialCameraPosition.first.latitude
            val lon = userLon ?: initialCameraPosition.first.longitude
            RadarCorridorStore.request(lat, lon)
        }
    }
    val corridorRings by RadarCorridorStore.rings.collectAsState()
    val corridorAvailability by RadarCorridorStore.availability.collectAsState()
    val showCorridorsUnavailable = RadarCorridorUnavailableUi.shouldShowHint(
        drawCorridors = drawCorridors,
        availability = corridorAvailability,
        ringCount = corridorRings.size,
    )

    // Heavy POI/icon/GeoJSON work off Main so map gestures stay responsive in dense cities.
    // styleEpoch: setStyle clears custom layers — re-apply after every style load.
    LaunchedEffect(
        mapLibreMap,
        styleEpoch,
        poisInView,
        selectedPoiId,
        availabilityByPoiId,
        effectiveEnergyTypes,
        effectivePowerLevels,
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!MapLibreOverlaySync.shouldApplyOverlays(styleEpoch)) return@LaunchedEffect
        val payload = withContext(Dispatchers.Default) {
            MapLibreSharedHelper.buildPoiLayerPayload(
                context = context,
                pois = poisInView,
                selectedPoiId = selectedPoiId,
                availabilityByPoiId = availabilityByPoiId,
                effectiveEnergyTypes = effectiveEnergyTypes,
                effectivePowerLevels = effectivePowerLevels,
                sizeProvider = { _, isSelected -> if (isSelected) 150 else 120 },
            )
        }
        MapLibreSharedHelper.applyPoiLayerPayload(map, payload)
    }

    LaunchedEffect(mapLibreMap, styleEpoch, trafficEvents) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!MapLibreOverlaySync.shouldApplyOverlays(styleEpoch)) return@LaunchedEffect
        MapLibreSharedHelper.syncTrafficLayer(map, trafficEvents)
    }

    LaunchedEffect(mapLibreMap, styleEpoch, corridorRings, drawCorridors) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!MapLibreOverlaySync.shouldApplyOverlays(styleEpoch)) {
            Log.d(LIBRE_CORRIDOR_LOG, "skip corridor sync styleEpoch=$styleEpoch (style not ready)")
            return@LaunchedEffect
        }
        val rings = if (drawCorridors) corridorRings else emptyList()
        Log.i(
            LIBRE_CORRIDOR_LOG,
            "corridorSync styleEpoch=$styleEpoch draw=$drawCorridors rings=${rings.size}",
        )
        MapLibreSharedHelper.syncRadarRoadCorridorLayer(map, rings)
    }

    LaunchedEffect(mapLibreMap, styleEpoch, rainViewerTileUrl, weatherRadarEnabled) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (!MapLibreOverlaySync.shouldApplyOverlays(styleEpoch)) return@LaunchedEffect
        MapLibreSharedHelper.syncRainViewerLayer(
            map = map,
            tileUrlTemplate = if (weatherRadarEnabled) rainViewerTileUrl else null,
        )
    }

    // Lightweight frame updates only (padding + user arrow). Do not rebuild POI icons here.
    val lightSyncToken = remember(userLat, userLon, userHeading, paddingBottomPx, styleEpoch) {
        listOf(userLat, userLon, userHeading, paddingBottomPx, styleEpoch)
    }

    Box(modifier = modifier.fillMaxSize()) {
        MapLibreView(
            modifier = Modifier.fillMaxSize(),
            styleUrl = styleUrl,
            styleJson = styleJson,
            cameraPosition = CameraPosition.Builder()
                .target(initialCameraPosition.first)
                .zoom(initialCameraPosition.second)
                .build(),
            onMapReady = { map ->
                mapLibreMap = map
                map.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, paddingBottomPx.toDouble()))
                lastPaddingBottomPx[0] = paddingBottomPx
                onMapReady(map)
            },
            onStyleLoaded = {
                // Custom sources/layers are gone after setStyle — bump so overlay effects re-run.
                styleEpoch++
                mapLibreMap?.let { map ->
                    MapLibreSharedHelper.resetPoiLayerImageTracking(map)
                    MapLibreSharedHelper.initPoiLayer(map)
                }
            },
            onMapClick = { latLng ->
                val map = mapLibreMap ?: return@MapLibreView
                val screenPoint = map.projection.toScreenLocation(latLng)
                val nearestPoi = PhoneMapPoiHitTest.findNearestPoiAtScreenPoint(
                    screenX = screenPoint.x,
                    screenY = screenPoint.y,
                    pois = poisInView,
                    markerWidthPx = 120,
                ) { poi ->
                    val pos = map.projection.toScreenLocation(LatLng(poi.latitude, poi.longitude))
                    pos.x to pos.y
                }
                onPoiClick(nearestPoi)
            },
            syncToken = lightSyncToken,
            update = { map ->
                if (lastPaddingBottomPx[0] != paddingBottomPx) {
                    map.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, paddingBottomPx.toDouble()))
                    lastPaddingBottomPx[0] = paddingBottomPx
                }
                // Never draw the dense Overpass cyan road web on the normal Carte.
                MapLibreSharedHelper.syncRoadVectorLayer(map, emptyList())
                MapLibreSharedHelper.syncUserLocationLayer(
                    context = context,
                    map = map,
                    userLat = userLat,
                    userLon = userLon,
                    userHeading = userHeading
                )
            }
        )
        if (showCorridorsUnavailable) {
            RadarCorridorsUnavailableHint(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = contentPaddingBottom + 56.dp)
                    .zIndex(2f),
            )
        }
    }
}
