package fr.geoking.gaston.radar

import android.os.Handler
import android.os.Looper
import android.util.Log
import fr.geoking.gaston.aac.DangerZoneRepository
import fr.geoking.gaston.aac.RadarCorridorOverlay
import fr.geoking.gaston.api.GastonApiCredentials
import fr.geoking.gaston.di.MapModuleLoader
import fr.geoking.gaston.road.RoadGeometryFailureKind
import fr.geoking.gaston.road.RoadGeometryUnavailableException
import fr.geoking.gaston.shared.location.haversineKm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Corridor polygon colours shared by phone and Android Auto maps.
 *
 * Aligned with the web radar map (`danger-fill` / `danger-outline`: #e53935 / #c62828) —
 * semi-transparent danger red/orange, **never black** casing (GAS-39).
 */
object RadarCorridorStyle {
    /** Web `danger-fill` #e53935 — opaque RGB for MapLibre [fillColor] + [FILL_OPACITY]. */
    val FILL_RGB = 0xFFE53935.toInt()
    /** Slightly above web 0.22 so phone/AA stay readable on light and dark basemaps. */
    const val FILL_OPACITY = 0.28f
    /** Canvas / Google Maps ARGB ≈ [FILL_OPACITY] of #e53935. */
    val FILL_ARGB = 0x47E53935

    /** Web `danger-outline` #c62828 — red outline, not black. */
    val STROKE_ARGB = 0xE6C62828.toInt()
    val STROKE_RGB = 0xFFC62828.toInt()
    const val STROKE_OPACITY = 0.85f
    /** Thin outline — thick dark strokes read as “black borders” on road casings. */
    const val LINE_WIDTH = 2.5f

    /** Synthetic ribbon (rare): amber danger tint, still not black/blue. */
    val SYNTHETIC_FILL_RGB = 0xFFFB8C00.toInt()
    val SYNTHETIC_FILL_ARGB = 0x47FB8C00
    val SYNTHETIC_STROKE_ARGB = 0xE6EF6C00.toInt()
    val SYNTHETIC_STROKE_RGB = 0xFFEF6C00.toInt()

    fun fillArgb(synthetic: Boolean): Int =
        if (synthetic) SYNTHETIC_FILL_ARGB else FILL_ARGB

    fun strokeArgb(synthetic: Boolean): Int =
        if (synthetic) SYNTHETIC_STROKE_ARGB else STROKE_ARGB
}

/** Why corridor rings are missing — machine-readable for debug; UI maps to a short FR string. */
enum class CorridorUnavailableReason {
    None,
    Unconfigured,
    MalformedKey,
    Unauthorized,
    Network,
    Unknown,
}

data class RadarCorridorAvailability(
    val unavailable: Boolean = false,
    val reason: CorridorUnavailableReason = CorridorUnavailableReason.None,
    /** Debug detail (status / exception message) — not shown on the map. */
    val detail: String? = null,
)

/**
 * Process-wide source of backend approach corridor polygons for map overlays
 * (phone MapLibre / Google Maps / Android Auto) when Zone de danger is shown.
 *
 * Rings come from Worker tiles / `/v1/radar-roads` via [DangerZoneRepository] —
 * never from Overpass walks. Alert detection does **not** use this store; it evaluates
 * [DangerZone.approachPaths] via [fr.geoking.gaston.aac.DangerZoneEvaluator] independently.
 *
 * Failed loads use [RadarCorridorRetryPolicy]: progressive backoff for transient errors,
 * session stop for 401/403/unconfigured, no parallel in-flight fetches, and no polling
 * while the radar layer is off or the app is in background.
 */
object RadarCorridorStore {
    private const val TAG = "RadarCorridorStore"
    private const val MIN_MOVE_KM = 0.5
    private const val MIN_INTERVAL_MS = 20_000L
    /**
     * Map corridor query radius (GAS-39). Must cover a typical zoomed-out phone viewport
     * (~Thionville↔Maizières overview); enrich uses the same circle.
     */
    internal const val RADIUS_KM = 12.0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val redrawListeners = CopyOnWriteArrayList<() -> Unit>()
    private val _rings = MutableStateFlow<List<RadarCorridorOverlay>>(emptyList())
    val rings: StateFlow<List<RadarCorridorOverlay>> = _rings.asStateFlow()

    private val _availability = MutableStateFlow(RadarCorridorAvailability())
    val availability: StateFlow<RadarCorridorAvailability> = _availability.asStateFlow()

    internal val retryPolicy = RadarCorridorRetryPolicy()

    private var lastLat = Double.NaN
    private var lastLon = Double.NaN
    private var lastAtMs = 0L
    private var pendingLat = Double.NaN
    private var pendingLon = Double.NaN
    private var retryGeneration = 0

    /** AA canvas renderers: register so a completed fetch triggers a redraw. */
    fun addRedrawListener(listener: () -> Unit) {
        redrawListeners.addIfAbsent(listener)
    }

    fun removeRedrawListener(listener: () -> Unit) {
        redrawListeners.remove(listener)
    }

    /**
     * Drop published rings and throttle / retry state so the next [request] can fetch.
     * Call when Zone de danger turns off, or when it turns back on after a mode switch.
     * Amenity re-enable counts as a manual retry (clears permanent auth/config stop).
     */
    @Synchronized
    fun clear(reason: String = "clear") {
        lastLat = Double.NaN
        lastLon = Double.NaN
        lastAtMs = 0L
        pendingLat = Double.NaN
        pendingLon = Double.NaN
        retryGeneration++
        retryPolicy.reset()
        if (reason == "amenityOn") {
            retryPolicy.allowManualRetry()
        }
        _availability.value = RadarCorridorAvailability()
        if (_rings.value.isNotEmpty()) {
            Log.i(TAG, "clear rings=${_rings.value.size} reason=$reason")
            publishRings(emptyList())
        }
    }

    /**
     * Process foreground / background. Background cancels scheduled retries and blocks
     * new automatic fetches; returning to foreground may resume a spaced retry.
     */
    fun setAppInForeground(foreground: Boolean) {
        val wasForeground = retryPolicy.isAppInForeground()
        retryPolicy.setAppInForeground(foreground)
        if (!foreground) {
            synchronized(this) { retryGeneration++ }
            Log.d(TAG, "app background — cancel corridor retries")
            return
        }
        if (!wasForeground && foreground) {
            maybeResumeAfterForeground()
        }
    }

    /** Network became available again — reset transient spacing and retry if still needed. */
    fun onNetworkAvailable() {
        if (retryPolicy.isPermanentStop()) return
        retryPolicy.onNetworkRestored()
        val coords = synchronized(this) {
            if (!_availability.value.unavailable) return
            if (lastLat.isNaN() || lastLon.isNaN()) return
            if (!RadarMapOverlayPolicy.shouldDrawCorridorsOnMap()) return
            if (!retryPolicy.isAppInForeground()) return
            lastAtMs = 0L
            lastLat to lastLon
        }
        Log.i(TAG, "network restored — corridor retry at (${coords.first},${coords.second})")
        request(coords.first, coords.second)
    }

    /** Cheap + throttled: call on every location / camera update. */
    @Synchronized
    fun request(lat: Double, lon: Double) {
        // Overlay rings follow Zone de danger / radar amenity; alert detection never reads this store.
        if (!RadarMapOverlayPolicy.shouldDrawCorridorsOnMap()) {
            clear(reason = "radarFlagOff")
            return
        }
        when (val gate = retryPolicy.gate(lat, lon)) {
            is RadarCorridorRetryPolicy.Gate.BlockedInFlight -> {
                pendingLat = lat
                pendingLon = lon
                Log.d(TAG, "defer request inFlight at ($lat,$lon)")
                return
            }
            is RadarCorridorRetryPolicy.Gate.BlockedPermanent -> {
                Log.d(TAG, "skip request permanentStop at ($lat,$lon)")
                return
            }
            is RadarCorridorRetryPolicy.Gate.BlockedBackground -> {
                pendingLat = lat
                pendingLon = lon
                Log.d(TAG, "skip request background at ($lat,$lon)")
                return
            }
            is RadarCorridorRetryPolicy.Gate.BlockedBackoff -> {
                // Map movement must not bypass spacing; keep latest center for the spaced retry.
                pendingLat = lat
                pendingLon = lon
                lastLat = lat
                lastLon = lon
                Log.d(TAG, "skip request backoff remainingMs=${gate.remainingMs} at ($lat,$lon)")
                return
            }
            RadarCorridorRetryPolicy.Gate.Allowed -> Unit
        }
        val now = System.currentTimeMillis()
        val moved = lastLat.isNaN() || haversineKm(lat, lon, lastLat, lastLon) >= MIN_MOVE_KM
        // Re-ask periodically too: each call enriches a few more zones.
        if (!moved && now - lastAtMs < MIN_INTERVAL_MS && !_availability.value.unavailable) {
            Log.d(TAG, "skip request throttle rings=${_rings.value.size} at ($lat,$lon)")
            return
        }
        if (!retryPolicy.tryBeginFetch()) {
            pendingLat = lat
            pendingLon = lon
            Log.d(TAG, "defer request race inFlight at ($lat,$lon)")
            return
        }
        lastLat = lat
        lastLon = lon
        lastAtMs = now
        pendingLat = Double.NaN
        pendingLon = Double.NaN
        Log.i(TAG, "fetch start at ($lat,$lon) radiusKm=$RADIUS_KM prevRings=${_rings.value.size}")
        scope.launch {
            try {
                MapModuleLoader.ensureLoaded()
                val repo = GlobalContext.get().get<DangerZoneRepository>()
                val rings = repo.roadCorridorRingsNear(lat, lon, RADIUS_KM)
                val fetchError = repo.lastCorridorFetchError
                val fetchKind = repo.lastCorridorFetchKind
                Log.i(
                    TAG,
                    "corridor fetch rings=${rings.size} at ($lat,$lon)" +
                        (fetchError?.let { " error=$it kind=$fetchKind" } ?: ""),
                )
                when (RadarCorridorLoadDecision.decide(rings.size, fetchError)) {
                    RadarCorridorLoadDecision.Action.SuccessWithRings -> {
                        publishRings(rings)
                        retryPolicy.onSuccess()
                        _availability.value = RadarCorridorAvailability()
                    }
                    RadarCorridorLoadDecision.Action.SuccessEmpty -> {
                        publishRings(emptyList())
                        retryPolicy.onSuccess()
                        _availability.value = RadarCorridorAvailability()
                    }
                    RadarCorridorLoadDecision.Action.FailureKeepRingsAndRetry -> {
                        publishRings(rings)
                        handleFailure(detail = fetchError!!, kind = fetchKind, lat = lat, lon = lon)
                    }
                    RadarCorridorLoadDecision.Action.FailureEmptyAndRetry -> {
                        handleFailure(detail = fetchError!!, kind = fetchKind, lat = lat, lon = lon)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Corridor refresh failed", e)
                val typed = e as? RoadGeometryUnavailableException
                val detail = GastonApiCredentials.sanitizeMessage(e.message ?: e.javaClass.simpleName)
                handleFailure(detail = detail, kind = typed?.kind, lat = lat, lon = lon)
            } finally {
                val replay: Pair<Double, Double>?
                synchronized(this@RadarCorridorStore) {
                    retryPolicy.endFetch()
                    if (!pendingLat.isNaN() && !pendingLon.isNaN()) {
                        val pLat = pendingLat
                        val pLon = pendingLon
                        pendingLat = Double.NaN
                        pendingLon = Double.NaN
                        replay = pLat to pLon
                    } else {
                        replay = null
                    }
                }
                // Replay goes through gate — backoff / permanent / background still apply.
                replay?.let { (rLat, rLon) -> request(rLat, rLon) }
            }
        }
    }

    /**
     * Dev: force-recompute the corridor for the danger zone nearest to [lat]/[lon], then
     * republish rings so phone / AA maps refresh immediately. Counts as a manual retry.
     */
    fun recalculateAt(
        lat: Double,
        lon: Double,
        onDone: ((matched: Boolean, ringCount: Int, synthetic: Boolean, error: Boolean) -> Unit)? = null,
    ) {
        retryPolicy.allowManualRetry()
        scope.launch {
            if (!retryPolicy.tryBeginFetch()) {
                mainHandler.post { onDone?.invoke(false, 0, false, true) }
                return@launch
            }
            try {
                MapModuleLoader.ensureLoaded()
                val repo = GlobalContext.get().get<DangerZoneRepository>()
                val result = repo.recalculateCorridorNear(lat, lon)
                val rings = repo.roadCorridorRingsNear(lat, lon, RADIUS_KM)
                Log.i(
                    TAG,
                    "recalculated zone=${result.zoneId} rings=${result.ringCount} " +
                        "synthetic=${result.synthetic}; published ${rings.size}",
                )
                publishRings(rings)
                retryPolicy.onSuccess()
                _availability.value = RadarCorridorAvailability()
                lastLat = lat
                lastLon = lon
                lastAtMs = System.currentTimeMillis()
                mainHandler.post {
                    onDone?.invoke(result.matched, result.ringCount, result.synthetic, false)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Corridor recalculate failed", e)
                val typed = e as? RoadGeometryUnavailableException
                val detail = GastonApiCredentials.sanitizeMessage(e.message ?: e.javaClass.simpleName)
                handleFailure(detail = detail, kind = typed?.kind, lat = lat, lon = lon)
                mainHandler.post { onDone?.invoke(false, 0, false, true) }
            } finally {
                retryPolicy.endFetch()
            }
        }
    }

    private fun handleFailure(
        detail: String,
        lat: Double,
        lon: Double,
        kind: RoadGeometryFailureKind? = null,
    ) {
        val safeDetail = GastonApiCredentials.sanitizeMessage(detail)
        val reason = RadarCorridorUnavailableUi.classifyFailure(safeDetail, kind)
        _availability.value = RadarCorridorAvailability(
            unavailable = true,
            reason = reason,
            detail = safeDetail,
        )
        val retryKind = retryPolicy.classify(safeDetail, kind)
        val delayMs = retryPolicy.onFailure(retryKind, safeDetail, lat, lon)
        if (delayMs == RadarCorridorRetryPolicy.NO_AUTO_RETRY) {
            synchronized(this) { retryGeneration++ }
            Log.i(TAG, "permanent corridor failure — stop auto retry detail=$safeDetail kind=$kind")
            return
        }
        scheduleIdleRetry(delayMs)
    }

    private fun scheduleIdleRetry(delayMs: Long) {
        val gen = synchronized(this) { ++retryGeneration }
        val wait = delayMs.coerceAtLeast(0L)
        scope.launch {
            delay(wait)
            val coords = synchronized(this@RadarCorridorStore) {
                if (gen != retryGeneration) return@synchronized null
                if (retryPolicy.isInFlight()) return@synchronized null
                if (retryPolicy.isPermanentStop()) return@synchronized null
                if (!retryPolicy.isAppInForeground()) return@synchronized null
                if (!RadarMapOverlayPolicy.shouldDrawCorridorsOnMap()) return@synchronized null
                // Allow retry even when some rings are already on screen (cached corridors for
                // other radars). Skipping here left failed nearby loads stuck until the user moved.
                if (!_availability.value.unavailable) return@synchronized null
                val lat = if (!pendingLat.isNaN()) pendingLat else lastLat
                val lon = if (!pendingLon.isNaN()) pendingLon else lastLon
                if (lat.isNaN() || lon.isNaN()) return@synchronized null
                // Do not zero lastAtMs to bypass spacing — policy gate owns timing.
                lat to lon
            } ?: return@launch
            val (lat, lon) = coords
            Log.i(TAG, "spaced retry after failure at ($lat,$lon) waitedMs=$wait")
            request(lat, lon)
        }
    }

    private fun maybeResumeAfterForeground() {
        val coords = synchronized(this) {
            if (!_availability.value.unavailable) return
            if (retryPolicy.isPermanentStop()) return
            if (!RadarMapOverlayPolicy.shouldDrawCorridorsOnMap()) return
            val lat = if (!pendingLat.isNaN()) pendingLat else lastLat
            val lon = if (!pendingLon.isNaN()) pendingLon else lastLon
            if (lat.isNaN() || lon.isNaN()) return
            lat to lon
        }
        val remaining = retryPolicy.remainingBackoffMs()
        if (remaining > 0L) {
            Log.i(TAG, "foreground resume — wait remainingMs=$remaining")
            scheduleIdleRetry(remaining)
        } else {
            Log.i(TAG, "foreground resume — corridor retry now")
            request(coords.first, coords.second)
        }
    }

    private fun publishRings(rings: List<RadarCorridorOverlay>) {
        val changed = _rings.value != rings
        _rings.value = rings
        if (changed) notifyRedrawListeners()
    }

    private fun notifyRedrawListeners() {
        val listeners = redrawListeners.toList()
        if (listeners.isEmpty()) return
        mainHandler.post {
            for (listener in listeners) {
                runCatching { listener() }
            }
        }
    }
}
