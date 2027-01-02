package fr.geoking.gaston.ui.radar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.geoking.gaston.BuildConfig
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.aac.DangerZoneRepository
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.radar.RadarDebugReport
import fr.geoking.gaston.radar.RadarDebugSnapshot
import fr.geoking.gaston.radar.RadarDebugSnapshotBuilder
import fr.geoking.gaston.radar.WorkerApiKeyStatus
import fr.geoking.gaston.road.RadarTileDataStatus
import fr.geoking.gaston.road.RadarTileRepository
import fr.geoking.gaston.ui.map.LastMapCameraStore
import fr.geoking.gaston.ui.map.MapCameraSample
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import kotlin.math.roundToInt

/** Default zoom when centering radar debug on GPS with no prior map camera. */
internal const val RADAR_DEBUG_DEFAULT_ZOOM = 12f

/** Query origin for the radar debug list (active map camera preferred; GPS only as last resort). */
internal data class RadarDebugQueryOrigin(
    val lat: Double,
    val lon: Double,
    val zoom: Float?,
    val radiusKm: Double,
    /** "map" when using an active/passed map camera; "gps" when falling back to device location. */
    val source: String,
)

/**
 * Fallback camera when GPS is not (yet) available: explicit [mapCamera], else [LastMapCameraStore].
 */
internal fun resolveRadarDebugFallbackCamera(mapCamera: MapCameraSample?): MapCameraSample? =
    mapCamera ?: LastMapCameraStore.latest

/**
 * Whether to apply a one-shot GPS recenter.
 * Once applied — or after the user pans/zooms — never fight the camera again.
 */
internal fun shouldApplyRadarDebugGpsCenter(
    hasGpsFix: Boolean,
    alreadyAppliedGpsCenter: Boolean,
    userHasMovedCamera: Boolean,
): Boolean = hasGpsFix && !alreadyAppliedGpsCenter && !userHasMovedCamera

/** Camera centered on GPS, preserving zoom from [fallbackCamera] when present. */
internal fun radarDebugCameraFromGps(
    gpsLat: Double,
    gpsLon: Double,
    fallbackCamera: MapCameraSample?,
    defaultZoom: Float = RADAR_DEBUG_DEFAULT_ZOOM,
): MapCameraSample = MapCameraSample(
    centerLat = gpsLat,
    centerLon = gpsLon,
    zoom = fallbackCamera?.zoom ?: defaultZoom,
)

internal fun resolveRadarDebugQuery(
    mapCamera: MapCameraSample?,
    gpsLat: Double?,
    gpsLon: Double?,
    gpsFallbackRadiusKm: Double = 25.0,
): RadarDebugQueryOrigin? {
    val camera = mapCamera ?: LastMapCameraStore.latest
    if (camera != null) {
        return RadarDebugQueryOrigin(
            lat = camera.centerLat,
            lon = camera.centerLon,
            zoom = camera.zoom,
            radiusKm = LastMapCameraStore.radiusKm(camera),
            source = "map",
        )
    }
    if (gpsLat != null && gpsLon != null) {
        return RadarDebugQueryOrigin(
            lat = gpsLat,
            lon = gpsLon,
            zoom = null,
            radiusKm = gpsFallbackRadiusKm,
            source = "gps",
        )
    }
    return null
}

