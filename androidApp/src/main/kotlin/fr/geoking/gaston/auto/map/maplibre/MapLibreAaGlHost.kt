package fr.geoking.gaston.auto.map.maplibre

import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.car.app.CarContext
import androidx.car.app.SurfaceContainer
import fr.geoking.gaston.BuildConfig
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.api.traffic.TrafficEvent
import fr.geoking.gaston.api.weather.RainViewerMapsClient
import fr.geoking.gaston.isRadarMapLayerOn
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.radar.DangerZoneHudStore
import fr.geoking.gaston.radar.RadarCorridorStore
import fr.geoking.gaston.radar.RadarMapOverlayPolicy
import fr.geoking.gaston.ui.map.components.AutoMapCamera
import fr.geoking.gaston.ui.map.components.AutoMapFollowFocalPoint
import fr.geoking.gaston.ui.map.components.AutoMapHeading
import fr.geoking.gaston.ui.map.components.AutoMapPoiHitTest
import fr.geoking.gaston.ui.map.components.AutoSurfaceRenderer
import fr.geoking.gaston.ui.map.components.MapOrientationMode
import fr.geoking.gaston.ui.map.maplibre.MapLibreSharedHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.OfflineManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hosts a real MapLibre [MapView] on the Android Auto surface via [VirtualDisplay] + [Presentation].
 *
 * Surface content is **map only** (basemap, POIs, corridors, user arrow, OpenFreeMap/OSM
 * attribution). Zoom/compass/settings live in the Car App Library ActionStrip / mapActionStrip.
 * The danger-zone speed-limit badge is a driving-relevant map annotation (analogous to car
 * quality NF-2 safe-area speed-limit overlays), not a control panel.
 *
 * Official VirtualDisplay pattern:
 * https://developer.android.com/training/cars/apps/library/draw-maps
 *
 * Device limitation: when [VirtualDisplay.setSurface] / resize fails after a surface loss
 * (some AA hosts hand incompatible display metrics), the host falls back to a full recreate.
 */
