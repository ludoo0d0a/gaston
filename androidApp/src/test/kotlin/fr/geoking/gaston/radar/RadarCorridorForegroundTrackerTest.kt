package fr.geoking.gaston.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarCorridorForegroundTrackerTest {

    private val changes = mutableListOf<Boolean>()
    private val tracker = RadarCorridorForegroundTracker { changes += it }

    @Test
    fun startsBackground_untilASourceStarts() {
        assertFalse(tracker.isInForeground)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun phoneOnly_startStop() {
        assertTrue(tracker.onPhoneStarted())
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(true), changes)

        assertFalse(tracker.onPhoneStarted()) // second activity — still foreground
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(true), changes)

        assertFalse(tracker.onPhoneStopped()) // one activity remains
        assertTrue(tracker.isInForeground)

        assertTrue(tracker.onPhoneStopped())
        assertFalse(tracker.isInForeground)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun carOnly_startStop_preservesCarOnlyProcess() {
        // Process started by car: no phone Activity ever existed.
        assertTrue(tracker.onCarStarted())
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(true), changes)

        assertTrue(tracker.onCarStopped())
        assertFalse(tracker.isInForeground)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun phoneLocksWhileCarConnected_staysForeground() {
        tracker.onPhoneStarted()
        tracker.onCarStarted()
        changes.clear()

        assertFalse(tracker.onPhoneStopped())
        assertTrue(tracker.isInForeground)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun carConnectsAfterPhoneLocked_becomesForeground() {
        tracker.onPhoneStarted()
        tracker.onPhoneStopped()
        assertFalse(tracker.isInForeground)
        changes.clear()

        assertTrue(tracker.onCarStarted())
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun carDisconnectsWhilePhoneVisible_staysForeground() {
        tracker.onPhoneStarted()
        tracker.onCarStarted()
        changes.clear()

        assertFalse(tracker.onCarStopped())
        assertTrue(tracker.isInForeground)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun carDisconnectsWhilePhoneLocked_goesBackground() {
        tracker.onPhoneStarted()
        tracker.onCarStarted()
        tracker.onPhoneStopped()
        assertTrue(tracker.isInForeground)
        changes.clear()

        assertTrue(tracker.onCarStopped())
        assertFalse(tracker.isInForeground)
        assertEquals(listOf(false), changes)
    }

    @Test
    fun sessionDestroyedAndRecreated_noLeak() {
        tracker.onCarStarted()
        tracker.onCarStopped() // onStop before destroy
        assertFalse(tracker.isInForeground)
        changes.clear()

        assertTrue(tracker.onCarStarted()) // new session / reconnection
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(true), changes)

        assertTrue(tracker.onCarStopped())
        assertFalse(tracker.isInForeground)
    }

    @Test
    fun phoneRotation_activityRestart_staysForeground() {
        tracker.onPhoneStarted()
        changes.clear()

        // Typical rotation: new Activity onStart before old onStop (or reverse).
        assertFalse(tracker.onPhoneStarted())
        assertFalse(tracker.onPhoneStopped())
        assertTrue(tracker.isInForeground)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun carHiddenBehindAnotherCarApp_onStopBlocks_onStartResumes() {
        tracker.onCarStarted()
        changes.clear()

        assertTrue(tracker.onCarStopped()) // session onStop — map not visible
        assertFalse(tracker.isInForeground)
        assertEquals(listOf(false), changes)

        assertTrue(tracker.onCarStarted()) // session onStart
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(false, true), changes)
    }

    @Test
    fun doubleStop_doesNotGoNegative() {
        tracker.onPhoneStarted()
        tracker.onPhoneStopped()
        assertFalse(tracker.isInForeground)
        changes.clear()

        assertFalse(tracker.onPhoneStopped())
        assertFalse(tracker.isInForeground)
        assertTrue(changes.isEmpty())

        assertTrue(tracker.onPhoneStarted())
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun doubleCarStartStop_idempotent() {
        assertTrue(tracker.onCarStarted())
        assertFalse(tracker.onCarStarted()) // duplicate onStart — no second bump
        assertTrue(tracker.isInForeground)
        changes.clear()

        assertTrue(tracker.onCarStopped())
        assertFalse(tracker.isInForeground)
        assertEquals(listOf(false), changes)

        assertFalse(tracker.onCarStopped()) // duplicate onStop — stays background, no leak
        assertFalse(tracker.isInForeground)
        assertEquals(listOf(false), changes)
    }

    @Test
    fun bothBackground_thenEitherResumes_emitsForeground() {
        tracker.onPhoneStarted()
        tracker.onCarStarted()
        tracker.onPhoneStopped()
        tracker.onCarStopped()
        assertFalse(tracker.isInForeground)
        changes.clear()

        assertTrue(tracker.onPhoneStarted())
        assertTrue(tracker.isInForeground)
        assertEquals(listOf(true), changes)
    }
}
