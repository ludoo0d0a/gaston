package fr.geoking.gaston.radar

import android.os.Handler
import android.os.Looper
import android.util.Log
import fr.geoking.gaston.aac.DangerZoneRepository
import fr.geoking.gaston.aac.RadarCorridorOverlay
import fr.geoking.gaston.di.MapModuleLoader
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
 * OSM road-following = blue; synthetic bearing ribbon (no OSM) = violet.
 */
object RadarCorridorStyle {
    /** ~40% blue fill — readable on light and dark basemaps without hiding the road. */
    const val FILL_ARGB = 0x662563EB
    val STROKE_ARGB = 0xFF1D4ED8.toInt()
    const val SYNTHETIC_FILL_ARGB = 0x667C3AED
    val SYNTHETIC_STROKE_ARGB = 0xFF6D28D9.toInt()

    fun fillArgb(synthetic: Boolean): Int =
        if (synthetic) SYNTHETIC_FILL_ARGB else FILL_ARGB

    fun strokeArgb(synthetic: Boolean): Int =
        if (synthetic) SYNTHETIC_STROKE_ARGB else STROKE_ARGB
}

/** Why corridor rings are missing — machine-readable for debug; UI maps to a short FR string. */
enum class CorridorUnavailableReason {
    None,
    Unconfigured,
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
 */
object RadarCorridorStore {
    private const val TAG = "RadarCorridorStore"
    private const val MIN_MOVE_KM = 0.5
    private const val MIN_INTERVAL_MS = 20_000L
    private const val RADIUS_KM = 8.0
    private const val RETRY_AFTER_FAILURE_MS = 8_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val redrawListeners = CopyOnWriteArrayList<() -> Unit>()
    private val _rings = MutableStateFlow<List<RadarCorridorOverlay>>(emptyList())
    val rings: StateFlow<List<RadarCorridorOverlay>> = _rings.asStateFlow()

    private val _availability = MutableStateFlow(RadarCorridorAvailability())
    val availability: StateFlow<RadarCorridorAvailability> = _availability.asStateFlow()

    private var lastLat = Double.NaN
    private var lastLon = Double.NaN
    private var lastAtMs = 0L
    private var inFlight = false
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
     * Drop published rings and throttle state so the next [request] always fetches.
     * Call when Zone de danger turns off, or when it turns back on after a mode switch.
     */
    @Synchronized
    fun clear(reason: String = "clear") {
        lastLat = Double.NaN
        lastLon = Double.NaN
        lastAtMs = 0L
        pendingLat = Double.NaN
        pendingLon = Double.NaN
        retryGeneration++
        _availability.value = RadarCorridorAvailability()
        if (_rings.value.isNotEmpty()) {
            Log.i(TAG, "clear rings=${_rings.value.size} reason=$reason")
            publishRings(emptyList())
        }
    }

