package fr.geoking.gaston.update

import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * UI model for the floating in-app update bubble on the phone.
 *
 * Progress is only determinate when Play reports a positive [totalBytes].
 * Never invents a percentage from an unknown total.
 */
sealed class UpdateBubbleState {
    data object Hidden : UpdateBubbleState()

    /** Flexible update accepted but download has not started yet. */
    data object Waiting : UpdateBubbleState()

    /**
     * @param progressFraction 0f..1f when known, or null for an indeterminate bar
     * @param percent 0..100 when [progressFraction] is known
     */
    data class Downloading(
        val progressFraction: Float?,
        val percent: Int?,
    ) : UpdateBubbleState()

    /** Package downloaded and/or being applied; app will restart via [completeUpdate]. */
    data object Installing : UpdateBubbleState()

    data class Failed(val message: String? = null) : UpdateBubbleState()

    data object Canceled : UpdateBubbleState()
}

/**
 * Maps a live Play [InstallState] callback to [UpdateBubbleState].
 *
 * Live events are trusted: an [InstallStatus.INSTALLING] callback means install is
 * happening now. Use [mapAppUpdateInfoToBubbleState] for resume/recreation snapshots.
 */
fun mapInstallProgressToBubbleState(
    installStatus: Int,
    bytesDownloaded: Long,
    totalBytes: Long,
): UpdateBubbleState {
    return when (installStatus) {
        InstallStatus.PENDING -> UpdateBubbleState.Waiting
        InstallStatus.DOWNLOADING -> downloadingState(bytesDownloaded, totalBytes)
        InstallStatus.INSTALLING,
        InstallStatus.DOWNLOADED,
        -> UpdateBubbleState.Installing
        InstallStatus.FAILED -> UpdateBubbleState.Failed()
        InstallStatus.CANCELED -> UpdateBubbleState.Canceled
        InstallStatus.INSTALLED -> UpdateBubbleState.Hidden
        else -> UpdateBubbleState.Hidden
    }
}

/**
 * Maps an [AppUpdateInfo] snapshot (resume / Activity recreation) to [UpdateBubbleState].
 *
 * Unlike live [InstallState] callbacks, snapshots can report a stale
 * [InstallStatus.INSTALLING] after the session ended (common after rotation).
 * Require [UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS] for INSTALLING,
 * and always honour terminal FAILED / CANCELED / INSTALLED.
 */
fun mapAppUpdateInfoToBubbleState(
    installStatus: Int,
    bytesDownloaded: Long,
    totalBytes: Long,
    updateAvailability: Int,
): UpdateBubbleState {
    when (installStatus) {
        InstallStatus.FAILED -> return UpdateBubbleState.Failed()
        InstallStatus.CANCELED -> return UpdateBubbleState.Canceled
        InstallStatus.INSTALLED -> return UpdateBubbleState.Hidden
    }

    val sessionInProgress =
        updateAvailability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS

    return when (installStatus) {
        InstallStatus.PENDING -> {
            if (sessionInProgress) UpdateBubbleState.Waiting else UpdateBubbleState.Hidden
        }
        InstallStatus.DOWNLOADING -> {
            if (sessionInProgress) {
                downloadingState(bytesDownloaded, totalBytes)
            } else {
                UpdateBubbleState.Hidden
            }
        }
        InstallStatus.INSTALLING -> {
            // Stale INSTALLING after recreation without an active session must not stick.
            if (sessionInProgress) UpdateBubbleState.Installing else UpdateBubbleState.Hidden
        }
        InstallStatus.DOWNLOADED -> {
            // Bytes are on device; completeUpdate() will restart. Show until process dies.
            UpdateBubbleState.Installing
        }
        else -> UpdateBubbleState.Hidden
    }
}

private fun downloadingState(bytesDownloaded: Long, totalBytes: Long): UpdateBubbleState {
    val fraction = progressFractionOrNull(bytesDownloaded, totalBytes)
    return UpdateBubbleState.Downloading(
        progressFraction = fraction,
        percent = fraction?.let { (it * 100f).toInt().coerceIn(0, 100) },
    )
}

/**
 * @return fraction in 0f..1f when [totalBytes] > 0, otherwise null (unknown / zero total).
 */
fun progressFractionOrNull(bytesDownloaded: Long, totalBytes: Long): Float? {
    if (totalBytes <= 0L) return null
    val raw = bytesDownloaded.toDouble() / totalBytes.toDouble()
    return raw.toFloat().coerceIn(0f, 1f)
}
