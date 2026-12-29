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
 * Observes Play flexible-update install state (including real byte progress) without
 * starting a second update flow.
 *
 * Uses a separate [AppUpdateManager] listener alongside
 * [fr.geoking.tools.inappupdate.InAppUpdateHelper]; both listen to the same Play session.
 * Call [start] from the Activity lifecycle and [refresh] on resume so rotation / process
 * recreation recovers mid-download status from [AppUpdateManager.getAppUpdateInfo].
 */
class PlayUpdateProgressMonitor(
    context: Context,
    appUpdateManager: AppUpdateManager = AppUpdateManagerFactory.create(context.applicationContext),
) {
    private val manager = appUpdateManager

    private val _bubbleState = MutableStateFlow<UpdateBubbleState>(UpdateBubbleState.Hidden)
    val bubbleState: StateFlow<UpdateBubbleState> = _bubbleState.asStateFlow()

    private val listener = InstallStateUpdatedListener { state ->
        publish(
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
                publish(
                    installStatus = info.installStatus(),
                    bytesDownloaded = info.bytesDownloaded(),
                    totalBytes = info.totalBytesToDownload(),
                )
            }
            .addOnFailureListener {
                // Keep last known state; do not invent progress on a transient query failure.
            }
    }

    /**
     * Test / preview hook: apply a mapped state without going through Play.
     */
    internal fun publishForTests(state: UpdateBubbleState) {
        _bubbleState.value = state
    }

    private fun publish(installStatus: Int, bytesDownloaded: Long, totalBytes: Long) {
        _bubbleState.value = mapInstallProgressToBubbleState(
            installStatus = installStatus,
            bytesDownloaded = bytesDownloaded,
            totalBytes = totalBytes,
        )
    }
}

/** Install statuses that mean an update session is actively running. */
fun isInstallSessionActive(installStatus: Int): Boolean =
    installStatus == InstallStatus.PENDING ||
        installStatus == InstallStatus.DOWNLOADING ||
        installStatus == InstallStatus.INSTALLING ||
        installStatus == InstallStatus.DOWNLOADED
