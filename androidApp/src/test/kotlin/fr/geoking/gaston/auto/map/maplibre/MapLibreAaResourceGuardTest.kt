package fr.geoking.gaston.auto.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLibreAaResourceGuardTest {

    @Test
    fun release_unregistersAndIsIdempotent() {
        val registered = mutableListOf<() -> Unit>()
        var cancelCount = 0
        val guard = MapLibreAaResourceGuard(
            register = { registered.add(it) },
            unregister = { registered.remove(it) },
            onCancel = { cancelCount++ },
        )
        var redraws = 0
        guard.start { redraws++ }
        assertTrue(guard.isRegistered)
        assertEquals(1, registered.size)
        registered.first().invoke()
        assertEquals(1, redraws)

        guard.release()
        assertTrue(guard.isReleased)
        assertFalse(guard.isRegistered)
        assertTrue(registered.isEmpty())
        assertEquals(1, cancelCount)

        guard.release()
        guard.release()
        assertEquals(1, cancelCount)
        assertTrue(registered.isEmpty())
    }

    @Test
    fun repeatedOpenClose_leavesNothingRegistered() {
        val registered = mutableListOf<() -> Unit>()
        repeat(5) {
            val guard = MapLibreAaResourceGuard(
                register = { registered.add(it) },
                unregister = { registered.remove(it) },
            )
            guard.start { }
            assertEquals(1, registered.size)
            guard.release()
            assertTrue(registered.isEmpty())
        }
        assertTrue(registered.isEmpty())
    }
}
