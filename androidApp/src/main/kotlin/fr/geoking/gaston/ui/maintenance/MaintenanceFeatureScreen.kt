package fr.geoking.gaston.ui.maintenance

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Euro
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.UserVehicle
import fr.geoking.gaston.entitlements.Feature
import fr.geoking.gaston.feature.maintenance.MaintenanceEvent
import fr.geoking.gaston.feature.maintenance.MaintenanceEventType
import fr.geoking.gaston.feature.maintenance.MaintenanceReminderEvaluator
import fr.geoking.gaston.feature.maintenance.MaintenanceStatsCalculator
import fr.geoking.gaston.feature.maintenance.ServiceInterval
import fr.geoking.gaston.feature.maintenance.ServiceKind
import fr.geoking.gaston.feature.maintenance.newMaintenanceId
import fr.geoking.gaston.premium.BillingManager
import fr.geoking.gaston.ui.components.PremiumPaywallPopup
import fr.geoking.gaston.ui.dashboard.GastonTheme
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

private enum class MaintenanceDest {
    Hub,
    EditEvent,
    Stats,
    Intervals,
    EditInterval,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaintenanceFeatureScreen(
    onBack: () -> Unit,
    viewModel: MaintenanceViewModel = koinViewModel(),
    settingsManager: SettingsManager = koinInject(),
    billingManager: BillingManager = koinInject(),
) {
    var dest by remember { mutableStateOf(MaintenanceDest.Hub) }
    var editingEvent by remember { mutableStateOf<MaintenanceEvent?>(null) }
    var editingInterval by remember { mutableStateOf<ServiceInterval?>(null) }
    var paywallTrigger by remember { mutableStateOf<Feature?>(null) }
    val hubListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val vehicles by viewModel.vehicles.collectAsState()
    val selectedVehicle by viewModel.selectedVehicle.collectAsState()
    val events by viewModel.events.collectAsState()
    val intervals by viewModel.intervals.collectAsState()
    val dueReminders by viewModel.dueReminders.collectAsState()
    val stats by viewModel.stats.collectAsState()
    val statsPeriod by viewModel.statsPeriod.collectAsState()
    val latestOdometer by viewModel.latestOdometer.collectAsState()
    val context = LocalContext.current
    val exportSubject = stringResource(R.string.maintenance_export_subject)
    val exportChooser = stringResource(R.string.maintenance_export)

    BackHandler {
        when (dest) {
            MaintenanceDest.Hub -> onBack()
            MaintenanceDest.EditEvent -> dest = MaintenanceDest.Hub
            MaintenanceDest.Stats, MaintenanceDest.Intervals -> dest = MaintenanceDest.Hub
            MaintenanceDest.EditInterval -> dest = MaintenanceDest.Intervals
        }
    }

    if (paywallTrigger != null) {
        PremiumPaywallPopup(
            billingManager = billingManager,
            trigger = paywallTrigger,
            onDismiss = { paywallTrigger = null },
            onPurchaseSuccess = {
                scope.launch {
                    billingManager.refreshStatus()
                    settingsManager.setPremium(billingManager.isPremium.value)
                    paywallTrigger = null
                }
            }
        )
    }

    GastonTheme {
        when (dest) {
            MaintenanceDest.Hub -> MaintenanceHubScreen(
                vehicles = vehicles,
                selectedVehicle = selectedVehicle,
                events = events,
                dueReminders = dueReminders,
                intervals = intervals,
                latestOdometer = latestOdometer,
                stats = stats,
                statsPeriod = statsPeriod,
                listState = hubListState,
                onBack = onBack,
                onSelectVehicle = { id ->
                    val maxVehicles = settingsManager.entitlements.limit(Feature.MultiVehicle)
                    val vehicleIndex = vehicles.indexOfFirst { it.id == id }
                    if (vehicleIndex < maxVehicles) {
                        viewModel.selectVehicle(id)
                    } else {
                        paywallTrigger = Feature.MultiVehicle
                    }
                },
                onPickType = { type ->
                    editingEvent = viewModel.buildNewEventDraft(type)
                    dest = MaintenanceDest.EditEvent
                },
                onOpenEvent = {
                    editingEvent = it
                    dest = MaintenanceDest.EditEvent
                },
                onOpenStats = { dest = MaintenanceDest.Stats },
                onOpenIntervals = { dest = MaintenanceDest.Intervals },
                onExport = {
                    if (settingsManager.entitlements.can(Feature.MaintenanceExport)) {
                        val csv = viewModel.exportCsv()
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/csv"
                            putExtra(Intent.EXTRA_SUBJECT, exportSubject)
                            putExtra(Intent.EXTRA_TEXT, csv)
                        }
                        context.startActivity(Intent.createChooser(send, exportChooser))
                    } else {
                        paywallTrigger = Feature.MaintenanceExport
                    }
                },
            )
            MaintenanceDest.EditEvent -> {
                val event = editingEvent
                if (event == null) {
                    dest = MaintenanceDest.Hub
                } else {
                    EditEventScreen(
                        event = event,
                        onBack = { dest = MaintenanceDest.Hub },
                        onSave = {
                            viewModel.saveEvent(it)
                            dest = MaintenanceDest.Hub
                        },
                        onDelete = {
                            viewModel.deleteEvent(event.id)
                            dest = MaintenanceDest.Hub
                        },
                    )
                }
            }
            MaintenanceDest.Stats -> StatsScreen(
                stats = stats,
                period = statsPeriod,
                vehicle = selectedVehicle,
                onPeriodChange = viewModel::setStatsPeriod,
                onBack = { dest = MaintenanceDest.Hub },
            )
            MaintenanceDest.Intervals -> IntervalsScreen(
                intervals = intervals,
                dueReminders = dueReminders,
                latestOdometer = latestOdometer,
                onBack = { dest = MaintenanceDest.Hub },
                onEdit = {
                    editingInterval = it
                    dest = MaintenanceDest.EditInterval
                },
                onAdd = {
                    val vehicleId = selectedVehicle?.id ?: return@IntervalsScreen
                    editingInterval = ServiceInterval(
                        id = newMaintenanceId(),
                        vehicleId = vehicleId,
                        serviceKind = ServiceKind.OTHER,
                        everyKm = 10_000,
                        everyMonths = 12,
                    )
                    dest = MaintenanceDest.EditInterval
                },
            )
            MaintenanceDest.EditInterval -> {
                val interval = editingInterval
                if (interval == null) {
                    dest = MaintenanceDest.Intervals
                } else {
                    EditIntervalScreen(
                        interval = interval,
                        onBack = { dest = MaintenanceDest.Intervals },
                        onSave = {
                            viewModel.saveInterval(it)
                            dest = MaintenanceDest.Intervals
                        },
                        onDelete = {
                            viewModel.deleteInterval(interval.id)
                            dest = MaintenanceDest.Intervals
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MaintenanceHubScreen(
    vehicles: List<UserVehicle>,
    selectedVehicle: UserVehicle?,
    events: List<MaintenanceEvent>,
    dueReminders: List<MaintenanceReminderEvaluator.DueReminder>,
    intervals: List<ServiceInterval>,
    latestOdometer: Int?,
    stats: MaintenanceStatsCalculator.FillStats,
    statsPeriod: StatsPeriod,
    listState: LazyListState,
    onBack: () -> Unit,
    onSelectVehicle: (String) -> Unit,
    onPickType: (MaintenanceEventType) -> Unit,
    onOpenEvent: (MaintenanceEvent) -> Unit,
    onOpenStats: () -> Unit,
    onOpenIntervals: () -> Unit,
    onExport: () -> Unit,
) {
    var showStats by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf<MaintenanceEventType?>(null) }
    val sheetState = rememberModalBottomSheetState()
    val numberFormat = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    val nextDue = remember(dueReminders, intervals, latestOdometer) {
        dueReminders.firstOrNull()
            ?: intervals.mapNotNull { interval ->
                val kmRem = MaintenanceReminderEvaluator.kmRemaining(interval, latestOdometer)
                val daysRem = MaintenanceReminderEvaluator.daysRemaining(interval, System.currentTimeMillis())
                if (kmRem == null && daysRem == null) null
                else MaintenanceReminderEvaluator.DueReminder(
                    interval = interval,
                    dueByKm = (kmRem ?: 1) <= 0,
                    dueByDate = (daysRem ?: 1) <= 0,
                    kmRemaining = kmRem,
                    daysRemaining = daysRem,
                )
            }.minByOrNull { rem ->
                listOfNotNull(
                    rem.kmRemaining?.coerceAtLeast(0),
                    rem.daysRemaining?.coerceAtLeast(0)?.times(50),
                ).minOrNull() ?: Int.MAX_VALUE
            }
    }

    val filteredEvents = remember(events, filter) {
        if (filter == null) events else events.filter { it.type == filter }
    }

    val addTypes = remember(selectedVehicle?.energy) {
        buildList {
            add(MaintenanceEventType.FUEL)
            add(MaintenanceEventType.CHARGE)
            add(MaintenanceEventType.SERVICE)
            add(MaintenanceEventType.ODOMETER)
            add(MaintenanceEventType.EXPENSE)
            when (selectedVehicle?.energy) {
                "electric" -> remove(MaintenanceEventType.FUEL)
                "gas", null, "" -> remove(MaintenanceEventType.CHARGE)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.maintenance_title),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showStats = !showStats }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ShowChart,
                            contentDescription = stringResource(R.string.maintenance_stats),
                            tint = if (showStats) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    IconButton(onClick = onExport) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = stringResource(R.string.maintenance_export),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.testTag("maintenance_add_fab"),
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.maintenance_add))
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp)
                .testTag("maintenance_hub"),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Spacer(Modifier.height(2.dp)) }

            if (vehicles.size > 1) {
                item {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        vehicles.forEachIndexed { index, vehicle ->
                            val label = vehicle.displayLabel()
                                .substringBefore(" · ")
                                .ifBlank { stringResource(R.string.vehicle_unnamed, index + 1) }
                            FilterChip(
                                selected = vehicle.id == selectedVehicle?.id,
                                onClick = { onSelectVehicle(vehicle.id) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            } else if (vehicles.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.maintenance_no_vehicle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Card(
                        onClick = onOpenIntervals,
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("maintenance_due_card"),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE4D6)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = null,
                                    tint = Color(0xFFC2410C),
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = stringResource(R.string.maintenance_due_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFC2410C),
                                )
                            }
                            Text(
                                text = nextDue?.let { serviceKindLabel(it.interval.serviceKind) }
                                    ?: stringResource(R.string.maintenance_intervals),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = nextDue?.let { formatDueSubtitle(it) }
                                    ?: stringResource(R.string.maintenance_auto_none_due),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Card(
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Speed,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = selectedVehicle?.displayLabel()?.substringBefore(" · ")
                                        ?: stringResource(R.string.search_mode_my_car),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = latestOdometer?.let { numberFormat.format(it) } ?: "—",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.maintenance_odometer_unit),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (showStats) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompactStatTile(
                            value = stats.litersPer100Km?.let { String.format("%.1f", it) }
                                ?: stats.kwhPer100Km?.let { String.format("%.1f", it) }
                                ?: "—",
                            unit = if (stats.kwhPer100Km != null && stats.litersPer100Km == null) {
                                "kWh/100"
                            } else {
                                stringResource(R.string.maintenance_stats_l100_short)
                            },
                            onClick = onOpenStats,
                            modifier = Modifier.weight(1f),
                        )
                        CompactStatTile(
                            value = stats.costPer100Km?.let { String.format("%.1f €", it) } ?: "—",
                            unit = stringResource(R.string.maintenance_stats_cost100_short),
                            onClick = onOpenStats,
                            modifier = Modifier.weight(1f),
                        )
                        CompactStatTile(
                            value = String.format("%.0f €", stats.totalCostEur),
                            unit = when (val days = statsPeriod.days) {
                                null -> stringResource(R.string.maintenance_period_all)
                                else -> stringResource(R.string.maintenance_stats_period_short, days)
                            },
                            onClick = onOpenStats,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = filter == null,
                        onClick = { filter = null },
                        label = { Text(stringResource(R.string.maintenance_filter_all)) },
                    )
                    listOf(
                        MaintenanceEventType.FUEL,
                        MaintenanceEventType.CHARGE,
                        MaintenanceEventType.SERVICE,
                        MaintenanceEventType.ODOMETER,
                    ).forEach { type ->
                        FilterChip(
                            selected = filter == type,
                            onClick = { filter = if (filter == type) null else type },
                            label = { Text(eventTypeChipLabel(type)) },
                            leadingIcon = if (filter == type) null else {
                                {
                                    Icon(
                                        imageVector = eventTypeIcon(type),
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            },
                        )
                    }
                }
            }

            if (filteredEvents.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.maintenance_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            } else {
                items(
                    items = filteredEvents,
                    key = { it.id },
                    contentType = { "maintenance_event" },
                ) { event ->
                    DenseEventRow(event = event, onClick = { onOpenEvent(event) })
                }
            }

            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                addTypes.forEach { type ->
                    val style = eventTypeStyle(type)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .padding(4.dp),
                    ) {
                        Surface(
                            onClick = {
                                showAddSheet = false
                                onPickType(type)
                            },
                            shape = CircleShape,
                            color = style.bg,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = style.icon,
                                contentDescription = eventTypeChipLabel(type),
                                tint = style.fg,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = eventTypeChipLabel(type),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun CompactStatTile(
    value: String,
    unit: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                text = unit,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun DenseEventRow(event: MaintenanceEvent, onClick: () -> Unit) {
    val dateLabel = remember(event.dateEpochMs) {
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(event.dateEpochMs))
    }
    val style = eventTypeStyle(event.type)
    val title = event.title.ifBlank {
        event.serviceKind?.let { serviceKindLabel(it) } ?: eventTypeLabel(event.type)
    }
    val meta = buildList {
        add(dateLabel)
        event.odometerKm?.let { add(stringResource(R.string.maintenance_km_value, it)) }
    }.joinToString(" · ")
    val value = buildList {
        event.volumeLiters?.let { add(stringResource(R.string.maintenance_liters_value, it)) }
        event.energyKwh?.let { add(stringResource(R.string.maintenance_kwh_value, it)) }
        event.amountEur?.let { add(stringResource(R.string.maintenance_eur_value, it)) }
    }.joinToString(" · ")

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = style.bg,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = style.icon,
                    contentDescription = null,
                    tint = style.fg,
                    modifier = Modifier.padding(8.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (value.isNotBlank()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private data class EventTypeStyle(
    val icon: ImageVector,
    val fg: Color,
    val bg: Color,
)

@Composable
private fun eventTypeStyle(type: MaintenanceEventType): EventTypeStyle = when (type) {
    MaintenanceEventType.FUEL -> EventTypeStyle(Icons.Default.LocalGasStation, Color(0xFF0E7C66), Color(0xFFD7F3EB))
    MaintenanceEventType.CHARGE -> EventTypeStyle(
        Icons.Default.Bolt,
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.primaryContainer,
    )
    MaintenanceEventType.SERVICE -> EventTypeStyle(Icons.Default.Build, Color(0xFFC2410C), Color(0xFFFFE4D6))
    MaintenanceEventType.ODOMETER -> EventTypeStyle(
        Icons.Default.Speed,
        MaterialTheme.colorScheme.onSurfaceVariant,
        MaterialTheme.colorScheme.surfaceVariant,
    )
    MaintenanceEventType.EXPENSE -> EventTypeStyle(
        Icons.Default.Euro,
        MaterialTheme.colorScheme.error,
        MaterialTheme.colorScheme.errorContainer,
    )
}

private fun eventTypeIcon(type: MaintenanceEventType): ImageVector = when (type) {
    MaintenanceEventType.FUEL -> Icons.Default.LocalGasStation
    MaintenanceEventType.CHARGE -> Icons.Default.Bolt
    MaintenanceEventType.SERVICE -> Icons.Default.Build
    MaintenanceEventType.ODOMETER -> Icons.Default.Speed
    MaintenanceEventType.EXPENSE -> Icons.Default.Euro
}

@Composable
private fun eventTypeChipLabel(type: MaintenanceEventType): String = when (type) {
    MaintenanceEventType.FUEL -> stringResource(R.string.maintenance_type_fuel_short)
    MaintenanceEventType.CHARGE -> stringResource(R.string.maintenance_type_charge)
    MaintenanceEventType.SERVICE -> stringResource(R.string.maintenance_type_service)
    MaintenanceEventType.ODOMETER -> stringResource(R.string.maintenance_type_odometer_short)
    MaintenanceEventType.EXPENSE -> stringResource(R.string.maintenance_type_expense)
}

@Composable
private fun formatDueSubtitle(reminder: MaintenanceReminderEvaluator.DueReminder): String {
    val km = reminder.kmRemaining
    val days = reminder.daysRemaining
    return when {
        km != null && km <= 0 -> stringResource(R.string.maintenance_due_overdue)
        days != null && days <= 0 -> stringResource(R.string.maintenance_due_overdue)
        km != null -> stringResource(R.string.maintenance_due_in_km, km)
        days != null -> stringResource(R.string.maintenance_due_in_days, days)
        else -> stringResource(R.string.maintenance_due_badge)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditEventScreen(
    event: MaintenanceEvent,
    onBack: () -> Unit,
    onSave: (MaintenanceEvent) -> Unit,
    onDelete: () -> Unit,
) {
    var draft by remember(event.id) { mutableStateOf(event) }
    var odometerText by remember(event.id) { mutableStateOf(event.odometerKm?.toString().orEmpty()) }
    var amountText by remember(event.id) { mutableStateOf(event.amountEur?.toString().orEmpty()) }
    var volumeText by remember(event.id) { mutableStateOf(event.volumeLiters?.toString().orEmpty()) }
    var energyText by remember(event.id) { mutableStateOf(event.energyKwh?.toString().orEmpty()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(eventTypeLabel(draft.type)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    TextButton(onClick = {
                        onSave(
                            draft.copy(
                                odometerKm = odometerText.toIntOrNull(),
                                amountEur = amountText.replace(',', '.').toDoubleOrNull(),
                                volumeLiters = volumeText.replace(',', '.').toDoubleOrNull(),
                                energyKwh = energyText.replace(',', '.').toDoubleOrNull(),
                            )
                        )
                    }) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = draft.title,
                onValueChange = { draft = draft.copy(title = it) },
                label = { Text(stringResource(R.string.maintenance_field_title)) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = odometerText,
                onValueChange = { odometerText = it.filter { c -> c.isDigit() } },
                label = { Text(stringResource(R.string.maintenance_field_odometer)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            if (draft.type == MaintenanceEventType.SERVICE) {
                Text(stringResource(R.string.maintenance_field_service_kind), fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ServiceKind.entries.forEach { kind ->
                        FilterChip(
                            selected = draft.serviceKind == kind,
                            onClick = { draft = draft.copy(serviceKind = kind) },
                            label = { Text(serviceKindLabel(kind)) },
                        )
                    }
                }
            }
            if (draft.type == MaintenanceEventType.FUEL) {
                OutlinedTextField(
                    value = volumeText,
                    onValueChange = { volumeText = it },
                    label = { Text(stringResource(R.string.maintenance_field_liters)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.stationName,
                    onValueChange = { draft = draft.copy(stationName = it) },
                    label = { Text(stringResource(R.string.maintenance_field_station)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (draft.type == MaintenanceEventType.CHARGE) {
                OutlinedTextField(
                    value = energyText,
                    onValueChange = { energyText = it },
                    label = { Text(stringResource(R.string.maintenance_field_kwh)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.stationName,
                    onValueChange = { draft = draft.copy(stationName = it) },
                    label = { Text(stringResource(R.string.maintenance_field_station)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (draft.type != MaintenanceEventType.ODOMETER) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text(stringResource(R.string.maintenance_field_amount)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = draft.notes,
                onValueChange = { draft = draft.copy(notes = it) },
                label = { Text(stringResource(R.string.maintenance_field_notes)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
            )
            TextButton(onClick = onDelete, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun StatsScreen(
    stats: MaintenanceStatsCalculator.FillStats,
    period: StatsPeriod,
    vehicle: UserVehicle?,
    onPeriodChange: (StatsPeriod) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.maintenance_stats)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatsPeriod.entries.forEach { p ->
                    FilterChip(
                        selected = period == p,
                        onClick = { onPeriodChange(p) },
                        label = { Text(statsPeriodLabel(p)) },
                    )
                }
            }
            StatLine(stringResource(R.string.maintenance_stats_samples), stats.sampleCount.toString())
            StatLine(stringResource(R.string.maintenance_stats_distance), stringResource(R.string.maintenance_km_value, stats.totalDistanceKm))
            stats.litersPer100Km?.let {
                StatLine(stringResource(R.string.maintenance_stats_l100), stringResource(R.string.maintenance_l100_value, it))
                vehicle?.gasConsumptionLper100km?.let { ref ->
                    StatLine(stringResource(R.string.maintenance_stats_ref_gas), stringResource(R.string.maintenance_l100_value, ref.toDouble()))
                }
            }
            stats.kwhPer100Km?.let {
                StatLine(stringResource(R.string.maintenance_stats_kwh100), stringResource(R.string.maintenance_kwh100_value, it))
                vehicle?.evConsumptionKwhPer100km?.let { ref ->
                    StatLine(stringResource(R.string.maintenance_stats_ref_ev), stringResource(R.string.maintenance_kwh100_value, ref.toDouble()))
                }
            }
            StatLine(stringResource(R.string.maintenance_stats_total_cost), stringResource(R.string.maintenance_eur_value, stats.totalCostEur))
            stats.costPer100Km?.let {
                StatLine(stringResource(R.string.maintenance_stats_cost100), stringResource(R.string.maintenance_eur_value, it))
            }
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IntervalsScreen(
    intervals: List<ServiceInterval>,
    dueReminders: List<MaintenanceReminderEvaluator.DueReminder>,
    latestOdometer: Int?,
    onBack: () -> Unit,
    onEdit: (ServiceInterval) -> Unit,
    onAdd: () -> Unit,
) {
    val dueIds = dueReminders.map { it.interval.id }.toSet()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.maintenance_intervals)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = onAdd) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.maintenance_add))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Spacer(Modifier.height(8.dp)) }
            latestOdometer?.let {
                item {
                    Text(stringResource(R.string.maintenance_latest_odometer, it))
                }
            }
            items(
                items = intervals,
                key = { it.id },
                contentType = { "maintenance_interval" },
            ) { interval ->
                val due = interval.id in dueIds
                Card(
                    onClick = { onEdit(interval) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (due) Color(0xFFFFF3E0) else MaterialTheme.colorScheme.surface,
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(serviceKindLabel(interval.serviceKind), fontWeight = FontWeight.Bold)
                        val parts = buildList {
                            interval.everyKm?.let { add(stringResource(R.string.maintenance_every_km, it)) }
                            interval.everyMonths?.let { add(stringResource(R.string.maintenance_every_months, it)) }
                        }
                        if (parts.isNotEmpty()) {
                            Text(parts.joinToString(" · "))
                        }
                        if (due) {
                            Text(
                                stringResource(R.string.maintenance_due_badge),
                                color = Color(0xFFE65100),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditIntervalScreen(
    interval: ServiceInterval,
    onBack: () -> Unit,
    onSave: (ServiceInterval) -> Unit,
    onDelete: () -> Unit,
) {
    var draft by remember(interval.id) { mutableStateOf(interval) }
    var everyKmText by remember(interval.id) { mutableStateOf(interval.everyKm?.toString().orEmpty()) }
    var everyMonthsText by remember(interval.id) { mutableStateOf(interval.everyMonths?.toString().orEmpty()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.maintenance_intervals)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    TextButton(onClick = {
                        onSave(
                            draft.copy(
                                everyKm = everyKmText.toIntOrNull(),
                                everyMonths = everyMonthsText.toIntOrNull(),
                            )
                        )
                    }) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ServiceKind.entries.forEach { kind ->
                    FilterChip(
                        selected = draft.serviceKind == kind,
                        onClick = { draft = draft.copy(serviceKind = kind) },
                        label = { Text(serviceKindLabel(kind)) },
                    )
                }
            }
            OutlinedTextField(
                value = everyKmText,
                onValueChange = { everyKmText = it.filter { c -> c.isDigit() } },
                label = { Text(stringResource(R.string.maintenance_field_every_km)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = everyMonthsText,
                onValueChange = { everyMonthsText = it.filter { c -> c.isDigit() } },
                label = { Text(stringResource(R.string.maintenance_field_every_months)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = onDelete, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun eventTypeLabel(type: MaintenanceEventType): String = stringResource(
    when (type) {
        MaintenanceEventType.SERVICE -> R.string.maintenance_type_service
        MaintenanceEventType.FUEL -> R.string.maintenance_type_fuel
        MaintenanceEventType.CHARGE -> R.string.maintenance_type_charge
        MaintenanceEventType.ODOMETER -> R.string.maintenance_type_odometer
        MaintenanceEventType.EXPENSE -> R.string.maintenance_type_expense
    }
)

@Composable
private fun serviceKindLabel(kind: ServiceKind): String = stringResource(
    when (kind) {
        ServiceKind.OIL_CHANGE -> R.string.maintenance_service_oil
        ServiceKind.TIRES -> R.string.maintenance_service_tires
        ServiceKind.BRAKES -> R.string.maintenance_service_brakes
        ServiceKind.INSPECTION -> R.string.maintenance_service_inspection
        ServiceKind.REVISION -> R.string.maintenance_service_revision
        ServiceKind.OTHER -> R.string.maintenance_service_other
    }
)

@Composable
private fun statsPeriodLabel(period: StatsPeriod): String = stringResource(
    when (period) {
        StatsPeriod.Days30 -> R.string.maintenance_period_30
        StatsPeriod.Days90 -> R.string.maintenance_period_90
        StatsPeriod.Year -> R.string.maintenance_period_year
        StatsPeriod.All -> R.string.maintenance_period_all
    }
)
