package fr.geoking.gaston.radar

import fr.geoking.gaston.aac.ZoneMatchRejectReason
import fr.geoking.gaston.road.RadarTileDataStatus
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadarDebugReportFormatterTest {

    private val secretKey = "sk_live_SHOULD_NEVER_APPEAR_in_clipboard_9f3a2b1c"

    private fun sampleReport(
        workerApiKeyStatus: WorkerApiKeyStatus = WorkerApiKeyStatus.Set,
        extraErrorWithSecret: String? = null,
    ): RadarDebugReport {
        val status = RadarTileDataStatus(
            datasetVersion = "v42",
            source = "network",
            cacheAgeMs = 12_000L,
            lastFetchAtMs = 1_700_000_000_000L,
            cellsFromNetwork = 3,
            cellsFromCache = 1,
            cellsNotModified = 2,
            radarCount = 5,
            approachCount = 4,
            offline = false,
            lastError = extraErrorWithSecret,
        )
        val snapshot = RadarDebugSnapshot(
            around = listOf(
                RadarDebugRadarRow(
                    id = "radar-1",
                    distanceMeters = 320.4,
                    bearingDeg = 45.0,
                    category = "SpeedControlArea",
                    vmaKmH = 90,
                    directionLabel = "bidirectional",
                    inZone = true,
                    reason = "in zone",
                ),
                RadarDebugRadarRow(
                    id = "radar-2",
                    distanceMeters = 1200.0,
                    bearingDeg = null,
                    category = null,
                    vmaKmH = null,
                    directionLabel = "unknown",
                    inZone = false,
                    reason = "outside radius",
                ),
            ),
            nextOnApproach = RadarDebugNextRadar(
                id = "radar-1",
                distanceAlongRoadMeters = 320.4,
                etaSeconds = 12.6,
                vmaKmH = 90,
                currentSpeedKmH = 88.2,
                corridorTier = "near",
            ),
            nearestOutOfZone = RadarDebugNearestOut(
                id = "radar-2",
                reason = ZoneMatchRejectReason.OutsideGeometry,
                detail = "outside radius",
                offRoadMeters = 40.0,
                headingDeltaDeg = 12.0,
            ),
            tiers = RadarDebugTierInfo(
                zoneRadiusMeters = 500.0,
                nearMeters = 200.0,
                kmRemindersMeters = listOf(1000.0, 2000.0),
                currentTier = "near",
            ),
            notification = RadarDebugNotificationHint(
                sound = true,
                voice = true,
                visual = true,
                androidAutoHun = false,
                summary = "sound + voice + visual",
            ),
            dataStatus = status,
            corridorNote = "1 radar(s) use backend approach corridors (tile approaches=4)",
        )
        return RadarDebugReport(
            appVersionName = "1.2.3",
            appVersionCode = 456,
            queryLabel = "49.11900, 6.17500 · zoom 12.0 · rayon 25 km · source map",
            gpsLabel = "49.11900, 6.17500 @ 88 km/h",
            workerApiKeyStatus = workerApiKeyStatus,
            radarSourceError = "Lufop: timeout",
            corridorUnavailableReason = null,
            snapshot = snapshot,
        )
    }

    @Test
    fun formatsCompactMultiLineDump() {
        val text = RadarDebugReportFormatter.format(sampleReport())
        assertTrue(text.startsWith("Debug radar\n"))
        assertContains(text, "app: 1.2.3 (456)")
        assertContains(text, "## Map / query position")
        assertContains(text, "49.11900, 6.17500 · zoom 12.0 · rayon 25 km · source map")
        assertContains(text, "GPS: 49.11900, 6.17500 @ 88 km/h")
        assertContains(text, "Worker API key: set")
        assertContains(text, "version: v42")
        assertContains(text, "source: network")
        assertContains(text, "cells net/cache/304: 3/1/2 · radars 5 · approaches 4")
        assertContains(text, "Source radar: Lufop: timeout")
        assertContains(text, "radar-1: 320 m · ETA 13 s · VMA 90 · 88 km/h · near")
        assertContains(text, "radar-2: outside radius · off-road 40 m · Δh 12°")
        assertContains(text, "radius 500 m · near 200 m · km [1000, 2000] · now near")
        assertContains(text, "sound + voice + visual")
        assertContains(text, "radar-1 IN")
        assertContains(text, "radar-2 OUT")
        assertTrue(text.endsWith("\n"))
    }

    @Test
    fun missingApiKeyShowsStatusOnly() {
        val text = RadarDebugReportFormatter.format(
            sampleReport(workerApiKeyStatus = WorkerApiKeyStatus.Missing),
        )
        assertContains(text, "Worker API key: MISSING (tiles/corridors disabled)")
        assertFalse(text.contains(secretKey))
    }

    @Test
    fun neverIncludesApiKeySecretValue() {
        // Even if an error string somehow echoed a key, the formatter must not accept a key field.
        // The report model only carries WorkerApiKeyStatus — verify dump never embeds our secret.
        val report = sampleReport(workerApiKeyStatus = WorkerApiKeyStatus.Set).copy(
            radarSourceError = "Unauthorized",
            corridorUnavailableReason = "API Worker refusée (401/403)",
            snapshot = sampleReport().snapshot!!.copy(
                dataStatus = sampleReport().snapshot!!.dataStatus.copy(
                    lastError = "http 401",
                ),
            ),
        )
        val text = RadarDebugReportFormatter.format(report)
        assertFalse(text.contains(secretKey), text)
        assertFalse(text.contains("sk_live_"), text)
        assertFalse(text.contains("Authorization:", ignoreCase = true), text)
        assertFalse(text.contains("Bearer "), text)
        // Status word only
        assertContains(text, "Worker API key: set")
        assertEquals(1, Regex("Worker API key:").findAll(text).count())
    }

    @Test
    fun emptySnapshotStillFormatsHeaderAndPlaceholders() {
        val text = RadarDebugReportFormatter.format(
            RadarDebugReport(
                appVersionName = "0.0.1",
                appVersionCode = 1,
                queryLabel = "—",
                gpsLabel = null,
                workerApiKeyStatus = WorkerApiKeyStatus.Missing,
                radarSourceError = null,
                corridorUnavailableReason = "API Worker non configurée",
                snapshot = null,
            ),
        )
        assertContains(text, "app: 0.0.1 (1)")
        assertContains(text, "Worker API key: MISSING (tiles/corridors disabled)")
        assertContains(text, "API Worker non configurée")
        assertContains(text, "## Next radar on approach\n—")
        assertContains(text, "## Radars around\n—")
        assertFalse(text.contains(secretKey))
    }
}