@Suppress("UNUSED_PARAMETER") // onBack: SettingsScreen TopAppBar owns navigation (GAS-37).
@Composable
fun RadarDebugScreen(
    /** Parent [fr.geoking.gaston.ui.SettingsScreen] owns navigation / top bar (GAS-37). */
    onBack: () -> Unit,
    /** Explicit map camera from the screen that opened settings (overrides [LastMapCameraStore]). */
    mapCamera: MapCameraSample? = null,
    /** Latest diagnostic report for the parent TopAppBar « Copier » action (GAS-40). */
    onReportChanged: (RadarDebugReport) -> Unit = {},
    settingsManager: SettingsManager = koinInject(),
    dangerZoneRepository: DangerZoneRepository = koinInject(),
    tileRepository: RadarTileRepository = koinInject(),
) {
    val context = LocalContext.current
    val settings by settingsManager.settings.collectAsState()
    val tileStatus by tileRepository.status.collectAsState()
    val corridorAvailability by fr.geoking.gaston.radar.RadarCorridorStore.availability.collectAsState()
    var snapshot by remember { mutableStateOf<RadarDebugSnapshot?>(null) }
    var queryLabel by remember { mutableStateOf("—") }
    var gpsLabel by remember { mutableStateOf<String?>(null) }
    var radarSourceError by remember { mutableStateOf<String?>(null) }
    val workerApiKeyStatus = remember {
        if (BuildConfig.GASTON_API_KEY.isNotBlank()) WorkerApiKeyStatus.Set else WorkerApiKeyStatus.Missing
    }

    // Active query camera: GPS once on open (preserving zoom), then stick unless the user moves it.
    var activeCamera by remember(mapCamera) {
        mutableStateOf(resolveRadarDebugFallbackCamera(mapCamera))
    }
    var appliedGpsCenter by remember(mapCamera) { mutableStateOf(false) }
    var userHasMovedCamera by remember(mapCamera) { mutableStateOf(false) }

    LaunchedEffect(mapCamera) {
        while (true) {
            val loc = LocationHelper.getCurrentLocation(context)
            val gpsLat = loc?.latitude
            val gpsLon = loc?.longitude
            val speed = if (loc != null && loc.hasSpeed()) loc.speed * 3.6 else 0.0
            val bearing = if (loc != null && loc.hasBearing()) loc.bearing.toDouble() else null

            gpsLabel = if (loc != null) {
                "%.5f, %.5f @ %.0f km/h".format(
                    loc.latitude,
                    loc.longitude,
                    speed,
                )
            } else {
                null
            }

            val fallbackCamera = resolveRadarDebugFallbackCamera(mapCamera)
            if (
                gpsLat != null &&
                gpsLon != null &&
                shouldApplyRadarDebugGpsCenter(
                    hasGpsFix = true,
                    alreadyAppliedGpsCenter = appliedGpsCenter,
                    userHasMovedCamera = userHasMovedCamera,
                )
            ) {
                activeCamera = radarDebugCameraFromGps(
                    gpsLat = gpsLat,
                    gpsLon = gpsLon,
                    fallbackCamera = fallbackCamera ?: activeCamera,
                )
                appliedGpsCenter = true
            } else if (activeCamera == null && fallbackCamera != null) {
                activeCamera = fallbackCamera
            }

            val query = resolveRadarDebugQuery(
                mapCamera = activeCamera,
                gpsLat = gpsLat,
                gpsLon = gpsLon,
            )

            if (query != null) {
                queryLabel = buildString {
                    append("%.5f, %.5f".format(query.lat, query.lon))
                    query.zoom?.let { append(" · zoom %.1f".format(it)) }
                    append(" · rayon %.0f km".format(query.radiusKm))
                    append(" · source ${query.source}")
                }
                val zones = runCatching {
                    dangerZoneRepository.zonesNear(query.lat, query.lon, radiusKm = query.radiusKm)
                }.getOrDefault(emptyList())
                radarSourceError = dangerZoneRepository.lastRadarSourceError
                // After GPS initial center we keep a MapCameraSample, so source is "map" with
                // zoom-derived radius (PR #431). Raw GPS fallback only when no camera exists.
                snapshot = RadarDebugSnapshotBuilder.build(
                    vehLat = query.lat,
                    vehLon = query.lon,
                    vehSpeedKmH = if (query.source == "gps" || appliedGpsCenter) speed else 0.0,
                    vehBearing = if (query.source == "gps" || appliedGpsCenter) bearing else null,
                    zones = zones,
                    dataStatus = tileStatus,
                    radarWarningEnabled = settings.radarWarningEnabled,
                )
            } else {
                queryLabel = "—"
                radarSourceError = dangerZoneRepository.lastRadarSourceError
                snapshot = RadarDebugSnapshotBuilder.build(
                    vehLat = 0.0,
                    vehLon = 0.0,
                    vehSpeedKmH = 0.0,
                    vehBearing = null,
                    zones = emptyList(),
                    dataStatus = tileStatus,
                    radarWarningEnabled = settings.radarWarningEnabled,
                )
            }
            delay(1_000)
        }
    }

    val corridorUnavailable =
        fr.geoking.gaston.radar.RadarCorridorUnavailableUi.debugReasonFr(corridorAvailability)
    LaunchedEffect(snapshot, queryLabel, gpsLabel, radarSourceError, corridorUnavailable, workerApiKeyStatus) {
        onReportChanged(
            RadarDebugReport(
                appVersionName = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                queryLabel = queryLabel,
                gpsLabel = gpsLabel,
                workerApiKeyStatus = workerApiKeyStatus,
                radarSourceError = radarSourceError,
                corridorUnavailableReason = corridorUnavailable.takeIf { it.isNotBlank() },
                snapshot = snapshot,
            ),
        )
    }

    // No nested Scaffold/TopAppBar — SettingsScreen already provides one (GAS-37).
    val snap = snapshot
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("radar_debug_screen")
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionTitle(stringResource(R.string.dev_radar_debug_query))
            Text(queryLabel, style = MaterialTheme.typography.bodyMedium)
            gpsLabel?.let { gps ->
                Text(
                    stringResource(R.string.dev_radar_debug_gps_label, gps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.dev_radar_debug_data_status))
            DataStatusBlock(snap?.dataStatus ?: tileStatus)
            radarSourceError?.takeIf { it.isNotBlank() }?.let { srcErr ->
                Text(
                    "Source radar: $srcErr",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (corridorUnavailable.isNotBlank()) {
                Text(
                    corridorUnavailable,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            val corridorNote = snap?.corridorNote
            if (!corridorNote.isNullOrBlank()) {
                Text(
                    corridorNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.dev_radar_debug_next))
            val next = snap?.nextOnApproach
            if (next == null) {
                Text("—", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    "${next.id}: ${next.distanceAlongRoadMeters.roundToInt()} m" +
                        (next.etaSeconds?.let { " · ETA ${it.roundToInt()} s" } ?: "") +
                        (next.vmaKmH?.let { " · VMA $it" } ?: "") +
                        " · ${next.currentSpeedKmH.roundToInt()} km/h" +
                        (next.corridorTier?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.dev_radar_debug_nearest_out))
            val out = snap?.nearestOutOfZone
            if (out == null) {
                Text("—", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    "${out.id}: ${out.detail ?: out.reason?.name}" +
                        (out.offRoadMeters?.let { " · off-road ${it.roundToInt()} m" } ?: "") +
                        (out.headingDeltaDeg?.let { " · Δh ${it.roundToInt()}°" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.dev_radar_debug_tiers))
            val t = snap?.tiers
            if (t == null) {
                Text("—", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    "radius ${t.zoneRadiusMeters.roundToInt()} m · near ${t.nearMeters.roundToInt()} m" +
                        " · km ${t.kmRemindersMeters.map { it.roundToInt() }}" +
                        " · now ${t.currentTier}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.dev_radar_debug_notification))
            Text(
                snap?.notification?.summary ?: "—",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            SectionTitle(stringResource(R.string.dev_radar_debug_around))
            HorizontalDivider()
            for (row in snap?.around.orEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(row.id, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (row.inZone) "IN" else "OUT",
                            color = if (row.inZone) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Text(
                        "${row.distanceMeters.roundToInt()} m" +
                            (row.bearingDeg?.let { " · brg ${it.roundToInt()}°" } ?: "") +
                            (row.vmaKmH?.let { " · VMA $it" } ?: "") +
                            " · ${row.directionLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        row.reason,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun DataStatusBlock(status: RadarTileDataStatus) {
    val apiKeyConfigured = BuildConfig.GASTON_API_KEY.isNotBlank()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "Worker API key: ${if (apiKeyConfigured) "set" else "MISSING (tiles/corridors disabled)"}",
            style = MaterialTheme.typography.bodySmall,
            color = if (apiKeyConfigured) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.error
            },
        )
        Text("version: ${status.datasetVersion ?: "—"}", style = MaterialTheme.typography.bodySmall)
        Text("source: ${status.source}", style = MaterialTheme.typography.bodySmall)
        Text(
            "cache age: ${status.cacheAgeMs?.let { "${it / 1000}s" } ?: "—"}" +
                " · last fetch: ${status.lastFetchAtMs ?: "—"}",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "cells net/cache/304: ${status.cellsFromNetwork}/${status.cellsFromCache}/${status.cellsNotModified}" +
                " · radars ${status.radarCount} · approaches ${status.approachCount}",
            style = MaterialTheme.typography.bodySmall,
        )
        if (status.offline) {
            Text("offline / cached fallback", color = MaterialTheme.colorScheme.error)
        }
        status.lastError?.let {
            Text("error: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}
