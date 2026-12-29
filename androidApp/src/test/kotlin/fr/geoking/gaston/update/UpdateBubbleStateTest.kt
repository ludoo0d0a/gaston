package fr.geoking.gaston.update

import com.google.android.play.core.install.model.InstallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateBubbleStateTest {

    @Test
    fun pending_mapsToWaiting() {
        val state = mapInstallProgressToBubbleState(
            installStatus = InstallStatus.PENDING,
            bytesDownloaded = 0L,
            totalBytes = 0L,
        )
        assertEquals(UpdateBubbleState.Waiting, state)
    }

    @Test
    fun downloading_withKnownTotal_mapsToDeterminateProgress() {
        val state = mapInstallProgressToBubbleState(
            installStatus = InstallStatus.DOWNLOADING,
            bytesDownloaded = 450L,
            totalBytes = 1000L,
        )
        assertTrue(state is UpdateBubbleState.Downloading)
        val downloading = state as UpdateBubbleState.Downloading
        assertEquals(0.45f, downloading.progressFraction!!, 0.0001f)
        assertEquals(45, downloading.percent)
    }

    @Test
    fun downloading_atZeroPercent_keepsDeterminateBar() {
        val state = mapInstallProgressToBubbleState(
            installStatus = InstallStatus.DOWNLOADING,
            bytesDownloaded = 0L,
            totalBytes = 2048L,
        )
        val downloading = state as UpdateBubbleState.Downloading
        assertEquals(0f, downloading.progressFraction!!, 0.0001f)
        assertEquals(0, downloading.percent)
    }

    @Test
    fun downloading_withZeroTotal_isIndeterminate() {
        val state = mapInstallProgressToBubbleState(
            installStatus = InstallStatus.DOWNLOADING,
            bytesDownloaded = 100L,
            totalBytes = 0L,
        )
        val downloading = state as UpdateBubbleState.Downloading
        assertNull(downloading.progressFraction)
        assertNull(downloading.percent)
    }

    @Test
    fun downloading_withNegativeTotal_isIndeterminate() {
        val state = mapInstallProgressToBubbleState(
            installStatus = InstallStatus.DOWNLOADING,
            bytesDownloaded = 100L,
            totalBytes = -1L,
        )
        val downloading = state as UpdateBubbleState.Downloading
        assertNull(downloading.progressFraction)
        assertNull(downloading.percent)
    }

    @Test
    fun installing_mapsToInstalling() {
        assertEquals(
            UpdateBubbleState.Installing,
            mapInstallProgressToBubbleState(InstallStatus.INSTALLING, 0L, 0L),
        )
    }

    @Test
    fun downloaded_mapsToInstalling_becauseAppRestartsViaCompleteUpdate() {
        assertEquals(
            UpdateBubbleState.Installing,
            mapInstallProgressToBubbleState(InstallStatus.DOWNLOADED, 1000L, 1000L),
        )
    }

    @Test
    fun failed_mapsToFailed() {
        assertTrue(
            mapInstallProgressToBubbleState(InstallStatus.FAILED, 0L, 0L)
                is UpdateBubbleState.Failed,
        )
    }

    @Test
    fun canceled_mapsToCanceled() {
        assertEquals(
            UpdateBubbleState.Canceled,
            mapInstallProgressToBubbleState(InstallStatus.CANCELED, 0L, 0L),
        )
    }

    @Test
    fun unknown_mapsToHidden() {
        assertEquals(
            UpdateBubbleState.Hidden,
            mapInstallProgressToBubbleState(InstallStatus.UNKNOWN, 0L, 0L),
        )
    }

    @Test
    fun progressFractionOrNull_clampsAboveOne() {
        assertEquals(1f, progressFractionOrNull(1500L, 1000L)!!, 0.0001f)
    }

    @Test
    fun progressFractionOrNull_unknownTotal() {
        assertNull(progressFractionOrNull(10L, 0L))
        assertNull(progressFractionOrNull(10L, -5L))
    }

    @Test
    fun isInstallSessionActive_coversInFlightStatuses() {
        assertTrue(isInstallSessionActive(InstallStatus.PENDING))
        assertTrue(isInstallSessionActive(InstallStatus.DOWNLOADING))
        assertTrue(isInstallSessionActive(InstallStatus.INSTALLING))
        assertTrue(isInstallSessionActive(InstallStatus.DOWNLOADED))
        assertTrue(!isInstallSessionActive(InstallStatus.UNKNOWN))
        assertTrue(!isInstallSessionActive(InstallStatus.FAILED))
        assertTrue(!isInstallSessionActive(InstallStatus.CANCELED))
    }
}
