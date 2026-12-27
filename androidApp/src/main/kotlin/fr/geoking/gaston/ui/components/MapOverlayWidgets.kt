package fr.geoking.gaston.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.geoking.gaston.R

/** MapLibre/Mapbox scale bar math (512px tiles). Pure for unit tests. */
object MapScaleMath {
    /** Classic Web Mercator constant is for 256px tiles. */
    private const val MERCATOR_MPP_AT_EQUATOR_Z0 = 156543.03392
    private const val WEB_MERCATOR_TILE_SIZE = 256.0
    /** MapLibre Native / Mapbox GL default tile size. */
    const val MAPLIBRE_TILE_SIZE = 512.0
    private const val TARGET_BAR_DP = 80.0

    private val NICE_DISTANCES_M = doubleArrayOf(
        1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0,
        1000.0, 2000.0, 5000.0, 10000.0, 20000.0, 50000.0, 100000.0, 200000.0, 500000.0,
    )

    data class Result(val widthDp: Double, val distanceMeters: Double, val label: String)

    /**
     * Meters per density-independent pixel at [zoom]/[latitude] for MapLibre (512 tiles).
     * Using the 256-only formula doubles the label (e.g. "2 km" for a 1 km bar).
     */
    fun metersPerDp(zoom: Float, latitude: Double, tileSize: Double = MAPLIBRE_TILE_SIZE): Double {
        val classic256 =
            MERCATOR_MPP_AT_EQUATOR_Z0 * kotlin.math.cos(Math.toRadians(latitude)) /
                Math.pow(2.0, zoom.toDouble())
        return classic256 * (WEB_MERCATOR_TILE_SIZE / tileSize)
    }

    fun compute(zoom: Float, latitude: Double, tileSize: Double = MAPLIBRE_TILE_SIZE): Result {
        val mpp = metersPerDp(zoom, latitude, tileSize).coerceAtLeast(1e-9)
        val targetMeters = TARGET_BAR_DP * mpp
        val selected = NICE_DISTANCES_M.minByOrNull { kotlin.math.abs(it - targetMeters) } ?: 100.0
        val widthDp = selected / mpp
        val label = if (selected >= 1000.0) {
            "${(selected / 1000.0).toInt()} km"
        } else {
            "${selected.toInt()} m"
        }
        return Result(widthDp = widthDp, distanceMeters = selected, label = label)
    }
}

@Composable
fun MapOverlayWidgets(
    bearing: Float,
    zoom: Float,
    latitude: Double,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.5f), shape = RoundedCornerShape(8.dp))
            .padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        // Scale widget (metric)
        MapScaleWidget(zoom = zoom, latitude = latitude)
    }
}

@Composable
fun MapLocateMeButton(
    onLocateMe: () -> Unit,
    modifier: Modifier = Modifier
) {
    SmallFloatingActionButton(
        onClick = onLocateMe,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Icon(
            imageVector = Icons.Default.MyLocation,
            contentDescription = stringResource(R.string.action_locate_me),
        )
    }
}

@Composable
fun MapZoomControls(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    modifier: Modifier = Modifier,
    enabledZoomIn: Boolean = true,
    enabledZoomOut: Boolean = true
) {
    // Nearly joined +/- pair (0–2 dp) so the zoom control reads as one grouped control.
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SmallFloatingActionButton(
            onClick = { if (enabledZoomIn) onZoomIn() },
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            contentColor = if (enabledZoomIn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(R.string.action_zoom_in),
            )
        }
        SmallFloatingActionButton(
            onClick = { if (enabledZoomOut) onZoomOut() },
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            contentColor = if (enabledZoomOut) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        ) {
            Icon(
                imageVector = Icons.Default.Remove,
                contentDescription = stringResource(R.string.action_zoom_out),
            )
        }
    }
}

@Composable
fun MapCompassButton(
    bearing: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val description = stringResource(R.string.action_reset_north)
    SmallFloatingActionButton(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = description },
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        MapCompassWidget(
            bearing = bearing,
            modifier = Modifier.size(36.dp)
        )
    }
}

