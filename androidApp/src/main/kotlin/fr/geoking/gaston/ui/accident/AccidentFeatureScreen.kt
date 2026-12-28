package fr.geoking.gaston.ui.accident

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sos
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import fr.geoking.gaston.feature.accident.AccidentProfile
import fr.geoking.gaston.ui.dashboard.GastonTheme
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

private enum class AccidentDest {
    Hub,
    Profile,
    PaperAide,
}

private enum class ConstatStep {
    Safety,
    Photos,
    Contacts,
    Constat,
    After,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccidentFeatureScreen(
    onBack: () -> Unit,
    onOpenEmergency: () -> Unit,
    viewModel: AccidentViewModel = koinViewModel(),
) {
    var dest by remember { mutableStateOf(AccidentDest.Hub) }
    val profile by viewModel.profile.collectAsState()
    val selectedVehicle by viewModel.selectedVehicle.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.seedFromVehicleSettingsIfNeeded()
    }

    BackHandler {
        if (dest == AccidentDest.Hub) onBack() else dest = AccidentDest.Hub
    }

    GastonTheme {
        when (dest) {
            AccidentDest.Hub -> AccidentHubScreen(
                profile = profile,
                vehicle = selectedVehicle,
                viewModel = viewModel,
                onBack = onBack,
                onOpenProfile = { dest = AccidentDest.Profile },
                onOpenPaperAide = { dest = AccidentDest.PaperAide },
                onOpenEmergency = onOpenEmergency,
            )
            AccidentDest.Profile -> AccidentProfileScreen(
                viewModel = viewModel,
                onBack = { dest = AccidentDest.Hub },
            )
            AccidentDest.PaperAide -> AccidentPaperAideScreen(
                profile = profile,
                vehicle = selectedVehicle,
                onBack = { dest = AccidentDest.Hub },
                onOpenProfile = { dest = AccidentDest.Profile },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccidentHubScreen(
    profile: AccidentProfile,
    vehicle: fr.geoking.gaston.UserVehicle?,
    viewModel: AccidentViewModel,
    onBack: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenPaperAide: () -> Unit,
    onOpenEmergency: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var stepIndex by remember { mutableIntStateOf(0) }
    val done = remember { mutableStateListOf(false, false, false, false, false) }
    val otherPhone by viewModel.otherDriverPhone.collectAsState()

    val steps = listOf(
        ConstatStep.Safety,
        ConstatStep.Photos,
        ConstatStep.Contacts,
        ConstatStep.Constat,
        ConstatStep.After,
    )
    val current = steps[stepIndex]

    fun flash(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun goTo(index: Int) {
        done[stepIndex] = true
        stepIndex = index.coerceIn(0, steps.lastIndex)
    }

    val shareBody = if (profile.phone.isNotBlank()) {
        stringResource(R.string.accident_share_phone_body, profile.fullName.ifBlank { "—" }, profile.phone)
    } else {
        stringResource(R.string.accident_share_phone_body_empty)
    }
    val shareSubject = stringResource(R.string.accident_share_phone_subject)
    val insurerPhone = vehicle?.insurerPhone.orEmpty().ifBlank { vehicle?.agencyPhone.orEmpty() }
    val insurerLabel = vehicle?.insurerName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.accident_call_insurer)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.accident_title),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (stepIndex == 0) onBack() else stepIndex--
                    }) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenProfile,
                        modifier = Modifier.testTag("accident_prefill_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = stringResource(R.string.accident_prefill_title),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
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
                .verticalScroll(rememberScrollState())
                .testTag("accident_hub"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QuickActionTile(
                    label = stringResource(R.string.accident_call_112),
                    icon = Icons.Default.Sos,
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                    onClick = {
                        dial(context, "112")
                        onOpenEmergency()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("accident_open_emergency_btn"),
                )
                QuickActionTile(
                    label = insurerLabel.take(12),
                    icon = Icons.Default.Phone,
                    container = Color(0xFFD7F3EB),
                    content = Color(0xFF0E7C66),
                    onClick = {
                        if (insurerPhone.isNotBlank()) {
                            dial(context, insurerPhone)
                        } else {
                            flash(context.getString(R.string.accident_prefill_status_empty))
                            onOpenProfile()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                QuickActionTile(
                    label = stringResource(R.string.accident_my_number_short),
                    icon = Icons.Default.Share,
                    container = MaterialTheme.colorScheme.primaryContainer,
                    content = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = {
                        if (profile.phone.isNotBlank()) {
                            shareText(context, shareSubject, shareBody)
                        } else {
                            flash(context.getString(R.string.accident_phone_missing))
                            onOpenProfile()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("accident_share_phone_btn"),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("accident_wizard"),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                steps.forEachIndexed { index, step ->
                    val selected = index == stepIndex
                    val completed = done[index]
                    StepTab(
                        label = stepShortLabel(step),
                        icon = stepIcon(step),
                        selected = selected,
                        completed = completed,
                        onClick = { goTo(index) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            when (current) {
                ConstatStep.Safety -> CueList(
                    lines = listOf(
                        stringResource(R.string.accident_cue_safety_1),
                        stringResource(R.string.accident_cue_safety_2),
                        stringResource(R.string.accident_cue_safety_3),
                        stringResource(R.string.accident_cue_safety_4),
                    ),
                )
                ConstatStep.Photos -> CueList(
                    lines = listOf(
                        stringResource(R.string.accident_cue_photos_1),
                        stringResource(R.string.accident_cue_photos_2),
                        stringResource(R.string.accident_cue_photos_3),
                        stringResource(R.string.accident_cue_photos_4),
                    ),
                )
                ConstatStep.Contacts -> ContactsStep(
                    profile = profile,
                    otherPhone = otherPhone,
                    onOtherPhoneChange = viewModel::setOtherDriverPhone,
                    onShareMine = {
                        if (profile.phone.isNotBlank()) {
                            shareText(context, shareSubject, shareBody)
                        } else {
                            flash(context.getString(R.string.accident_phone_missing))
                            onOpenProfile()
                        }
                    },
                    onCallOther = {
                        if (otherPhone.isNotBlank()) dial(context, otherPhone)
                    },
                )
                ConstatStep.Constat -> ConstatCopyStep(
                    profile = profile,
                    vehicle = vehicle,
                    onCopy = { label, value ->
                        copyText(context, label, value)
                        flash(context.getString(R.string.accident_copy) + " · " + label)
                    },
                    onOpenPaperAide = onOpenPaperAide,
                    onOpenProfile = onOpenProfile,
                )
                ConstatStep.After -> {
                    CueList(
                        lines = listOf(
                            stringResource(R.string.accident_cue_after_1),
                            stringResource(R.string.accident_cue_after_2),
                            stringResource(R.string.accident_cue_after_3),
                        ),
                    )
                    if (insurerPhone.isNotBlank()) {
                        OutlinedButton(
                            onClick = { dial(context, insurerPhone) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(24.dp),
                        ) {
                            Text(stringResource(R.string.accident_call_insurer))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { if (stepIndex > 0) stepIndex-- },
                    enabled = stepIndex > 0,
                    modifier = Modifier
                        .width(48.dp)
                        .height(48.dp),
                    contentPadding = PaddingValues(0.dp),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.accident_wizard_previous),
                    )
                }
                Button(
                    onClick = {
                        if (stepIndex < steps.lastIndex) {
                            goTo(stepIndex + 1)
                        } else {
                            done[stepIndex] = true
                            flash(context.getString(R.string.accident_wizard_done))
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("accident_wizard_next_btn"),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Text(
                        text = if (stepIndex < steps.lastIndex) {
                            stepShortLabel(steps[stepIndex + 1])
                        } else {
                            stringResource(R.string.accident_wizard_done)
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = if (stepIndex < steps.lastIndex) {
                            Icons.AutoMirrored.Filled.ArrowForward
                        } else {
                            Icons.Default.Check
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    label: String,
    icon: ImageVector,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = container,
        modifier = modifier.height(52.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StepTab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    completed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = when {
                selected -> MaterialTheme.colorScheme.primary
                completed -> Color(0xFFD7F3EB)
                else -> MaterialTheme.colorScheme.surface
            },
            border = BorderStroke(
                1.dp,
                when {
                    selected -> MaterialTheme.colorScheme.primary
                    completed -> Color(0xFFD7F3EB)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
            ),
            modifier = Modifier.size(38.dp),
        ) {
            Icon(
                imageVector = if (completed && !selected) Icons.Default.Check else icon,
                contentDescription = label,
                tint = when {
                    selected -> MaterialTheme.colorScheme.onPrimary
                    completed -> Color(0xFF0E7C66)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .padding(10.dp)
                    .size(18.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CueList(lines: List<String>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(modifier = Modifier.padding(6.dp)) {
            lines.forEachIndexed { index, line ->
                if (index > 0) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(22.dp),
                    ) {
                        Text(
                            text = (index + 1).toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 3.dp).fillMaxWidth(),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactsStep(
    profile: AccidentProfile,
    otherPhone: String,
    onOtherPhoneChange: (String) -> Unit,
    onShareMine: () -> Unit,
    onCallOther: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("accident_phone_exchange"),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BubbleIcon(
                    icon = Icons.Default.Person,
                    container = MaterialTheme.colorScheme.primaryContainer,
                    content = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.accident_me_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = profile.phone.ifBlank { stringResource(R.string.accident_phone_missing) },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (profile.phone.isBlank()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onShareMine,
                    modifier = Modifier
                        .size(40.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = stringResource(R.string.accident_share_my_phone),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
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
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BubbleIcon(
                    icon = Icons.Default.DirectionsCar,
                    container = Color(0xFFFFE4D6),
                    content = Color(0xFFC2410C),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.accident_other_driver_short),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = otherPhone,
                        onValueChange = onOtherPhoneChange,
                        singleLine = true,
                        placeholder = { Text("06 …") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("accident_other_phone_field"),
                        textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                }
                IconButton(
                    onClick = onCallOther,
                    enabled = otherPhone.isNotBlank(),
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Phone,
                        contentDescription = stringResource(R.string.accident_call_other),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConstatCopyStep(
    profile: AccidentProfile,
    vehicle: fr.geoking.gaston.UserVehicle?,
    onCopy: (label: String, value: String) -> Unit,
    onOpenPaperAide: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val rows = buildList {
        profile.fullName.takeIf { it.isNotBlank() }?.let {
            add(stringResource(R.string.accident_field_full_name) to it)
        }
        profile.licenseNumber.takeIf { it.isNotBlank() }?.let {
            add(stringResource(R.string.accident_field_license) to it)
        }
        vehicle?.plate?.takeIf { it.isNotBlank() }?.let {
            add(stringResource(R.string.accident_field_plate) to it)
        }
        val insurer = buildList {
            vehicle?.insurerName?.takeIf { it.isNotBlank() }?.let { add(it) }
            vehicle?.insurerPhone?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString(" · ")
        if (insurer.isNotBlank()) {
            add(stringResource(R.string.accident_field_insurer) to insurer)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            if (rows.isEmpty()) {
                Text(
                    text = stringResource(R.string.accident_prefill_status_empty),
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                rows.forEachIndexed { index, (label, value) ->
                    if (index > 0) {
                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { onCopy(label, value) }) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.accident_copy),
                            )
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onOpenProfile,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(22.dp),
            ) {
                Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.accident_prefill_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = onOpenPaperAide,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag("accident_paper_btn"),
                shape = RoundedCornerShape(22.dp),
            ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.accident_open_paper_aide_short), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun BubbleIcon(
    icon: ImageVector,
    container: Color,
    content: Color,
) {
    Surface(
        shape = CircleShape,
        color = container,
        modifier = Modifier.size(36.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.padding(8.dp),
        )
    }
}

@Composable
private fun stepShortLabel(step: ConstatStep): String = stringResource(
    when (step) {
        ConstatStep.Safety -> R.string.accident_step_safety
        ConstatStep.Photos -> R.string.accident_step_photos
        ConstatStep.Contacts -> R.string.accident_step_contacts
        ConstatStep.Constat -> R.string.accident_step_constat
        ConstatStep.After -> R.string.accident_step_after
    }
)

private fun stepIcon(step: ConstatStep): ImageVector = when (step) {
    ConstatStep.Safety -> Icons.Default.Shield
    ConstatStep.Photos -> Icons.Default.CameraAlt
    ConstatStep.Contacts -> Icons.Default.Phone
    ConstatStep.Constat -> Icons.Default.Description
    ConstatStep.After -> Icons.Default.Check
}

internal fun copyText(context: Context, label: String, text: String) {
    if (text.isBlank()) return
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

internal fun shareText(context: Context, subject: String, text: String) {
    if (text.isBlank()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(
        Intent.createChooser(intent, subject).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
    )
}

internal fun dial(context: Context, number: String) {
    val sanitized = number.replace(" ", "")
    if (sanitized.isBlank()) return
    try {
        context.startActivity(
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$sanitized")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    } catch (_: Exception) {
        // Tablet / no dialer
    }
}

internal fun sendSms(context: Context, number: String, body: String) {
    val sanitized = number.replace(" ", "")
    val uri = if (sanitized.isBlank()) {
        Uri.parse("smsto:")
    } else {
        Uri.parse("smsto:$sanitized")
    }
    try {
        context.startActivity(
            Intent(Intent.ACTION_SENDTO, uri).apply {
                putExtra("sms_body", body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    } catch (_: Exception) {
        shareText(context, context.getString(R.string.accident_share_phone_subject), body)
    }
}

@Composable
internal fun PrefillValueRow(
    label: String,
    value: String,
    onCopy: (() -> Unit)? = null,
) {
    if (value.isBlank()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (onCopy != null) {
            OutlinedButton(onClick = onCopy) {
                Text(stringResource(R.string.accident_copy))
            }
        }
    }
}
