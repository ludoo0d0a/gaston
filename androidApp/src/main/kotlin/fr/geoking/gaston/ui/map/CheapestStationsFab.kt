package fr.geoking.gaston.ui.map

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.geoking.gaston.R
import fr.geoking.gaston.poi.CheapestEnergyScope
import fr.geoking.gaston.poi.CheapestStationsMode

private enum class FabMenuPage { Root, Plus }

/**
 * Shared cheapest-stations FAB for Google Maps and MapLibre.
 *
 * - Short tap: [CheapestStationsMode.nextOnTap]
 * - Long press: haptic + tooltip header + mode menu (with Fuel "Plus" submenu)
 *
 * Keep [mode] / [energyScope] stable across pan frames; only change when the user or
 * search-mode reset updates them — avoids FAB recomposition during Paris pans.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CheapestStationsFab(
    mode: CheapestStationsMode,
    energyScope: CheapestEnergyScope,
    onModeChange: (CheapestStationsMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var menuPage by remember { mutableStateOf(FabMenuPage.Root) }
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val active = mode.isActive
    val containerColor =
        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val contentColor =
        if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
    val plusModes = remember(energyScope) { CheapestStationsMode.plusModesFor(energyScope) }
    val rootModes = remember(energyScope) { CheapestStationsMode.rootMenuModesFor(energyScope) }

    Box(modifier = modifier) {
        if (menuExpanded) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(bottom = 64.dp)
                    .widthIn(max = 220.dp),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 3.dp,
            ) {
                Text(
                    text = mode.tooltipLabel(),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(56.dp)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, radius = 28.dp),
                    role = Role.Button,
                    onClick = { onModeChange(mode.nextOnTap(energyScope)) },
                    onLongClick = {
                        view.performHapticFeedback(
                            android.view.HapticFeedbackConstants.LONG_PRESS,
                        )
                        menuPage = FabMenuPage.Root
                        menuExpanded = true
                    },
                ),
            shape = FloatingActionButtonDefaults.shape,
            color = containerColor,
            contentColor = contentColor,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
        ) {
            CheapestFabBadges(
                mode = mode,
                active = active,
                contentColor = contentColor,
            )
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = {
                menuExpanded = false
                menuPage = FabMenuPage.Root
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.widthIn(min = 220.dp),
        ) {
            when (menuPage) {
                FabMenuPage.Root -> {
                    Text(
                        text = mode.tooltipLabel(),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider()
                    rootModes.forEach { entry ->
                        ModeMenuItem(
                            mode = entry,
                            selected = mode == entry,
                            onSelect = {
                                menuExpanded = false
                                menuPage = FabMenuPage.Root
                                onModeChange(entry)
                            },
                        )
                    }
                    if (plusModes.isNotEmpty() && energyScope == CheapestEnergyScope.Fuel) {
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.cheapest_mode_plus),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            },
                            onClick = { menuPage = FabMenuPage.Plus },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                }
                FabMenuPage.Plus -> {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.cheapest_mode_plus),
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                        onClick = { menuPage = FabMenuPage.Root },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        },
                    )
                    HorizontalDivider()
                    plusModes.forEach { entry ->
                        ModeMenuItem(
                            mode = entry,
                            selected = mode == entry,
                            onSelect = {
                                menuExpanded = false
                                menuPage = FabMenuPage.Root
                                onModeChange(entry)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CheapestFabBadges(
    mode: CheapestStationsMode,
    active: Boolean,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Icon(
            painter = painterResource(R.drawable.ic_cheapest_price),
            contentDescription = stringResource(R.string.action_show_cheapest_list),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = if (active) 6.dp else 0.dp)
                .size(24.dp),
        )
        if (!active) return
        mode.stationCountBadge?.let { count ->
            Text(
                text = count,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = 5.dp),
                color = contentColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 10.sp,
            )
        }
        mode.travelTimeBadge?.let { time ->
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    modifier = Modifier.size(9.dp),
                    tint = contentColor,
                )
                Text(
                    text = time,
                    color = contentColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 9.sp,
                    modifier = Modifier.padding(start = 1.dp),
                )
            }
        }
        mode.smartBadge?.let { badge ->
            Text(
                text = badge,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp),
                color = contentColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 10.sp,
            )
        }
    }
}

@Composable
private fun ModeMenuItem(
    mode: CheapestStationsMode,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(mode.menuLabel()) },
        onClick = onSelect,
        leadingIcon = {
            RadioButton(
                selected = selected,
                onClick = onSelect,
            )
        },
    )
}

@Composable
private fun CheapestStationsMode.menuLabel(): String = stringResource(
    when (this) {
        CheapestStationsMode.OFF -> R.string.cheapest_mode_off
        CheapestStationsMode.TOP_6 -> R.string.cheapest_mode_top_6
        CheapestStationsMode.TOP_15 -> R.string.cheapest_mode_top_15
        CheapestStationsMode.TOP_10_UNDER_10_MIN -> R.string.cheapest_mode_top_10_under_10_min
        CheapestStationsMode.TOP_10_UNDER_5_MIN -> R.string.cheapest_mode_top_10_under_5_min
        CheapestStationsMode.BEST_REAL_COST -> R.string.cheapest_mode_best_real_cost
        CheapestStationsMode.AHEAD_ON_ROUTE -> R.string.cheapest_mode_ahead_on_route
        CheapestStationsMode.OPEN_24H -> R.string.cheapest_mode_open_24h
        CheapestStationsMode.OFF_HIGHWAY -> R.string.cheapest_mode_off_highway
        CheapestStationsMode.FRESH_IN_STOCK -> R.string.cheapest_mode_fresh_in_stock
        CheapestStationsMode.EV_FAST_AVAILABLE -> R.string.cheapest_mode_ev_fast_available
        CheapestStationsMode.MY_BRANDS -> R.string.cheapest_mode_my_brands
    }
)

@Composable
private fun CheapestStationsMode.tooltipLabel(): String {
    val name = menuLabel()
    val hint = stringResource(R.string.cheapest_mode_tap_hint)
    return "$name — $hint"
}