@Composable
fun MapControlsOverlay(
    modifier: Modifier = Modifier,
    bearing: Float = 0f,
    onResetNorth: (() -> Unit)? = null,
    onLocateMe: (() -> Unit)? = null,
    onZoomIn: (() -> Unit)? = null,
    onZoomOut: (() -> Unit)? = null,
    enabledZoomIn: Boolean = true,
    enabledZoomOut: Boolean = true
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (onResetNorth != null) {
            MapCompassButton(bearing = bearing, onClick = onResetNorth)
        }
        if (onLocateMe != null) {
            MapLocateMeButton(onLocateMe = onLocateMe)
        }
        if (onZoomIn != null && onZoomOut != null) {
            MapZoomControls(
                onZoomIn = onZoomIn,
                onZoomOut = onZoomOut,
                enabledZoomIn = enabledZoomIn,
                enabledZoomOut = enabledZoomOut
            )
        }
    }
}

/** Needle-only compass (no disc) — intended inside [MapCompassButton] / FAB chrome. */
@Composable
fun MapCompassWidget(
    bearing: Float,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val cx = size.width / 2
            val cy = size.height / 2
            val needleLength = size.minDimension * 0.49f
            val needleWidth = size.minDimension * 0.32f
            val strokeWidth = 1.dp.toPx()
            val hubOuter = 2.5.dp.toPx()
            val hubInner = 1.25.dp.toPx()

            val redPath = Path().apply {
                moveTo(cx, cy - needleLength)
                lineTo(cx - needleWidth / 2, cy)
                lineTo(cx + needleWidth / 2, cy)
                close()
            }
            val whitePath = Path().apply {
                moveTo(cx, cy + needleLength)
                lineTo(cx - needleWidth / 2, cy)
                lineTo(cx + needleWidth / 2, cy)
                close()
            }

            onDrawBehind {
                rotate(-bearing, pivot = Offset(cx, cy)) {
                    drawPath(redPath, color = Color(0xFFFF3B30))
                    drawPath(whitePath, color = Color(0xFFB0B0B0))
                    drawPath(redPath, color = Color.Black.copy(alpha = 0.35f), style = Stroke(width = strokeWidth))
                    drawPath(whitePath, color = Color.Black.copy(alpha = 0.35f), style = Stroke(width = strokeWidth))
                    drawCircle(color = Color.DarkGray, radius = hubOuter, center = Offset(cx, cy))
                    drawCircle(color = Color.White, radius = hubInner, center = Offset(cx, cy))
                }
            }
        }
    )
}

@Composable
fun MapScaleWidget(
    zoom: Float,
    latitude: Double,
    modifier: Modifier = Modifier
) {
    val (scaleWidthDp, distanceText) = remember(zoom, latitude) {
        val scale = MapScaleMath.compute(zoom = zoom, latitude = latitude)
        Pair(scale.widthDp.dp, scale.label)
    }

    Column(
        modifier = modifier.width(IntrinsicSize.Min),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = distanceText,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall
        )
        Spacer(modifier = Modifier.height(2.dp))
        Canvas(
            modifier = Modifier
                .width(scaleWidthDp)
                .height(6.dp)
        ) {
            val h = size.height
            val w = size.width
            val strokeWidthPx = 1.5.dp.toPx()

            // Horizontal line
            drawLine(
                color = Color.White,
                start = Offset(0f, h / 2),
                end = Offset(w, h / 2),
                strokeWidth = strokeWidthPx
            )
            // Left vertical tick
            drawLine(
                color = Color.White,
                start = Offset(0f, 0f),
                end = Offset(0f, h),
                strokeWidth = strokeWidthPx
            )
            // Right vertical tick
            drawLine(
                color = Color.White,
                start = Offset(w, 0f),
                end = Offset(w, h),
                strokeWidth = strokeWidthPx
            )
        }
    }
}
