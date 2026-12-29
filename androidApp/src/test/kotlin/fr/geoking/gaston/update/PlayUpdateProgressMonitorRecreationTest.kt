package fr.geoking.gaston.update

import android.content.Context
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Simulates Activity recreation (rotation) while an update is in flight.
 *
 * Play's AppUpdateManager is not exercised; we feed live events then refresh
 * snapshots the same way [PlayUpdateProgressMonitor.refresh] does after resume.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayUpdateProgressMonitorRecreationTest {

    private lateinit var monitor: PlayUpdateProgressMonitor

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        // Real AppUpdateManager from Robolectric/Play stub is unused: we drive
        // applyLiveInstallState / applyRefreshSnapshot directly.
        monitor = PlayUpdateProgressMonitor(
            context = context,
            appUpdateManager = AppUpdateManagerFactoryCompat.create(context),
        )
    }

    @Test
    fun recreationDuringDownload_keepsProgressFromRefreshSnapshot() {
        monitor.applyLiveInstallState(
            installStatus = InstallStatus.DOWNLOADING,
            bytesDownloaded = 400L,
            totalBytes = 1000L,
        )
        val before = monitor.bubbleState.value as UpdateBubbleState.Downloading
        assertEquals(40, before.percent)

        // Activity recreated → resume refresh with same in-progress download.
        monitor.applyRefreshSnapshot(
            UpdateInfoSnapshot(
                installStatus = InstallStatus.DOWNLOADING,
                bytesDownloaded = 450L,
                totalBytes = 1000L,
                updateAvailability = UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS,
            ),
        )
        val after = monitor.bubbleState.value as UpdateBubbleState.Downloading
        assertEquals(45, after.percent)
    }

    @Test
    fun recreationDuringInstallation_withActiveSession_keepsInstalling() {
        monitor.applyLiveInstallState(
            installStatus = InstallStatus.INSTALLING,
            bytesDownloaded = 0L,
            totalBytes = 0L,
        )
        assertEquals(UpdateBubbleState.Installing, monitor.bubbleState.value)

        monitor.applyRefreshSnapshot(
            UpdateInfoSnapshot(
                installStatus = InstallStatus.INSTALLING,
                bytesDownloaded = 0L,
                totalBytes = 0L,
                updateAvailability = UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS,
            ),
        )
        assertEquals(UpdateBubbleState.Installing, monitor.bubbleState.value)
    }

    @Test
    fun recreationDuringInstallation_staleInstalling_hidesBubble() {
        monitor.applyLiveInstallState(
            installStatus = InstallStatus.INSTALLING,
            bytesDownloaded = 0L,
            totalBytes = 0L,
        )
        assertEquals(UpdateBubbleState.Installing, monitor.bubbleState.value)

        // After rotation Play no longer reports an in-progress session (stale INSTALLING).
        monitor.applyRefreshSnapshot(
            UpdateInfoSnapshot(
                installStatus = InstallStatus.INSTALLING,
                bytesDownloaded = 0L,
                totalBytes = 0L,
                updateAvailability = UpdateAvailability.UPDATE_NOT_AVAILABLE,
            ),
        )
        assertEquals(UpdateBubbleState.Hidden, monitor.bubbleState.value)
    }

    @Test
    fun recreationAfterDownloaded_stillShowsInstallingForRestart() {
        monitor.applyLiveInstallState(
            installStatus = InstallStatus.DOWNLOADED,
            bytesDownloaded = 1000L,
            totalBytes = 1000L,
        )
        assertEquals(UpdateBubbleState.Installing, monitor.bubbleState.value)

        monitor.applyRefreshSnapshot(
            UpdateInfoSnapshot(
                installStatus = InstallStatus.DOWNLOADED,
                bytesDownloaded = 1000L,
                totalBytes = 1000L,
                updateAvailability = UpdateAvailability.UPDATE_AVAILABLE,
            ),
        )
        assertEquals(UpdateBubbleState.Installing, monitor.bubbleState.value)
    }

    @Test
    fun recreationAfterFailure_showsFailed() {
        monitor.applyLiveInstallState(
            installStatus = InstallStatus.DOWNLOADING,
            bytesDownloaded = 100L,
            totalBytes = 1000L,
        )

        monitor.applyRefreshSnapshot(
            UpdateInfoSnapshot(
                installStatus = InstallStatus.FAILED,
                bytesDownloaded = 100L,
                totalBytes = 1000L,
                updateAvailability = UpdateAvailability.UPDATE_NOT_AVAILABLE,
            ),
        )
        assertTrue(monitor.bubbleState.value is UpdateBubbleState.Failed)
    }

    @Test
    fun recreationAfterCancel_showsCanceled() {
        monitor.applyLiveInstallState(
            installStatus = InstallStatus.DOWNLOADING,
            bytesDownloaded = 100L,
            totalBytes = 1000L,
        )

        monitor.applyRefreshSnapshot(
            UpdateInfoSnapshot(
                installStatus = InstallStatus.CANCELED,
                bytesDownloaded = 100L,
                totalBytes = 1000L,
                updateAvailability = UpdateAvailability.UPDATE_NOT_AVAILABLE,
            ),
        )
        assertEquals(UpdateBubbleState.Canceled, monitor.bubbleState.value)
    }

    @Test
    fun liveFailure_mapsToFailed() {
        monitor.applyLiveInstallState(InstallStatus.FAILED, 0L, 0L)
        assertTrue(monitor.bubbleState.value is UpdateBubbleState.Failed)
    }

    @Test
    fun liveCancel_mapsToCanceled() {
        monitor.applyLiveInstallState(InstallStatus.CANCELED, 0L, 0L)
        assertEquals(UpdateBubbleState.Canceled, monitor.bubbleState.value)
    }
}

/**
 * Thin wrapper so the monitor constructor can run under Robolectric without
 * requiring a real Play Store binding for these snapshot-driven tests.
 */
private object AppUpdateManagerFactoryCompat {
    fun create(context: Context): AppUpdateManager =
        com.google.android.play.core.appupdate.AppUpdateManagerFactory.create(context)
}