internal class MapLibreAaGlHost(
    private val carContext: CarContext,
    private val logTag: String,
) {
    private val uiHandler = Handler(Looper.getMainLooper())

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: MapPresentation? = null
    private var mapView: MapView? = null
    private var mapLibreMap: MapLibreMap? = null
    private var presenceBadge: DangerZonePresenceBadgeView? = null
    private var surfaceContainer: SurfaceContainer? = null
    private var attachedSurfaceIdentity: Int? = null
    private var attachedWidth: Int = 0
    private var attachedHeight: Int = 0
    private var attachedDpi: Int = 0
    private var surfacePaused: Boolean = false

    /** Invoked on the main thread when the map cannot recover (session-only fallback; do not persist). */
    var onFatalError: (() -> Unit)? = null

    var styleUrl: String = ""
        private set
    var centerLat: Double = 48.8566
        private set
    var centerLon: Double = 2.3522
        private set
    var zoom: Int = AutoMapCamera.DEFAULT_ZOOM
        private set
    var orientationMode: MapOrientationMode = MapOrientationMode.NorthUp
        private set
    var headingDegrees: Float = 0f
        private set
    var userLat: Double? = null
        private set
    var userLon: Double? = null
        private set
    var userHeading: Float = 0f
        private set
    private var lastSpeedMps: Float? = null

    private var selectedPoiId: String? = null
    private var lastPois: List<Poi> = emptyList()
    private var lastTrafficEvents: List<TrafficEvent> = emptyList()
    private var effectiveEnergyTypes: Set<String> = emptySet()
    private var effectivePowerLevels: Set<Int> = emptySet()
    private var availabilityByPoiId: Map<String, StationAvailabilitySummary> = emptyMap()
    private var visibleArea: Rect? = null
    private var searchRadiusCenterLat: Double? = null
    private var searchRadiusCenterLon: Double? = null
    private var searchRadiusKm: Double? = null
    private var styleReady: Boolean = false
    private var rainViewerTileUrl: String? = null
    private val hostJob = SupervisorJob()
    private val hostScope = CoroutineScope(hostJob + Dispatchers.IO)
    private val ambientCacheConfigured = AtomicBoolean(false)
    private var frameListener: MapView.OnDidFinishRenderingFrameListener? = null
    private var failListener: MapView.OnDidFailLoadingMapListener? = null
    private var styleFailAttempt: Int = 0
    private val styleRetryRunnable = Runnable { retryStyleLoad() }
    private val cameraScheduler = MapLibreAaCameraScheduler()
    private val cameraFlushRunnable = Runnable { flushVehicleCamera(styleJustLoaded = false) }
    private val resourceGuard = MapLibreAaResourceGuard(
        register = { RadarCorridorStore.addRedrawListener(it) },
        unregister = { RadarCorridorStore.removeRedrawListener(it) },
        onCancel = { hostJob.cancel() },
    )

    init {
        resourceGuard.start { uiHandler.post { syncCorridors() } }
        ensureAmbientCacheLimit()
    }

    fun setStyleUrl(url: String) {
        if (styleUrl == url) return
        styleUrl = url
        styleReady = false
        styleFailAttempt = 0
        uiHandler.removeCallbacks(styleRetryRunnable)
        cameraScheduler.reset()
        uiHandler.post {
            val map = mapLibreMap ?: return@post
            map.setStyle(Style.Builder().fromUri(url)) { style ->
                onStyleLoaded(style)
            }
        }
    }

    fun updateLocation(lat: Double, lon: Double, zoomLevel: Int) {
        val coercedZoom = zoomLevel.coerceIn(AutoMapCamera.MIN_ZOOM, AutoMapCamera.MAX_ZOOM)
        if (centerLat == lat && centerLon == lon && zoom == coercedZoom) return
        centerLat = lat
        centerLon = lon
        zoom = coercedZoom
        maybeRequestCorridors()
        scheduleVehicleCameraFlush()
    }

    fun updateUserLocation(lat: Double, lon: Double, bearing: Float, speedMps: Float? = null) {
        userLat = lat
        userLon = lon
        userHeading = bearing
        headingDegrees = bearing
        lastSpeedMps = speedMps
        uiHandler.post { syncUser() }
        scheduleVehicleCameraFlush()
    }

    fun setMapOrientation(mode: MapOrientationMode, bearing: Float) {
        orientationMode = mode
        headingDegrees = bearing
        scheduleVehicleCameraFlush()
    }

    /**
     * Single entry for a GPS fix: position + bearing + zoom in one scheduled camera ease.
     * Prefer this over calling [updateLocation] / [updateUserLocation] / [setMapOrientation] separately.
     */
    fun applyVehicleFix(
        lat: Double,
        lon: Double,
        zoomLevel: Int,
        bearing: Float,
        speedMps: Float? = null,
    ) {
        val coercedZoom = zoomLevel.coerceIn(AutoMapCamera.MIN_ZOOM, AutoMapCamera.MAX_ZOOM)
        centerLat = lat
        centerLon = lon
        zoom = coercedZoom
        userLat = lat
        userLon = lon
        userHeading = bearing
        headingDegrees = bearing
        lastSpeedMps = speedMps
        maybeRequestCorridors()
        uiHandler.post { syncUser() }
        scheduleVehicleCameraFlush()
    }

    fun updateVisibleArea(area: Rect) {
        visibleArea = area
        presenceBadge?.setVisibleArea(area)
        scheduleVehicleCameraFlush()
    }

    fun updatePois(
        newPois: List<Poi>,
        effectiveEnergyTypes: Set<String>,
        effectivePowerLevels: Set<Int>,
        availability: Map<String, StationAvailabilitySummary>,
        selectedId: String?,
    ) {
        lastPois = newPois
        this.effectiveEnergyTypes = effectiveEnergyTypes
        this.effectivePowerLevels = effectivePowerLevels
        availabilityByPoiId = availability
        selectedPoiId = selectedId
        uiHandler.post { syncPois() }
    }

    fun updateTraffic(events: List<TrafficEvent>) {
        lastTrafficEvents = events
        uiHandler.post { syncTraffic() }
    }

    fun updateSearchRadius(centerLat: Double, centerLon: Double, radiusKm: Double?) {
        searchRadiusCenterLat = centerLat
        searchRadiusCenterLon = centerLon
        searchRadiusKm = radiusKm
        uiHandler.post { syncSearchRadius() }
    }

    fun findPoisAt(screenX: Float, screenY: Float): List<Poi> =
        AutoMapPoiHitTest.findPoisAt(
            screenX = screenX,
            screenY = screenY,
            pois = lastPois,
            mapLat = centerLat,
            mapLon = centerLon,
            zoom = zoom,
            mapBearingDegrees = AutoMapHeading.effectiveBearing(orientationMode, headingDegrees),
            centerPxX = centerPxX(),
            centerPxY = centerPxY(),
            visibleArea = visibleArea,
        )

    fun centerPxX(): Double = followFocalPoint().x
    fun centerPxY(): Double = followFocalPoint().y

    fun attachSurface(container: SurfaceContainer) {
        surfaceContainer = container
        val surface = container.surface
        if (surface == null || !surface.isValid) {
            Log.w(logTag, "attachSurface: invalid surface")
            return
        }
        val surfaceId = System.identityHashCode(surface)
        uiHandler.post {
            try {
                val hasLive = virtualDisplay != null && mapView != null && mapLibreMap != null
                val action = MapLibreAaAttachPolicy.decide(
                    hasLiveMap = hasLive,
                    previousSurfaceIdentity = attachedSurfaceIdentity,
                    previousWidth = attachedWidth,
                    previousHeight = attachedHeight,
                    previousDpi = attachedDpi,
                    newSurfaceIdentity = surfaceId,
                    newWidth = container.width.coerceAtLeast(1),
                    newHeight = container.height.coerceAtLeast(1),
                    newDpi = container.dpi.coerceAtLeast(160),
                    newSurfaceValid = surface.isValid,
                    surfacePaused = surfacePaused,
                )
                when (action) {
                    MapLibreAaAttachPolicy.Action.Reuse -> {
                        Log.i(logTag, "VirtualDisplay reused ${container.width}x${container.height}")
                        flushVehicleCamera(styleJustLoaded = false)
                    }
                    MapLibreAaAttachPolicy.Action.Resize -> {
                        resizeVirtualDisplay(container, surface, surfaceId)
                    }
                    MapLibreAaAttachPolicy.Action.RebindSurface -> {
                        if (!rebindVirtualDisplay(container, surface, surfaceId)) {
                            detachSurfaceInternal(keepWarm = false)
                            createVirtualDisplayMap(container, surface, surfaceId)
                        }
                    }
                    MapLibreAaAttachPolicy.Action.PauseKeepAlive -> {
                        pauseSurfaceInternal()
                    }
                    MapLibreAaAttachPolicy.Action.Recreate -> {
                        detachSurfaceInternal(keepWarm = false)
                        createVirtualDisplayMap(container, surface, surfaceId)
                    }
                }
            } catch (e: Exception) {
                Log.e(logTag, "Failed to attach VirtualDisplay MapView", e)
                detachSurfaceInternal(keepWarm = false)
                onFatalError?.invoke()
            }
        }
    }

    /**
     * Surface lost while the screen may come back — keep MapView / Presentation warm.
     * Full teardown happens in [detachSurface] / [release].
     */
    fun onSurfaceDestroyed() {
        uiHandler.post { pauseSurfaceInternal() }
    }

    fun detachSurface() {
        uiHandler.post { detachSurfaceInternal(keepWarm = false) }
    }

    /** Idempotent: corridor listener + surface + scope. Safe across repeated open/close. */
    fun release() {
        uiHandler.removeCallbacks(styleRetryRunnable)
        uiHandler.removeCallbacks(cameraFlushRunnable)
        resourceGuard.release()
        detachSurfaceInternal(keepWarm = false)
        MapLibreAaDebugMetrics.reset()
        cameraScheduler.reset()
        styleFailAttempt = 0
    }

    private fun scheduleVehicleCameraFlush() {
        uiHandler.removeCallbacks(cameraFlushRunnable)
        uiHandler.post(cameraFlushRunnable)
    }

    private fun flushVehicleCamera(styleJustLoaded: Boolean) {
        val map = mapLibreMap ?: return
        val bearingForMode = AutoMapHeading.effectiveBearing(orientationMode, headingDegrees)
        val output = if (styleJustLoaded) {
            cameraScheduler.onStyleLoaded(centerLat, centerLon, zoom, bearingForMode)
        } else {
            cameraScheduler.onFix(
                MapLibreAaCameraScheduler.Input(
                    lat = centerLat,
                    lon = centerLon,
                    zoom = zoom,
                    rawBearingDegrees = bearingForMode,
                    speedMps = lastSpeedMps,
                    styleJustLoaded = false,
                ),
            )
        }
        if (!output.apply && !styleJustLoaded) {
            // Padding-only refresh when visible area changes without a vehicle move.
            applyPaddingOnlyIfNeeded(map)
            return
        }
        applyCameraOutput(map, output)
    }

    private fun applyPaddingOnlyIfNeeded(map: MapLibreMap) {
        val padding = AutoMapFollowFocalPoint.mapLibrePadding(
            visibleArea = visibleArea,
            surfaceWidth = surfaceContainer?.width ?: attachedWidth.coerceAtLeast(1),
            surfaceHeight = surfaceContainer?.height ?: attachedHeight.coerceAtLeast(1),
            headingUp = orientationMode == MapOrientationMode.HeadingUp,
        )
        val padChanged = map.cameraPosition.padding?.let { existing ->
            existing.size < 4 ||
                existing[0].toInt() != padding.left ||
                existing[1].toInt() != padding.top ||
                existing[2].toInt() != padding.right ||
                existing[3].toInt() != padding.bottom
        } ?: true
        if (!padChanged) return
        val current = map.cameraPosition
        val cameraPosition = CameraPosition.Builder(current)
            .padding(
                padding.left.toDouble(),
                padding.top.toDouble(),
                padding.right.toDouble(),
                padding.bottom.toDouble(),
            )
            .tilt(0.0)
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(cameraPosition))
    }

    private fun applyCameraOutput(map: MapLibreMap, output: MapLibreAaCameraScheduler.Output) {
        val padding = AutoMapFollowFocalPoint.mapLibrePadding(
            visibleArea = visibleArea,
            surfaceWidth = surfaceContainer?.width ?: attachedWidth.coerceAtLeast(1),
            surfaceHeight = surfaceContainer?.height ?: attachedHeight.coerceAtLeast(1),
            headingUp = orientationMode == MapOrientationMode.HeadingUp,
        )
        val cameraPosition = CameraPosition.Builder()
            .target(LatLng(output.lat, output.lon))
            .zoom(output.zoom.toDouble())
            .bearing(output.bearingDegrees.toDouble())
            .tilt(0.0)
            .padding(
                padding.left.toDouble(),
                padding.top.toDouble(),
                padding.right.toDouble(),
                padding.bottom.toDouble(),
            )
            .build()
        val update = CameraUpdateFactory.newCameraPosition(cameraPosition)
        if (output.animate) {
            // Linear interpolation: MapLibre easeCamera uses interpolator; duration matched to fix gap.
            map.easeCamera(update, output.durationMs)
        } else {
            map.moveCamera(update)
        }
    }

    private fun resizeVirtualDisplay(
        container: SurfaceContainer,
        surface: Surface,
        surfaceId: Int,
    ) {
        val vd = virtualDisplay ?: run {
            createVirtualDisplayMap(container, surface, surfaceId)
            return
        }
        val w = container.width.coerceAtLeast(1)
        val h = container.height.coerceAtLeast(1)
        val dpi = container.dpi.coerceAtLeast(160)
        try {
            vd.resize(w, h, dpi)
            attachedWidth = w
            attachedHeight = h
            attachedDpi = dpi
            attachedSurfaceIdentity = surfaceId
            surfacePaused = false
            Log.i(logTag, "VirtualDisplay resized ${w}x${h} dpi=$dpi")
            flushVehicleCamera(styleJustLoaded = false)
        } catch (e: Exception) {
            Log.w(logTag, "resize failed; recreating", e)
            detachSurfaceInternal(keepWarm = false)
            createVirtualDisplayMap(container, surface, surfaceId)
        }
    }

    private fun rebindVirtualDisplay(
        container: SurfaceContainer,
        surface: Surface,
        surfaceId: Int,
    ): Boolean {
        val vd = virtualDisplay ?: return false
        val w = container.width.coerceAtLeast(1)
        val h = container.height.coerceAtLeast(1)
        val dpi = container.dpi.coerceAtLeast(160)
        return try {
            vd.setSurface(surface)
            if (w != attachedWidth || h != attachedHeight || dpi != attachedDpi) {
                vd.resize(w, h, dpi)
            }
            attachedWidth = w
            attachedHeight = h
            attachedDpi = dpi
            attachedSurfaceIdentity = surfaceId
            surfacePaused = false
            mapView?.onStart()
            mapView?.onResume()
            Log.i(logTag, "VirtualDisplay rebound ${w}x${h} dpi=$dpi")
            flushVehicleCamera(styleJustLoaded = false)
            true
        } catch (e: Exception) {
            Log.w(logTag, "setSurface/resize rebind failed; will recreate", e)
            false
        }
    }

    private fun pauseSurfaceInternal() {
        if (virtualDisplay == null && mapView == null) return
        try {
            virtualDisplay?.setSurface(null)
        } catch (e: Exception) {
            Log.w(logTag, "setSurface(null) failed", e)
        }
        try {
            mapView?.onPause()
            mapView?.onStop()
        } catch (e: Exception) {
            Log.w(logTag, "mapView pause failed", e)
        }
        attachedSurfaceIdentity = null
        surfacePaused = true
        surfaceContainer = null
        Log.i(logTag, "VirtualDisplay paused (map kept alive)")
    }

    private fun createVirtualDisplayMap(
        container: SurfaceContainer,
        surface: Surface,
        surfaceId: Int,
    ) {
        MapLibreAaDebugMetrics.onAttachStarted()
        ensureAmbientCacheLimit()
        val displayManager = carContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val w = container.width.coerceAtLeast(1)
        val h = container.height.coerceAtLeast(1)
        val dpi = container.dpi.coerceAtLeast(160)
        val vd = displayManager.createVirtualDisplay(
            "GastonMapLibreGl-$logTag",
            w,
            h,
            dpi,
            surface,
            0,
        )
        virtualDisplay = vd
        attachedSurfaceIdentity = surfaceId
        attachedWidth = w
        attachedHeight = h
        attachedDpi = dpi
        surfacePaused = false
        val pres = MapPresentation(carContext, vd.display)
        presentation = pres
        pres.show()
        mapView = pres.mapView
        presenceBadge = pres.presenceBadge
        bindPresenceBadge(pres.presenceBadge)
        mapView?.onCreate(null)
        mapView?.onStart()
        mapView?.onResume()
        runCatching { mapView?.setMaximumFps(MAX_FPS) }
        installDebugFrameListener(pres.mapView)
        installFailListener(pres.mapView)
        val url = styleUrl.ifBlank {
            resolveAutoMapStyleUrl(
                GlobalContext.get().get<SettingsManager>().settings.value,
                carContext,
            )
        }.also { styleUrl = it }
        mapView?.getMapAsync { map ->
            mapLibreMap = map
            configureMapUi(map)
            map.setStyle(Style.Builder().fromUri(url)) { style ->
                onStyleLoaded(style)
            }
            flushVehicleCamera(styleJustLoaded = true)
        }
        Log.i(logTag, "VirtualDisplay MapView attached ${w}x${h} style=$url")
    }

    private fun configureMapUi(map: MapLibreMap) {
        map.uiSettings.setAllGesturesEnabled(false)
        map.uiSettings.isCompassEnabled = false
        map.uiSettings.isLogoEnabled = true
        map.uiSettings.isAttributionEnabled = true
        map.uiSettings.isRotateGesturesEnabled = false
        map.uiSettings.isTiltGesturesEnabled = false
        runCatching { map.setPrefetchZoomDelta(PREFETCH_ZOOM_DELTA) }
    }

    private fun detachSurfaceInternal(keepWarm: Boolean) {
        uiHandler.removeCallbacks(styleRetryRunnable)
        removeDebugFrameListener()
        removeFailListener()
        if (keepWarm) {
            pauseSurfaceInternal()
            return
        }
        try {
            presentation?.dismiss()
        } catch (e: Exception) {
            Log.w(logTag, "presentation dismiss failed", e)
        }
        presentation = null
        presenceBadge = null
        try {
            mapView?.onPause()
            mapView?.onStop()
            mapView?.onDestroy()
        } catch (e: Exception) {
            Log.w(logTag, "mapView teardown failed", e)
        }
        mapView = null
        mapLibreMap = null
        styleReady = false
        cameraScheduler.reset()
        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            Log.w(logTag, "virtualDisplay release failed", e)
        }
        virtualDisplay = null
        attachedSurfaceIdentity = null
        attachedWidth = 0
        attachedHeight = 0
        attachedDpi = 0
        surfacePaused = false
    }

    private fun onStyleLoaded(style: Style) {
        styleReady = true
        styleFailAttempt = 0
        uiHandler.removeCallbacks(styleRetryRunnable)
        MapLibreAaDebugMetrics.onStyleLoaded()
        MapLibreAaStylePatcher.applyLabelReadability(style)
        val map = mapLibreMap ?: return
        MapLibreSharedHelper.initPoiLayer(map)
        MapLibreSharedHelper.initUserLocationLayer(carContext, map)
        MapLibreAaStylePatcher.applyPoiIconViewportAlignment(style, MapLibreSharedHelper.POI_LAYER_ID)
        syncPois()
        syncTraffic()
        syncCorridors()
        syncSearchRadius()
        syncUser()
        flushVehicleCamera(styleJustLoaded = true)
        maybeRequestCorridors()
    }

    private fun onStyleLoadFailed(error: String) {
        Log.e(logTag, "Map style/load failed: $error")
        val decision = MapLibreAaStyleLoadPolicy.decide(
            attemptZeroBased = styleFailAttempt,
            styleAlreadyLoaded = styleReady,
        )
        styleFailAttempt = decision.nextAttempt
        when (decision.action) {
            MapLibreAaStyleLoadPolicy.Action.KeepCachedStyle,
            MapLibreAaStyleLoadPolicy.Action.Retry,
            -> {
                Log.w(
                    logTag,
                    "Style failure → ${decision.action} in ${decision.retryDelayMs}ms " +
                        "(attempt=$styleFailAttempt, cached=$styleReady)",
                )
                uiHandler.removeCallbacks(styleRetryRunnable)
                uiHandler.postDelayed(styleRetryRunnable, decision.retryDelayMs)
            }
            MapLibreAaStyleLoadPolicy.Action.SessionFallback -> {
                Log.e(logTag, "Style retries exhausted; session fallback (not persisting Raster)")
                onFatalError?.invoke()
            }
        }
    }

    private fun retryStyleLoad() {
        val url = styleUrl.ifBlank { return }
        val map = mapLibreMap
        if (map == null) {
            Log.w(logTag, "retryStyleLoad: no map yet")
            return
        }
        Log.i(logTag, "Retrying style load: $url")
        map.setStyle(Style.Builder().fromUri(url)) { style ->
            onStyleLoaded(style)
        }
    }

    private fun syncPois() {
        val map = mapLibreMap ?: return
        if (!styleReady) return
        val weatherActive = lastPois.any { it.poiCategory == PoiCategory.Weather }
        if (weatherActive && rainViewerTileUrl == null) {
            hostScope.launch {
                val url = runCatching {
                    GlobalContext.getOrNull()?.get<RainViewerMapsClient>()?.latestRadarFrame()?.tileUrlTemplate
                }.getOrNull()
                if (url != null) {
                    rainViewerTileUrl = url
                    uiHandler.post { syncPois() }
                }
            }
        }
        MapLibreSharedHelper.syncRainViewerLayer(
            map = map,
            tileUrlTemplate = if (weatherActive) rainViewerTileUrl else null,
        )
        val stationPois = lastPois.filter { it.poiCategory != PoiCategory.Traffic }
        MapLibreSharedHelper.syncPoiLayer(
            context = carContext,
            map = map,
            pois = stationPois,
            selectedPoiId = selectedPoiId,
            availabilityByPoiId = availabilityByPoiId,
            effectiveEnergyTypes = effectiveEnergyTypes,
            effectivePowerLevels = effectivePowerLevels,
            sizeProvider = { _, isSelected ->
                val base = AutoSurfaceRenderer.POI_MARKER_WIDTH_PX
                if (isSelected) base + 8 else base
            },
        )
    }

    private fun syncTraffic() {
        val map = mapLibreMap ?: return
        if (!styleReady) return
        MapLibreSharedHelper.syncTrafficLayer(map, lastTrafficEvents)
    }

    private fun syncCorridors() {
        val map = mapLibreMap ?: return
        if (!styleReady) return
        val radarOn = runCatching {
            GlobalContext.getOrNull()?.get<SettingsManager>()?.settings?.value?.isRadarMapLayerOn() == true
        }.getOrDefault(false)
        val draw = RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(radarOn)
        val rings = if (draw) RadarCorridorStore.rings.value else emptyList()
        MapLibreSharedHelper.syncRadarRoadCorridorLayer(map, rings)
    }

    private fun maybeRequestCorridors() {
        val radarOn = runCatching {
            GlobalContext.getOrNull()?.get<SettingsManager>()?.settings?.value?.isRadarMapLayerOn() == true
        }.getOrDefault(false)
        if (RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(radarOn)) {
            RadarCorridorStore.request(centerLat, centerLon)
        }
    }

    private fun syncSearchRadius() {
        val map = mapLibreMap ?: return
        if (!styleReady) return
        MapLibreSharedHelper.syncSearchRadiusLayer(
            map = map,
            centerLat = searchRadiusCenterLat,
            centerLon = searchRadiusCenterLon,
            radiusKm = searchRadiusKm,
        )
    }

    private fun syncUser() {
        val map = mapLibreMap ?: return
        if (!styleReady) return
        MapLibreSharedHelper.syncUserLocationLayer(
            context = carContext,
            map = map,
            userLat = userLat,
            userLon = userLon,
            userHeading = userHeading,
        )
    }

    private fun followFocalPoint(): AutoMapFollowFocalPoint.FocalPoint =
        AutoMapFollowFocalPoint.focalPointPx(
            visibleArea = visibleArea,
            surfaceWidth = surfaceContainer?.width ?: attachedWidth.coerceAtLeast(800),
            surfaceHeight = surfaceContainer?.height ?: attachedHeight.coerceAtLeast(480),
            headingUp = orientationMode == MapOrientationMode.HeadingUp,
        )

    private fun bindPresenceBadge(badge: DangerZonePresenceBadgeView) {
        badge.setVisibleArea(visibleArea)
        try {
            val store = GlobalContext.getOrNull()?.get<DangerZoneHudStore>()
            if (store != null) {
                badge.bindHudStore(store)
            }
        } catch (e: Exception) {
            Log.w(logTag, "Failed to bind danger-zone HUD store", e)
        }
    }

    private fun ensureAmbientCacheLimit() {
        if (!ambientCacheConfigured.compareAndSet(false, true)) return
        runCatching {
            OfflineManager.getInstance(carContext).setMaximumAmbientCacheSize(
                AMBIENT_CACHE_BYTES,
                object : OfflineManager.FileSourceCallback {
                    override fun onSuccess() {
                        Log.i(logTag, "Ambient tile cache capped at ${AMBIENT_CACHE_BYTES / (1024 * 1024)} MiB")
                    }

                    override fun onError(message: String) {
                        Log.w(logTag, "setMaximumAmbientCacheSize: $message")
                    }
                },
            )
        }.onFailure { e ->
            Log.w(logTag, "Ambient cache configure failed", e)
            ambientCacheConfigured.set(false)
        }
    }

    private fun installDebugFrameListener(view: MapView) {
        if (!BuildConfig.DEBUG) return
        removeDebugFrameListener()
        val listener = MapView.OnDidFinishRenderingFrameListener { fully, encodingMs, _ ->
            MapLibreAaDebugMetrics.onFrame(fully, encodingMs)
        }
        frameListener = listener
        view.addOnDidFinishRenderingFrameListener(listener)
    }

    private fun removeDebugFrameListener() {
        val listener = frameListener ?: return
        mapView?.removeOnDidFinishRenderingFrameListener(listener)
        frameListener = null
    }

    private fun installFailListener(view: MapView) {
        removeFailListener()
        val listener = MapView.OnDidFailLoadingMapListener { error ->
            uiHandler.post { onStyleLoadFailed(error ?: "unknown") }
        }
        failListener = listener
        view.addOnDidFailLoadingMapListener(listener)
    }

    private fun removeFailListener() {
        val listener = failListener ?: return
        mapView?.removeOnDidFailLoadingMapListener(listener)
        failListener = null
    }

    private inner class MapPresentation(
        context: Context,
        display: Display,
    ) : Presentation(context, display) {
        lateinit var mapView: MapView
        lateinit var presenceBadge: DangerZonePresenceBadgeView

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val root = FrameLayout(context)
            mapView = MapView(context)
            presenceBadge = DangerZonePresenceBadgeView(context).apply {
                visibility = View.GONE
            }
            root.addView(
                mapView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            root.addView(
                presenceBadge,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            setContentView(root)
        }
    }

    companion object {
        private const val MAX_FPS = 30
        private const val PREFETCH_ZOOM_DELTA = 2
        /** Sensible on-device ambient cache (~100 MiB) for OpenFreeMap tiles. */
        private const val AMBIENT_CACHE_BYTES = 100L * 1024L * 1024L
    }
}
