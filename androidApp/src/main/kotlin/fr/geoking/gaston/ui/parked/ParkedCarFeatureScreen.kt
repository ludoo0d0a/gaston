package fr.geoking.gaston.ui.parked

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.activeVehicle
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.intent.IntentNavigationHelper
import fr.geoking.gaston.parked.ParkCandidate
import fr.geoking.gaston.parked.ParkCandidateActions
import fr.geoking.gaston.parked.ParkCandidateSaveHelper
import fr.geoking.gaston.parked.ParkCandidateStore
import fr.geoking.gaston.parked.UndergroundParkingDetector
import fr.geoking.gaston.parkedPositionFor
import fr.geoking.gaston.parking.ParkingAggregator
import fr.geoking.gaston.parking.ParkingQueryContext
import fr.geoking.gaston.shared.location.haversineKm
import fr.geoking.gaston.ui.dashboard.GastonTheme
import fr.geoking.gaston.vehicleById
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ParkedCarFeatureScreen(
    settingsManager: SettingsManager,
    onBack: () -> Unit,
    initialVehicleId: String? = null,
    candidateLatitude: Double? = null,
    candidateLongitude: Double? = null,
) {
    val settings by settingsManager.settings.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val candidateStore = remember { GlobalContext.get().get<ParkCandidateStore>() }
    val parkActions = remember { GlobalContext.get().get<ParkCandidateActions>() }
    val storeCandidate by candidateStore.candidate.collectAsState()
    val userLocation by remember(context) {
        LocationHelper.getLocationUpdates(context)
    }.collectAsState(initial = null)

    var selectedVehicleId by remember(settings.activeVehicleId, settings.vehicles, initialVehicleId) {
        mutableStateOf(
            initialVehicleId?.takeIf { it.isNotBlank() }
                ?: settings.activeVehicleId.ifBlank { settings.vehicles.firstOrNull()?.id.orEmpty() }
                    .ifBlank { "default" }
        )
    }
    var isSaving by remember { mutableStateOf(false) }
    var intentCandidateDismissed by remember { mutableStateOf(false) }
    var columnScrollEnabled by remember { mutableStateOf(true) }
    var vehicleMenuOpen by remember { mutableStateOf(false) }
    var editingField by remember { mutableStateOf<ParkEditField?>(null) }

    val vehicle = settings.vehicleById(selectedVehicleId) ?: settings.activeVehicle()
    val parked = settings.parkedPositionFor(selectedVehicleId)

    var isUnderground by remember(parked) { mutableStateOf(parked?.isUnderground ?: false) }
    var level by remember(parked) { mutableStateOf(parked?.level.orEmpty()) }
    var spotNumber by remember(parked) { mutableStateOf(parked?.spotNumber.orEmpty()) }
    var spotColor by remember(parked) { mutableStateOf(parked?.spotColor.orEmpty()) }
    var photoUri by remember(parked) { mutableStateOf(parked?.photoUri) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            photoUri = it.toString()
            parked?.let { p ->
                persistParkMetadata(
                    settingsManager = settingsManager,
                    parked = p,
                    isUnderground = isUnderground,
                    level = level,
                    spotNumber = spotNumber,
                    spotColor = spotColor,
                    photoUri = it.toString(),
                )
            }
        }
    }

    val pendingCandidate: ParkCandidate? = when {
        !intentCandidateDismissed && candidateLatitude != null && candidateLongitude != null ->
            ParkCandidate(
                vehicleId = selectedVehicleId,
                latitude = candidateLatitude,
                longitude = candidateLongitude,
                createdAtEpochMs = System.currentTimeMillis(),
            )
        storeCandidate != null && storeCandidate!!.vehicleId == selectedVehicleId -> storeCandidate
        else -> null
    }

    val mapLat = parked?.latitude ?: pendingCandidate?.latitude
    val mapLon = parked?.longitude ?: pendingCandidate?.longitude

    LaunchedEffect(mapLat, mapLon, parked) {
        val lat = mapLat
        val lon = mapLon
        if (parked == null && lat != null && lon != null) {
            try {
                val aggregator = GlobalContext.get().getOrNull<ParkingAggregator>()
                val parkings = aggregator?.getParkingNearby(
                    ParkingQueryContext(userLat = lat, userLon = lon),
                    radiusMeters = 500,
                ).orEmpty()
                val isGpsLost = userLocation == null
                val detected = UndergroundParkingDetector.isLikelyUnderground(
                    latitude = lat,
                    longitude = lon,
                    nearbyParkings = parkings,
                    isGpsLostNearParking = isGpsLost,
                )
                if (detected) {
                    isUnderground = true
                }
            } catch (_: Exception) {
                // Ignore background detection errors
            }
        }
    }

    fun showStatus(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun saveCurrentPosition(fromCandidate: ParkCandidate? = null) {
        if (isSaving) return
        isSaving = true
        scope.launch {
            try {
                val candidate = candidateStore.get()
                val loc = LocationHelper.getCurrentLocation(context)
                val coords = ParkCandidateSaveHelper.resolveSaveCoords(
                    candidate = when {
                        fromCandidate != null -> fromCandidate
                        candidateLatitude != null && candidateLongitude != null ->
                            ParkCandidate(
                                vehicleId = selectedVehicleId,
                                latitude = candidateLatitude,
                                longitude = candidateLongitude,
                                createdAtEpochMs = System.currentTimeMillis(),
                            )
                        else -> candidate
                    },
                    vehicleId = selectedVehicleId,
                    fallbackLat = loc?.latitude ?: settings.lastKnownLat,
                    fallbackLon = loc?.longitude ?: settings.lastKnownLon,
                )
                if (coords == null) {
                    showStatus(context.getString(R.string.parked_car_location_unavailable))
                } else {
                    val (lat, lon) = coords
                    settingsManager.saveParkedPosition(
                        latitude = lat,
                        longitude = lon,
                        vehicleId = selectedVehicleId,
                        isUnderground = isUnderground,
                        level = level,
                        spotNumber = spotNumber,
                        spotColor = spotColor,
                        photoUri = photoUri,
                    )
                    if (candidate != null && candidate.vehicleId == selectedVehicleId) {
                        candidateStore.clear()
                    } else if (loc != null && candidateLatitude == null) {
                        settingsManager.saveLastKnownLocation(lat, lon)
                    }
                    showStatus(context.getString(R.string.parked_car_saved))
                }
            } finally {
                isSaving = false
            }
        }
    }

    val vehicleLabel = vehicle?.displayLabel()?.ifBlank { null }
        ?: listOf(settings.vehicleBrand, settings.vehicleModel)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { stringResource(R.string.search_mode_my_car) }

    GastonTheme(themeMode = settings.uiThemeMode) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.parked_car_title),
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_left),
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    },
                    actions = {
                        Box {
                            Surface(
                                onClick = {
                                    if (settings.vehicles.size > 1) {
                                        vehicleMenuOpen = true
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .heightIn(min = 32.dp)
                                    .testTag("parked_car_vehicle_chip"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DirectionsCar,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = vehicleLabel.substringBefore(" · ").ifBlank { vehicleLabel },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = vehicleMenuOpen,
                                onDismissRequest = { vehicleMenuOpen = false },
                            ) {
                                settings.vehicles.forEachIndexed { index, v ->
                                    val label = v.displayLabel()
                                        .ifBlank { stringResource(R.string.vehicle_unnamed, index + 1) }
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = {
                                            selectedVehicleId = v.id
                                            vehicleMenuOpen = false
                                        },
                                        modifier = Modifier.testTag("parked_car_vehicle_${v.id}"),
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 14.dp)
                    .verticalScroll(rememberScrollState(), enabled = columnScrollEnabled),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (pendingCandidate != null && parked == null) {
                    CandidateBanner(
                        createdAtEpochMs = pendingCandidate.createdAtEpochMs,
                        onKeep = {
                            val ok = parkActions.save(
                                vehicleId = selectedVehicleId,
                                latitude = pendingCandidate.latitude,
                                longitude = pendingCandidate.longitude,
                            )
                            intentCandidateDismissed = true
                            showStatus(
                                context.getString(
                                    if (ok) R.string.parked_car_saved
                                    else R.string.parked_car_location_unavailable
                                )
                            )
                        },
                        onIgnore = {
                            parkActions.ignore()
                            intentCandidateDismissed = true
                            showStatus(context.getString(R.string.parked_car_candidate_ignored))
                        },
                    )
                }

                if (parked != null) {
                    val p = parked
                    val distanceLabel = remember(userLocation, p.latitude, p.longitude) {
                        formatWalkDistance(
                            userLat = userLocation?.latitude,
                            userLon = userLocation?.longitude,
                            carLat = p.latitude,
                            carLon = p.longitude,
                        )
                    }
                    Box {
                        ParkedCarMapPreview(
                            carLatitude = p.latitude,
                            carLongitude = p.longitude,
                            userLatitude = userLocation?.latitude,
                            userLongitude = userLocation?.longitude,
                            mapHeight = 168.dp,
                            onMapInteractionChanged = { interacting ->
                                columnScrollEnabled = !interacting
                            },
                        )
                        if (distanceLabel != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = distanceLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = p.formattedTimeOnly(),
                                        style = MaterialTheme.typography.displaySmall.copy(
                                            fontSize = 34.sp,
                                            lineHeight = 38.sp,
                                            letterSpacing = (-0.5).sp,
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.parked_car_elapsed,
                                            formatElapsed(p.savedAtEpochMs),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                PhotoThumb(
                                    photoUri = photoUri,
                                    onClick = {
                                        if (photoUri.isNullOrBlank()) {
                                            imagePickerLauncher.launch("image/*")
                                        } else {
                                            imagePickerLauncher.launch("image/*")
                                        }
                                    },
                                    onLongClickClear = {
                                        photoUri = null
                                        persistParkMetadata(
                                            settingsManager = settingsManager,
                                            parked = p,
                                            isUnderground = isUnderground,
                                            level = level,
                                            spotNumber = spotNumber,
                                            spotColor = spotColor,
                                            photoUri = null,
                                        )
                                    },
                                )
                            }

                            FlowRow(
                                modifier = Modifier.padding(top = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CompactBadge(
                                    label = stringResource(
                                        if (isUnderground) R.string.parked_car_underground_short
                                        else R.string.parked_car_surface_short
                                    ),
                                    selected = isUnderground,
                                    icon = Icons.Default.Layers,
                                    onClick = {
                                        isUnderground = !isUnderground
                                        persistParkMetadata(
                                            settingsManager = settingsManager,
                                            parked = p,
                                            isUnderground = isUnderground,
                                            level = level,
                                            spotNumber = spotNumber,
                                            spotColor = spotColor,
                                            photoUri = photoUri,
                                        )
                                    },
                                    modifier = Modifier.testTag("parked_car_underground_switch"),
                                )
                                if (isUnderground) {
                                    LevelStepper(
                                        level = level,
                                        onLevelChange = { newLevel ->
                                            level = newLevel
                                            persistParkMetadata(
                                                settingsManager = settingsManager,
                                                parked = p,
                                                isUnderground = isUnderground,
                                                level = newLevel,
                                                spotNumber = spotNumber,
                                                spotColor = spotColor,
                                                photoUri = photoUri,
                                            )
                                        },
                                    )
                                }
                                CompactBadge(
                                    label = spotNumber.ifBlank { stringResource(R.string.parked_car_edit_spot) },
                                    selected = spotNumber.isNotBlank(),
                                    onClick = { editingField = ParkEditField.Spot },
                                    modifier = Modifier.testTag("parked_car_spot_number_input"),
                                )
                                CompactBadge(
                                    label = spotColor.ifBlank { stringResource(R.string.parked_car_edit_zone) },
                                    selected = spotColor.isNotBlank(),
                                    onClick = { editingField = ParkEditField.Zone },
                                    modifier = Modifier.testTag("parked_car_spot_color_input"),
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val uri = IntentNavigationHelper.getNavigationUri(p.latitude, p.longitude)
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("parked_car_navigate_btn"),
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Navigation,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.parked_car_navigate_short),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { saveCurrentPosition() },
                            enabled = !isSaving,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("parked_car_remember_btn"),
                            shape = RoundedCornerShape(22.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isSaving) {
                                    stringResource(R.string.parked_car_saving)
                                } else {
                                    stringResource(R.string.parked_car_update_here)
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                settingsManager.clearParkedPosition(selectedVehicleId)
                                showStatus(context.getString(R.string.parked_car_cleared))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("parked_car_clear_btn"),
                            shape = RoundedCornerShape(22.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.parked_car_clear),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else {
                    if (mapLat != null && mapLon != null) {
                        ParkedCarMapPreview(
                            carLatitude = mapLat,
                            carLongitude = mapLon,
                            userLatitude = userLocation?.latitude,
                            userLongitude = userLocation?.longitude,
                            mapHeight = 220.dp,
                            onMapInteractionChanged = { interacting ->
                                columnScrollEnabled = !interacting
                            },
                        )
                    } else {
                        EmptyMapPlaceholder()
                    }

                    Button(
                        onClick = { saveCurrentPosition(fromCandidate = pendingCandidate) },
                        enabled = !isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("parked_car_remember_btn"),
                        shape = RoundedCornerShape(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Place,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isSaving) {
                                stringResource(R.string.parked_car_saving)
                            } else {
                                stringResource(R.string.parked_car_park_here)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DirectionsCar,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.parked_car_auto_aa_short),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Switch(
                                checked = settings.autoParkOnAaDisconnectEnabled,
                                onCheckedChange = { settingsManager.setAutoParkOnAaDisconnectEnabled(it) },
                                modifier = Modifier.testTag("parked_car_auto_aa_switch"),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        editingField?.let { field ->
            var draft by remember(field) {
                mutableStateOf(
                    when (field) {
                        ParkEditField.Spot -> spotNumber
                        ParkEditField.Zone -> spotColor
                    }
                )
            }
            AlertDialog(
                onDismissRequest = { editingField = null },
                title = {
                    Text(
                        stringResource(
                            when (field) {
                                ParkEditField.Spot -> R.string.parked_car_edit_spot
                                ParkEditField.Zone -> R.string.parked_car_edit_zone
                            }
                        )
                    )
                },
                text = {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            when (field) {
                                ParkEditField.Spot -> spotNumber = draft.trim()
                                ParkEditField.Zone -> spotColor = draft.trim()
                            }
                            parked?.let { p ->
                                persistParkMetadata(
                                    settingsManager = settingsManager,
                                    parked = p,
                                    isUnderground = isUnderground,
                                    level = level,
                                    spotNumber = if (field == ParkEditField.Spot) draft.trim() else spotNumber,
                                    spotColor = if (field == ParkEditField.Zone) draft.trim() else spotColor,
                                    photoUri = photoUri,
                                )
                            }
                            editingField = null
                        },
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { editingField = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}

private enum class ParkEditField { Spot, Zone }

@Composable
private fun CandidateBanner(
    createdAtEpochMs: Long,
    onKeep: () -> Unit,
    onIgnore: () -> Unit,
) {
    val time = remember(createdAtEpochMs) {
        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(createdAtEpochMs))
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Notifications,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.parked_car_candidate_banner, time),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Button(
                onClick = onKeep,
                modifier = Modifier
                    .height(30.dp)
                    .testTag("parked_car_candidate_save_btn"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                shape = RoundedCornerShape(15.dp),
            ) {
                Text(stringResource(R.string.parked_car_keep), style = MaterialTheme.typography.labelLarge)
            }
            IconButton(
                onClick = onIgnore,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("parked_car_candidate_ignore_btn"),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_ignore),
                )
            }
        }
    }
}

@Composable
private fun PhotoThumb(
    photoUri: String?,
    onClick: () -> Unit,
    onLongClickClear: () -> Unit,
) {
    val hasPhoto = !photoUri.isNullOrBlank()
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(
                if (hasPhoto) Modifier
                else Modifier.border(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                    RoundedCornerShape(14.dp),
                )
            )
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { if (hasPhoto) onLongClickClear() },
            )
            .testTag(if (hasPhoto) "parked_car_remove_photo_btn" else "parked_car_pick_photo_btn"),
        contentAlignment = Alignment.Center,
    ) {
        if (hasPhoto) {
            AsyncImage(
                model = photoUri,
                contentDescription = stringResource(R.string.parked_car_photo_label),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = stringResource(R.string.parked_car_pick_photo),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CompactBadge(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = modifier.heightIn(min = 28.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            )
        }
    }
}

@Composable
private fun LevelStepper(
    level: String,
    onLevelChange: (String) -> Unit,
) {
    val numeric = level.filter { it == '-' || it.isDigit() }.toIntOrNull() ?: -1
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .heightIn(min = 28.dp)
            .testTag("parked_car_level_input"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onLevelChange((numeric - 1).toString()) },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(Icons.Default.Remove, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Text(
                text = stringResource(R.string.parked_car_level_value, numeric.toString()),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            IconButton(
                onClick = { onLevelChange((numeric + 1).toString()) },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun EmptyMapPlaceholder() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(40.dp),
        )
    }
}

private fun persistParkMetadata(
    settingsManager: SettingsManager,
    parked: fr.geoking.gaston.ParkedVehiclePosition,
    isUnderground: Boolean,
    level: String,
    spotNumber: String,
    spotColor: String,
    photoUri: String?,
) {
    settingsManager.saveParkedPosition(
        latitude = parked.latitude,
        longitude = parked.longitude,
        vehicleId = parked.vehicleId,
        savedAtEpochMs = parked.savedAtEpochMs,
        isUnderground = isUnderground,
        level = level,
        spotNumber = spotNumber,
        spotColor = spotColor,
        photoUri = photoUri,
    )
}

private fun formatElapsed(savedAtEpochMs: Long): String {
    val elapsedMs = (System.currentTimeMillis() - savedAtEpochMs).coerceAtLeast(0L)
    val hours = TimeUnit.MILLISECONDS.toHours(elapsedMs)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(elapsedMs) % 60
    return when {
        hours > 0 -> "${hours} h ${minutes.toString().padStart(2, '0')}"
        else -> "$minutes min"
    }
}

private fun formatWalkDistance(
    userLat: Double?,
    userLon: Double?,
    carLat: Double,
    carLon: Double,
): String? {
    if (userLat == null || userLon == null) return null
    val meters = (haversineKm(userLat, userLon, carLat, carLon) * 1000).roundToInt()
    val minutes = (meters / 80.0).roundToInt().coerceAtLeast(1)
    val distanceText = when {
        meters >= 1000 -> String.format("%.1f km", meters / 1000.0)
        else -> "$meters m"
    }
    return "$distanceText · $minutes min"
}
