package fr.geoking.gaston.update

import com.google.android.play.core.install.model.InstallStatus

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
 * Maps Play [InstallStatus] + byte counters to [UpdateBubbleState].
 *
 * Pure function — unit-tested without Play services.
 */
fun mapInstallProgressToBubbleState(
    installStatus: Int,
    bytesDownloaded: Long,
    totalBytes: Long,
): UpdateBubbleState {
    return when (installStatus) {
        InstallStatus.PENDING -> UpdateBubbleState.Waiting
        InstallStatus.DOWNLOADING -> {
            val fraction = progressFractionOrNull(bytesDownloaded, totalBytes)
            UpdateBubbleState.Downloading(
                progressFraction = fraction,
                percent = fraction?.let { (it * 100f).toInt().coerceIn(0, 100) },
            )
        }
        InstallStatus.INSTALLING,
        InstallStatus.DOWNLOADED,
        -> UpdateBubbleState.Installing
        InstallStatus.FAILED -> UpdateBubbleState.Failed()
        InstallStatus.CANCELED -> UpdateBubbleState.Canceled
        else -> UpdateBubbleState.Hidden
    }
}

/**
 * @return fraction in 0f..1f when [totalBytes] > 0, otherwise null (unknown / zero total).
 */
fun progressFractionOrNull(bytesDownloaded: Long, totalBytes: Long): Float? {
    if (totalBytes <= 0L) return null
    val raw = bytesDownloaded.toDouble() / totalBytes.toDouble()
    return raw.toFloat().coerceIn(0f, 1f)
}
