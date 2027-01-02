package fr.geoking.gaston.radar

import android.location.Location
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.aac.DangerZoneAlertCopy
import fr.geoking.gaston.aac.DangerZoneFactory
import fr.geoking.gaston.aac.DangerZoneTriangle
import fr.geoking.gaston.aac.RoadNetworkClass
import fr.geoking.gaston.shared.logging.DebugLogStore
import fr.geoking.gaston.shared.logging.RadarDetectionLog
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DangerZoneAlertManagerTest {

    private class MockAudioNotifier : RadarAudioNotifier {
        var okBeepsCount = 0
        var overSpeedCount = 0
        var spokenPhrases = mutableListOf<String>()
        var lastSpokenSpeedLimit: Int? = null

        override fun playOkSpeedBeeps(distanceMeters: Double?) {
            okBeepsCount++
        }

        override fun playOverSpeedBeepsAndSpeak(
            speedLimitKmH: Int?,
            distanceMeters: Double?,
            isDevMode: Boolean,
        ) {
            overSpeedCount++
            lastSpokenSpeedLimit = speedLimitKmH
            // Mirrors AndroidRadarAudioNotifier: no "[Gaston]" prefix (GAS-38).
            spokenPhrases.add(DangerZoneAlertCopy.frZoneEntry(speedLimitKmH, distanceMeters))
        }

        override fun speakDangerZone(
            speedLimitKmH: Int?,
            distanceMeters: Double?,
            isDevMode: Boolean,
        ) {
            lastSpokenSpeedLimit = speedLimitKmH
            speakPhrase(DangerZoneAlertCopy.frZoneEntry(speedLimitKmH, distanceMeters))
        }

        override fun speakPhrase(phrase: String) {
            spokenPhrases.add(phrase)
        }

        override fun shutdown() {}
    }

    private lateinit var settingsManager: SettingsManager
    private lateinit var audioNotifier: MockAudioNotifier
    private lateinit var alertManager: DangerZoneAlertManager

    @Before
    fun setUp() {
        DebugLogStore.clearAll()
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
        val context = RuntimeEnvironment.getApplication()
        settingsManager = SettingsManager(context)
        settingsManager.setRadarWarningEnabled(true)
        audioNotifier = MockAudioNotifier()
        alertManager = DangerZoneAlertManager(settingsManager, audioNotifier)
    }

    @After
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    private class MockNotificationHelper(context: android.content.Context) : fr.geoking.gaston.feature.notification.NotificationHelper(context) {
        var entryNotificationCount = 0
        var kmReminderCount = 0
        var nearNotificationCount = 0
        var lastEntrySpeedLimit: Int? = null
        var lastNearSpeedLimit: Int? = null
        var lastKmDistanceMeters: Double? = null
        var lastEntryLat: Double? = null
        var lastEntryLon: Double? = null
        var lastNearLat: Double? = null
        var lastNearLon: Double? = null
        var lastEntryIsDevMode: Boolean? = null
        var lastNearIsDevMode: Boolean? = null

        override fun showDangerZoneNotification(
            speedLimitKmH: Int?,
            latitude: Double?,
            longitude: Double?,
            isDevMode: Boolean,
        ) {
            entryNotificationCount++
            lastEntrySpeedLimit = speedLimitKmH
            lastEntryLat = latitude
            lastEntryLon = longitude
            lastEntryIsDevMode = isDevMode
        }

        override fun showDangerZoneKmReminderNotification(
            speedLimitKmH: Int?,
            distanceMeters: Double,
            latitude: Double?,
            longitude: Double?,
            isDevMode: Boolean,
        ) {
            kmReminderCount++
            lastKmDistanceMeters = distanceMeters
            lastEntrySpeedLimit = speedLimitKmH
            lastEntryIsDevMode = isDevMode
        }

        override fun showNearRadarNotification(
            speedLimitKmH: Int?,
            latitude: Double?,
            longitude: Double?,
            isDevMode: Boolean,
        ) {
            nearNotificationCount++
            lastNearSpeedLimit = speedLimitKmH
            lastNearLat = latitude
            lastNearLon = longitude
            lastNearIsDevMode = isDevMode
        }
    }

    @Test
    fun triggersNotificationOnZoneEntry() {
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)

        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z2",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 80,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        // ~250 m north of center: inside urban zone (300 m) but outside near-radar (200 m)
        val loc = Location("test").apply {
            latitude = 48.8566 + 0.00225
            longitude = 2.3522
            bearing = 180f // toward tip
            speed = 10f // ~36 km/h
            time = System.currentTimeMillis()
        }
        manager.evaluateAndAlert(loc, listOf(zone))

        kotlin.test.assertEquals(1, mockNotification.entryNotificationCount)
        kotlin.test.assertEquals(80, mockNotification.lastEntrySpeedLimit)
        kotlin.test.assertEquals(48.8566, mockNotification.lastEntryLat)
        kotlin.test.assertEquals(2.3522, mockNotification.lastEntryLon)
        kotlin.test.assertEquals(0, mockNotification.nearNotificationCount)
        kotlin.test.assertEquals(0, mockNotification.kmReminderCount)
    }

    @Test
    fun spokenAlertDoesNotDuplicateGastonWhenDeveloperModeIsOn() {
        settingsManager.saveSettings(settingsManager.settings.value.copy(devModeOverride = true))
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)

        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-dev",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 110,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        val loc = Location("test").apply {
            latitude = 48.8566 + 0.0018
            longitude = 2.3522
            bearing = 180f
            speed = 10f
            time = System.currentTimeMillis()
        }
        manager.evaluateAndAlert(loc, listOf(zone))

        assertTrue(audioNotifier.spokenPhrases.isNotEmpty())
        val spoken = audioNotifier.spokenPhrases.first()
        assertFalse(spoken.startsWith("[Gaston] "), "dev mode must not prepend [Gaston]: $spoken")
        assertEquals(1, Regex("""(?i)\bGaston\b""").findAll(spoken).count(), "spoken=$spoken")
        assertTrue(spoken.startsWith("Gaston,"))
        assertEquals(true, mockNotification.lastEntryIsDevMode)
    }

    @Test
    fun spokenAlertDoesNotDuplicateGastonWhenDeveloperModeIsOff() {
        settingsManager.saveSettings(settingsManager.settings.value.copy(devModeOverride = false))
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)

        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-nodev",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 110,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        val loc = Location("test").apply {
            latitude = 48.8566 + 0.0018
            longitude = 2.3522
            bearing = 180f
            speed = 10f
            time = System.currentTimeMillis()
        }
        manager.evaluateAndAlert(loc, listOf(zone))

        assertTrue(audioNotifier.spokenPhrases.isNotEmpty())
        val spoken = audioNotifier.spokenPhrases.first()
        assertFalse(spoken.startsWith("[Gaston] "), "spoken=$spoken")
        assertEquals(1, Regex("""(?i)\bGaston\b""").findAll(spoken).count(), "spoken=$spoken")
        assertEquals(false, mockNotification.lastEntryIsDevMode)
    }

    @Test
    fun doesNotAlertWhenInsideZoneButWrongDirectionOrStopped() {
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-wrong",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 90,
            source = "test",
            roadClassOverride = RoadNetworkClass.ExtraUrban,
        )
        // ~1 km north, inside 2 km circle, heading away (north) → no alert
        val wrongWay = Location("test").apply {
            latitude = 48.8566 + 0.009
            longitude = 2.3522
            bearing = 0f
            speed = 22f
            time = System.currentTimeMillis()
        }
        manager.evaluateAndAlert(wrongWay, listOf(zone))
        assertTrue(manager.getAlertedZoneIds().isEmpty())
        kotlin.test.assertEquals(0, mockNotification.entryNotificationCount)

        // Same spot, stopped with a heading → no alert
        val stopped = Location("test").apply {
            latitude = 48.8566 + 0.009
            longitude = 2.3522
            bearing = 180f
            speed = 0f
            time = System.currentTimeMillis() + 1_000
        }
        manager.evaluateAndAlert(stopped, listOf(zone))
        assertTrue(manager.getAlertedZoneIds().isEmpty())
        kotlin.test.assertEquals(0, mockNotification.entryNotificationCount)
    }

    @Test
    fun processWidePathPostsHunAndAudioOnZoneEntry() {
        // Coordinator wiring: notificationHelper set → HUN + beep + TTS + HUD (like border HUN).
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-phone",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 50,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        // Inside urban zone (~250 m) but outside near-radar (200 m) → entry HUN + audio.
        val loc = Location("test").apply {
            latitude = 48.8566 + 0.00225
            longitude = 2.3522
            bearing = 180f
            speed = 10f // ~36 km/h — under VMA 50
            time = System.currentTimeMillis()
        }
        manager.evaluateAndAlert(loc, listOf(zone))
        assertTrue(manager.hudState.value.active)
        kotlin.test.assertEquals(50, manager.hudState.value.speedLimitKmH)
        assertTrue(audioNotifier.spokenPhrases.isNotEmpty())
        kotlin.test.assertEquals(1, audioNotifier.okBeepsCount)
        kotlin.test.assertEquals(1, mockNotification.entryNotificationCount)
        kotlin.test.assertEquals(50, mockNotification.lastEntrySpeedLimit)
    }

    @Test
    fun triggerTestAlertPlaysAudioShowsHudAndHun() {
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)
        manager.triggerTestAlert(100)
        assertTrue(manager.hudState.value.active)
        kotlin.test.assertEquals(100, manager.hudState.value.speedLimitKmH)
        kotlin.test.assertEquals(1, audioNotifier.okBeepsCount)
        assertTrue(audioNotifier.spokenPhrases.isNotEmpty())
        kotlin.test.assertEquals(1, mockNotification.entryNotificationCount)
        kotlin.test.assertEquals(100, mockNotification.lastEntrySpeedLimit)
    }

    @Test
    fun triggersNearRadarNotificationWithin200m() {
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)

        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z3",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 100,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        // Slightly south of tip, moving north toward it (~50 m).
        val loc = Location("test").apply {
            latitude = 48.8566 - 0.00045
            longitude = 2.3522
            bearing = 0f
            speed = 10f
            time = System.currentTimeMillis()
        }
        manager.evaluateAndAlert(loc, listOf(zone))

        kotlin.test.assertEquals(1, mockNotification.entryNotificationCount)
        kotlin.test.assertEquals(1, mockNotification.nearNotificationCount)
        kotlin.test.assertEquals(100, mockNotification.lastNearSpeedLimit)
        kotlin.test.assertEquals(48.8566, mockNotification.lastNearLat)
        kotlin.test.assertEquals(2.3522, mockNotification.lastNearLon)
        assertTrue(manager.getNearAlertedZoneIds().contains("z3"))
        // Entry + near each get beep + TTS on the same tick when already at the pin.
        kotlin.test.assertEquals(2, audioNotifier.okBeepsCount)
        kotlin.test.assertEquals(2, audioNotifier.spokenPhrases.size)

        // Dedup: second tick must not re-fire HUN or audio
        manager.evaluateAndAlert(loc, listOf(zone))
        kotlin.test.assertEquals(1, mockNotification.entryNotificationCount)
        kotlin.test.assertEquals(1, mockNotification.nearNotificationCount)
        kotlin.test.assertEquals(2, audioNotifier.okBeepsCount)
        kotlin.test.assertEquals(2, audioNotifier.spokenPhrases.size)
    }

    @Test
    fun firesKmReminderThenNearOnExtraUrbanApproach() {
        val context = RuntimeEnvironment.getApplication()
        val mockNotification = MockNotificationHelper(context)
        val manager = DangerZoneAlertManager(settingsManager, audioNotifier, mockNotification)
        val tipLat = 48.8566
        val tipLon = 2.3522
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-km",
            latitude = tipLat,
            longitude = tipLon,
            speedLimitKmH = 90,
            source = "test",
            roadClassOverride = RoadNetworkClass.ExtraUrban,
        )

        // ~1.5 km south — entry only (no km milestone yet; 1 km not crossed)
        val far = DangerZoneTriangle.offsetMeters(tipLat, tipLon, 180.0, 1_500.0)
        val locFar = Location("test").apply {
            latitude = far.first
            longitude = far.second
            bearing = 0f
            speed = 22f
            time = System.currentTimeMillis()
        }
        manager.evaluateAndAlert(locFar, listOf(zone))
        assertEquals(1, mockNotification.entryNotificationCount)
        assertEquals(0, mockNotification.kmReminderCount)
        assertEquals(0, mockNotification.nearNotificationCount)

        // ~0.8 km — crosses 1 km reminder
        val mid = DangerZoneTriangle.offsetMeters(tipLat, tipLon, 180.0, 800.0)
        val locMid = Location("test").apply {
            latitude = mid.first
            longitude = mid.second
            bearing = 0f
            speed = 22f
            time = System.currentTimeMillis() + 1_000
        }
        manager.evaluateAndAlert(locMid, listOf(zone))
        assertEquals(1, mockNotification.kmReminderCount)
        assertEquals(1_000.0, mockNotification.lastKmDistanceMeters)
        assertEquals(0, mockNotification.nearNotificationCount)
        assertTrue(manager.getFiredKmRadii("z-km").contains(1_000.0))

        // ~150 m — final near alert
        val near = DangerZoneTriangle.offsetMeters(tipLat, tipLon, 180.0, 150.0)
        val locNear = Location("test").apply {
            latitude = near.first
            longitude = near.second
            bearing = 0f
            speed = 22f
            time = System.currentTimeMillis() + 2_000
        }
        manager.evaluateAndAlert(locNear, listOf(zone))
        assertEquals(1, mockNotification.nearNotificationCount)
        assertEquals(1, mockNotification.kmReminderCount) // no re-fire
    }

    @Test
    fun nearRadarPlaysAudioAfterEntryAlreadyAlerted() {
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z4",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 50,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        // Inside urban zone (~250 m) but outside near-radar (200 m)
        val far = Location("test").apply {
            latitude = 48.8566 + 0.00225
            longitude = 2.3522
            bearing = 180f
            speed = 10f // ~36 km/h — under VMA 50
            time = System.currentTimeMillis()
        }
        alertManager.evaluateAndAlert(far, listOf(zone))
        kotlin.test.assertEquals(1, audioNotifier.okBeepsCount)
        kotlin.test.assertEquals(1, audioNotifier.spokenPhrases.size)
        assertTrue(alertManager.getAlertedZoneIds().contains("z4"))
        assertFalse(alertManager.getNearAlertedZoneIds().contains("z4"))

        // Move closer (~50 m), still moving toward the tip.
        val near = Location("test").apply {
            latitude = 48.8566 + 0.00045
            longitude = 2.3522
            bearing = 180f
            speed = 10f
            time = System.currentTimeMillis() + 1_000
        }
        alertManager.evaluateAndAlert(near, listOf(zone))
        assertTrue(alertManager.getNearAlertedZoneIds().contains("z4"))
        kotlin.test.assertEquals(2, audioNotifier.okBeepsCount)
        kotlin.test.assertEquals(2, audioNotifier.spokenPhrases.size)
    }

    @Test
    fun alertsOnZoneEntryWithVma() {
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z1",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 50,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        val loc = Location("test").apply {
            latitude = 48.8566 - 0.00045
            longitude = 2.3522
            bearing = 0f
            speed = 10f
            time = System.currentTimeMillis()
        }
        alertManager.evaluateAndAlert(loc, listOf(zone))
        assertTrue(alertManager.getAlertedZoneIds().contains("z1"))
        assertTrue(audioNotifier.spokenPhrases.isNotEmpty())
        assertTrue(alertManager.hudState.value.active)
    }

    @Test
    fun frAlertCopyContainsFormattedDistanceWhenProvided() {
        val entryWithDist = DangerZoneAlertCopy.frZoneEntry(130, 2000.0)
        assertEquals("Gaston, radar 130km/h dans 2km", entryWithDist)

        val entry500m = DangerZoneAlertCopy.frZoneEntry(80, 500.0)
        assertEquals("Gaston, radar 80km/h dans 500m", entry500m)

        val entryNoSpeed = DangerZoneAlertCopy.frZoneEntry(null, 200.0)
        assertEquals("Gaston, radar dans 200m", entryNoSpeed)

        val entry1_5km = DangerZoneAlertCopy.frZoneEntry(110, 1500.0)
        assertEquals("Gaston, radar 110km/h dans 1,5km", entry1_5km)
    }

    @Test
    fun logsDetectionConditionsWhenDebugBarEnabled() {
        settingsManager.saveSettings(
            settingsManager.settings.value.copy(debugBarEnabled = true),
        )
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-log",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 50,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        val loc = Location("test").apply {
            latitude = 48.8566 + 0.0018
            longitude = 2.3522
            bearing = 180f
            speed = 10f
            time = System.currentTimeMillis()
        }
        alertManager.evaluateAndAlert(loc, listOf(zone))

        val radarLogs = DebugLogStore.logs.value.filter { it.host == RadarDetectionLog.HOST }
        assertTrue(radarLogs.isNotEmpty())
        val entry = radarLogs.first { it.method == "ENTRY" }
        assertEquals("ENTRY", entry.method)
        assertTrue(entry.url.contains("vma=50"))
        assertTrue(entry.url.contains("radius=300m"))
        assertTrue(entry.url.contains("road=Urban"))
        assertTrue(entry.url.contains("dist="))
    }

    @Test
    fun doesNotLogDetectionWhenDebugDisabled() {
        settingsManager.saveSettings(
            settingsManager.settings.value.copy(
                debugBarEnabled = false,
                debugLoggingEnabled = false,
            ),
        )
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-silent",
            latitude = 48.8566,
            longitude = 2.3522,
            speedLimitKmH = 50,
            source = "test",
            roadClassOverride = RoadNetworkClass.Urban,
        )
        val loc = Location("test").apply {
            latitude = 48.8566 - 0.00045
            longitude = 2.3522
            bearing = 0f
            speed = 10f
            time = System.currentTimeMillis()
        }
        alertManager.evaluateAndAlert(loc, listOf(zone))
        assertTrue(DebugLogStore.logs.value.none { it.host == RadarDetectionLog.HOST })
    }

    @Test
    fun sectorZoneAlertsOnApproachAndExitsImmediatelyOutside() {
        val tipLat = 48.8566
        val tipLon = 2.3522
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z-sector",
            latitude = tipLat,
            longitude = tipLon,
            speedLimitKmH = 90,
            source = "test",
        ).copy(monitoredBearingDegrees = 0.0)

        val onApproach = DangerZoneTriangle.offsetMeters(tipLat, tipLon, 180.0, 500.0)
        val inside = Location("test").apply {
            latitude = onApproach.first
            longitude = onApproach.second
            bearing = 0f
            speed = 22f // ~80 km/h
            time = System.currentTimeMillis()
        }
        alertManager.evaluateAndAlert(inside, listOf(zone))
        assertTrue(alertManager.getAlertedZoneIds().contains("z-sector"))
        assertTrue(alertManager.hudState.value.active)

        // Behind radar (north): outside sector → immediate exit (no circle hysteresis)
        val behind = DangerZoneTriangle.offsetMeters(tipLat, tipLon, 0.0, 200.0)
        val outside = Location("test").apply {
            latitude = behind.first
            longitude = behind.second
            bearing = 0f
            speed = 22f
            time = System.currentTimeMillis() + 1_000
        }
        alertManager.evaluateAndAlert(outside, listOf(zone))
        assertFalse(alertManager.getAlertedZoneIds().contains("z-sector"))
        assertFalse(alertManager.hudState.value.active)
    }
}