    /** Cheap + throttled: call on every location / camera update. */
    @Synchronized
    fun request(lat: Double, lon: Double) {
        // Overlay rings follow Zone de danger / radar amenity; alert detection never reads this store.
        if (!RadarMapOverlayPolicy.shouldDrawCorridorsOnMap()) {
            clear(reason = "radarFlagOff")
            return
        }
        if (inFlight) {
            // Keep the latest camera center — a skipped idle request used to never retry.
            pendingLat = lat
            pendingLon = lon
            Log.d(TAG, "defer request inFlight at ($lat,$lon)")
            return
        }
        val now = System.currentTimeMillis()
        val moved = lastLat.isNaN() || haversineKm(lat, lon, lastLat, lastLon) >= MIN_MOVE_KM
        // Re-ask periodically too: each call enriches a few more zones.
        if (!moved && now - lastAtMs < MIN_INTERVAL_MS) {
            Log.d(TAG, "skip request throttle rings=${_rings.value.size} at ($lat,$lon)")
            return
        }
        inFlight = true
        lastLat = lat
        lastLon = lon
        lastAtMs = now
        Log.i(TAG, "fetch start at ($lat,$lon) radiusKm=$RADIUS_KM prevRings=${_rings.value.size}")
        scope.launch {
            try {
                MapModuleLoader.ensureLoaded()
                val repo = GlobalContext.get().get<DangerZoneRepository>()
                val rings = repo.roadCorridorRingsNear(lat, lon, RADIUS_KM)
                val fetchError = repo.lastCorridorFetchError
                Log.i(
                    TAG,
                    "published ${rings.size} corridor rings at ($lat,$lon)" +
                        (fetchError?.let { " error=$it" } ?: ""),
                )
                publishRings(rings)
                if (rings.isEmpty() && !fetchError.isNullOrBlank()) {
                    _availability.value = RadarCorridorAvailability(
                        unavailable = true,
                        reason = classifyFailure(null, fetchError),
                        detail = fetchError,
                    )
                    scheduleIdleRetry()
                } else {
                    _availability.value = RadarCorridorAvailability()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Corridor refresh failed", e)
                val detail = e.message ?: e.javaClass.simpleName
                _availability.value = RadarCorridorAvailability(
                    unavailable = true,
                    reason = classifyFailure(e, detail),
                    detail = detail,
                )
                // Allow a follow-up while the camera stays idle (no gesture).
                scheduleIdleRetry()
            } finally {
                val replay: Pair<Double, Double>?
                synchronized(this@RadarCorridorStore) {
                    inFlight = false
                    if (!pendingLat.isNaN() && !pendingLon.isNaN()) {
                        val pLat = pendingLat
                        val pLon = pendingLon
                        pendingLat = Double.NaN
                        pendingLon = Double.NaN
                        // Bypass throttle for the deferred camera center.
                        lastAtMs = 0L
                        replay = pLat to pLon
                    } else {
                        replay = null
                    }
                }
                replay?.let { (rLat, rLon) -> request(rLat, rLon) }
            }
        }
    }

    /**
     * Dev: force-recompute the corridor for the danger zone nearest to [lat]/[lon], then
     * republish rings so phone / AA maps refresh immediately.
     */
    fun recalculateAt(
        lat: Double,
        lon: Double,
        onDone: ((matched: Boolean, ringCount: Int, synthetic: Boolean, error: Boolean) -> Unit)? = null,
    ) {
        scope.launch {
            synchronized(this@RadarCorridorStore) { inFlight = true }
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
                val detail = e.message ?: e.javaClass.simpleName
                _availability.value = RadarCorridorAvailability(
                    unavailable = true,
                    reason = classifyFailure(e, detail),
                    detail = detail,
                )
                mainHandler.post { onDone?.invoke(false, 0, false, true) }
            } finally {
                synchronized(this@RadarCorridorStore) { inFlight = false }
            }
        }
    }

    private fun scheduleIdleRetry() {
        val gen = synchronized(this) { ++retryGeneration }
        scope.launch {
            delay(RETRY_AFTER_FAILURE_MS)
            val coords = synchronized(this@RadarCorridorStore) {
                if (gen != retryGeneration) return@synchronized null
                if (inFlight || _rings.value.isNotEmpty()) return@synchronized null
                if (!_availability.value.unavailable) return@synchronized null
                if (lastLat.isNaN() || lastLon.isNaN()) return@synchronized null
                lastAtMs = 0L
                lastLat to lastLon
            } ?: return@launch
            val (lat, lon) = coords
            Log.i(TAG, "idle retry after failure at ($lat,$lon)")
            request(lat, lon)
        }
    }

    private fun classifyFailure(e: Exception?, detail: String): CorridorUnavailableReason {
        val d = detail.lowercase()
        return when {
            d.contains("unconfigured") || d.contains("tiles_api_unconfigured") ||
                d.contains("road_geometry_source_missing") ->
                CorridorUnavailableReason.Unconfigured
            d.contains("http 401") || d.contains("unauthorized") || d.contains("http 403") ->
                CorridorUnavailableReason.Unauthorized
            d.contains("network") || d.contains("unable to resolve") || d.contains("timeout") ->
                CorridorUnavailableReason.Network
            e is RoadGeometryUnavailableException -> CorridorUnavailableReason.Unauthorized
            else -> CorridorUnavailableReason.Unknown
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
