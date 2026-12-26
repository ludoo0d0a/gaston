package fr.geoking.gaston.radar

import fr.geoking.gaston.aac.GpsTraceFixtures
import fr.geoking.gaston.road.RadarTileDataStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RadarDebugSnapshotTest {

    @Test
    fun buildsAroundNextAndOutFromTrace() {
        val trace = GpsTraceFixtures.luxembourgBoulevardFoire()
        val zone = GpsTraceFixtures.zoneFromTrace(trace)
        val on = trace.samples.first { it.label == "on_approach" }
        val snap = RadarDebugSnapshotBuilder.build(
            vehLat = on.lat,
            vehLon = on.lon,
            vehSpeedKmH = on.speedKmH,
            vehBearing = on.bearingDeg,
            zones = listOf(zone),
            dataStatus = RadarTileDataStatus(
                datasetVersion = "fixture-v1",
                source = "room-cache",
                radarCount = 1,
            ),
            radarWarningEnabled = true,
        )
        assertTrue(snap.around.isNotEmpty())
        assertNotNull(snap.nextOnApproach)
        assertEquals(trace.radarId, snap.nextOnApproach!!.id)
        assertTrue(snap.notification.sound)
        assertEquals("fixture-v1", snap.dataStatus.datasetVersion)
        assertTrue(
            snap.corridorNote.contains("backend approach", ignoreCase = true) ||
                snap.corridorNote.contains("approaches"),
            snap.corridorNote,
        )
    }

    @Test
    fun corridorNote_explainsMissingBackendApproaches() {
        val note = RadarDebugSnapshotBuilder.corridorNote(
            zones = emptyList(),
            dataStatus = RadarTileDataStatus(source = "network", radarCount = 0, approachCount = 0),
        )
        assertTrue(note.contains("no backend approaches"), note)
    }
}
