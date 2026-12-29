package fr.geoking.gaston.update

import android.content.Context
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.InstallStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot used when recovering UI after Activity recreation / resume.
 * Mirrors the fields we read from Play's [com.google.android.play.core.appupdate.AppUpdateInfo].
 */
data class UpdateInfoSnapshot(
    val installStatus: Int,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val updateAvailability: Int,
)

/**
 * Observes Play flexible-update install state (including real byte progress) without
 * starting a second update flow.
 *
 * Scoped as a process singleton (Koin) so bubble state survives configuration changes.
 * Call [start] from the Activity; [refresh] on resume so recreation re-reads Play and
 * clears stale Installing when the session is gone.
 */
class PlayUpdateProgressMonitor(
    context: Context,
    appUpdateManager: AppUpdateManager = AppUpdateManagerFactory.create(context.applicationContext),
) {
    private val manager = appUpdateManager

    private val _bubbleState = MutableStateFlow<UpdateBubbleState>(UpdateBubbleState.Hidden)
    val bubbleState: StateFlow<UpdateBubbleState> = _bubbleState.asStateFlow()

    private val listener = InstallStateUpdatedListener { state ->
        applyLiveInstallState(
            installStatus = state.installStatus(),
            bytesDownloaded = state.bytesDownloaded(),
            totalBytes = state.totalBytesToDownload(),
        )
    }

    private var started = false

    fun start() {
        if (started) return
        started = true
        manager.registerListener(listener)
        refresh()
    }

    fun stop() {
        if (!started) return
        started = false
        manager.unregisterListener(listener)
    }

    /** Re-read current install status / bytes (e.g. after resume or configuration change). */
    fun refresh() {
        manager.appUpdateInfo
            .addOnSuccessListener { info ->
                applyRefreshSnapshot(
                    UpdateInfoSnapshot(
                        installStatus = info.installStatus(),
                        bytesDownloaded = info.bytesDownloaded(),
                        totalBytes = info.totalBytesToDownload(),
                        updateAvailability = info.updateAvailability(),
                    ),
                )
            }
            .addOnFailureListener {
                // Cannot confirm Play state — clear sticky Installing so rotation never
                // leaves a permanent "Installation…" bubble when the query fails.
                if (_bubbleState.value is UpdateBubbleState.Installing) {
                    _bubbleState.value = UpdateBubbleState.Hidden
                }
            }
    }

    /** Live [InstallState] callback path (trusted while the listener is registered). */
    fun applyLiveInstallState(
        installStatus: Int,
        bytesDownloaded: Long,
        totalBytes: Long,
    ) {
        _bubbleState.value = mapInstallProgressToBubbleState(
            installStatus = installStatus,
            bytesDownloaded = bytesDownloaded,
            totalBytes = totalBytes,
        )
    }

    /**
     * AppUpdateInfo snapshot path used after recreation / resume.
     * Clears stale INSTALLING when Play no longer reports an in-progress session.
     */
    fun applyRefreshSnapshot(snapshot: UpdateInfoSnapshot) {
        _bubbleState.value = mapAppUpdateInfoToBubbleState(
            installStatus = snapshot.installStatus,
            bytesDownloaded = snapshot.bytesDownloaded,
            totalBytes = snapshot.totalBytes,
            updateAvailability = snapshot.updateAvailability,
        )
    }

    /** Test / preview hook: apply a mapped state without going through Play. */
    internal fun publishForTests(state: UpdateBubbleState) {
        _bubbleState.value = state
    }
}

/** Install statuses that mean an update session is actively running. */
fun isInstallSessionActive(installStatus: Int): Boolean =
    installStatus == InstallStatus.PENDING ||
        installStatus == InstallStatus.DOWNLOADING ||
        installStatus == InstallStatus.INSTALLING ||
        installStatus == InstallStatus.DOWNLOADED
