package fr.geoking.gaston.ui.radar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.aac.DangerZoneRepository
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.radar.RadarDebugSnapshot
import fr.geoking.gaston.radar.RadarDebugSnapshotBuilder
import fr.geoking.gaston.road.RadarTileDataStatus
import fr.geoking.gaston.road.RadarTileRepository
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarDebugScreen(
    onBack: () -> Unit,
    settingsManager: SettingsManager = koinInject(),
    dangerZoneRepository: DangerZoneRepository = koinInject(),
    tileRepository: RadarTileRepository = koinInject(),
) {
    val context = LocalContext.current
    val settings by settingsManager.settings.collectAsState()
    val tileStatus by tileRepository.status.collectAsState()
    var snapshot by remember { mutableStateOf<RadarDebugSnapshot?>(null) }
    var locationLabel by remember { mutableStateOf("—") }

    LaunchedEffect(Unit) {
        while (true) {
            val loc = LocationHelper.getCurrentLocation(context)
            if (loc != null) {
                locationLabel = "%.5f, %.5f @ %.0f km/h".format(
                    loc.latitude,
                    loc.longitude,
                    if (loc.hasSpeed()) loc.speed * 3.6 else 0.0,
                )
                val speed = if (loc.hasSpeed()) loc.speed * 3.6 else 0.0
                val bearing = if (loc.hasBearing()) loc.bearing.toDouble() else null
                val zones = runCatching {
                    dangerZoneRepository.zonesNear(loc.latitude, loc.longitude, radiusKm = 25.0)
                }.getOrDefault(emptyList())
                snapshot = RadarDebugSnapshotBuilder.build(
                    vehLat = loc.latitude,
                    vehLon = loc.longitude,
                    vehSpeedKmH = speed,
                    vehBearing = bearing,
                    zones = zones,
                    dataStatus = tileStatus,
                    radarWarningEnabled = settings.radarWarningEnabled,
                )
            } else {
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

    Scaffold(
        modifier = Modifier.testTag("radar_debug_screen"),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.dev_radar_debug_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        val snap = snapshot
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionTitle("Position")
                Text(locationLabel, style = MaterialTheme.typography.bodyMedium)
            }
            item {
                SectionTitle(stringResource(R.string.dev_radar_debug_data_status))
                DataStatusBlock(snap?.dataStatus ?: tileStatus)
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
    val apiKeyConfigured = fr.geoking.gaston.BuildConfig.GASTON_API_KEY.isNotBlank()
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
