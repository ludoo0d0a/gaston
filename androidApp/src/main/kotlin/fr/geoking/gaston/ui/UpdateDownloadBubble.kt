package fr.geoking.gaston.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import fr.geoking.gaston.R
import fr.geoking.gaston.ThemeMode
import fr.geoking.gaston.ui.dashboard.GastonTheme
import fr.geoking.gaston.update.UpdateBubbleState
import kotlinx.coroutines.delay

/** How long failure / cancel feedback stays visible before the bubble hides. */
private const val TRANSIENT_MESSAGE_MS = 3_000L

/**
 * Floating update bubble (Vincent-style), shown above nav / system insets.
 *
 * Place inside a full-screen [Box] with [Alignment.BottomCenter]. The card only
 * occupies its own bounds so touches outside it reach the map / controls.
 */
@Composable
fun UpdateDownloadBubble(
    state: UpdateBubbleState,
    modifier: Modifier = Modifier,
) {
    var displayState by remember { mutableStateOf(state) }

    // Keep a brief failure/cancel message, then hide locally so the bubble never sticks.
    LaunchedEffect(state) {
        displayState = state
        when (state) {
            is UpdateBubbleState.Failed,
            is UpdateBubbleState.Canceled,
            -> {
                delay(TRANSIENT_MESSAGE_MS)
                displayState = UpdateBubbleState.Hidden
            }
            else -> Unit
        }
    }

    when (val current = displayState) {
        UpdateBubbleState.Hidden -> Unit
        else -> {
            UpdateDownloadBubbleCard(
                state = current,
                modifier = modifier
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
                    .fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun UpdateDownloadBubbleCard(
    state: UpdateBubbleState,
    modifier: Modifier = Modifier,
) {
    val title: String
    val subtitle: String?
    val progressFraction: Float?
    val percent: Int?
    val accessibilitySummary: String

    when (state) {
        UpdateBubbleState.Waiting -> {
            title = stringResource(R.string.update_waiting)
            subtitle = stringResource(R.string.update_restart_hint)
            progressFraction = null
            percent = null
            accessibilitySummary = title
        }
        is UpdateBubbleState.Downloading -> {
            title = stringResource(R.string.update_downloading)
            subtitle = stringResource(R.string.update_restart_hint)
            progressFraction = state.progressFraction
            percent = state.percent
            // Title only in the live region — percent lives on ProgressBarRangeInfo
            // so TalkBack does not re-announce every tick.
            accessibilitySummary = title
        }
        UpdateBubbleState.Installing -> {
            title = stringResource(R.string.update_installing)
            subtitle = stringResource(R.string.update_restart_hint)
            progressFraction = null
            percent = null
            accessibilitySummary = title
        }
        is UpdateBubbleState.Failed -> {
            title = stringResource(R.string.update_failed)
            subtitle = state.message
            progressFraction = null
            percent = null
            accessibilitySummary = title
        }
        UpdateBubbleState.Canceled -> {
            title = stringResource(R.string.update_canceled)
            subtitle = null
            progressFraction = null
            percent = null
            accessibilitySummary = title
        }
        UpdateBubbleState.Hidden -> return
    }

    val showProgressBar = state is UpdateBubbleState.Waiting ||
        state is UpdateBubbleState.Downloading ||
        state is UpdateBubbleState.Installing

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = accessibilitySummary
            liveRegion = LiveRegionMode.Polite
            testTag = "update_download_bubble"
            if (progressFraction != null) {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = progressFraction,
                    range = 0f..1f,
                )
            }
        },
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 6.dp,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 4,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                    )
                }
            }
            if (showProgressBar) {
                UpdateProgressRow(
                    progressFraction = progressFraction,
                    percent = percent,
                )
            }
        }
    }
}

@Composable
private fun UpdateProgressRow(
    progressFraction: Float?,
    percent: Int?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (progressFraction != null) {
            LinearProgressIndicator(
                progress = { progressFraction },
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            Text(
                text = stringResource(R.string.update_progress_percent, percent ?: 0),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
            )
        }
    }
}

@Preview(name = "Update bubble light 0%", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
private fun UpdateDownloadBubblePreviewLight0() {
    BubblePreviewHost(dark = false) {
        UpdateDownloadBubbleCard(
            state = UpdateBubbleState.Downloading(progressFraction = 0f, percent = 0),
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
        )
    }
}

@Preview(name = "Update bubble light 45%", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
private fun UpdateDownloadBubblePreviewLight45() {
    BubblePreviewHost(dark = false) {
        UpdateDownloadBubbleCard(
            state = UpdateBubbleState.Downloading(progressFraction = 0.45f, percent = 45),
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
        )
    }
}

@Preview(name = "Update bubble light installing", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
private fun UpdateDownloadBubblePreviewLightInstalling() {
    BubblePreviewHost(dark = false) {
        UpdateDownloadBubbleCard(
            state = UpdateBubbleState.Installing,
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
        )
    }
}

@Preview(
    name = "Update bubble dark 0%",
    widthDp = 412,
    heightDp = 915,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Composable
private fun UpdateDownloadBubblePreviewDark0() {
    BubblePreviewHost(dark = true) {
        UpdateDownloadBubbleCard(
            state = UpdateBubbleState.Downloading(progressFraction = 0f, percent = 0),
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
        )
    }
}

@Preview(
    name = "Update bubble dark 45%",
    widthDp = 412,
    heightDp = 915,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Composable
private fun UpdateDownloadBubblePreviewDark45() {
    BubblePreviewHost(dark = true) {
        UpdateDownloadBubbleCard(
            state = UpdateBubbleState.Downloading(progressFraction = 0.45f, percent = 45),
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
        )
    }
}

@Preview(
    name = "Update bubble dark installing",
    widthDp = 412,
    heightDp = 915,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Composable
private fun UpdateDownloadBubblePreviewDarkInstalling() {
    BubblePreviewHost(dark = true) {
        UpdateDownloadBubbleCard(
            state = UpdateBubbleState.Installing,
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun BubblePreviewHost(dark: Boolean, content: @Composable () -> Unit) {
    GastonTheme(
        themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 48.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            content()
        }
    }
}
