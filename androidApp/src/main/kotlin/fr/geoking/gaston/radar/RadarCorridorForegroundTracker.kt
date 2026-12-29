package fr.geoking.gaston.radar

/**
 * Pure foreground gate for corridor loads: phone Activities **or** Android Auto session.
 *
 * Allowed when either source is started; blocked (and scheduled retries cancelled via the
 * store callback) only when both are in background. Returning either source to started after
 * both were background emits `true` so the store can apply its spaced resume.
 *
 * Phone uses a ref-count (clamped at 0) for overlapping Activities (e.g. rotation).
 * Car uses an idempotent boolean: session [onStart]/[onStop] (including when another car app
 * hides this session) — stopping loads while the map is not visible is intentional.
 */
class RadarCorridorForegroundTracker(
    private val onForegroundChanged: (Boolean) -> Unit = {},
) {
    private var phoneStartedCount: Int = 0
    private var carStarted: Boolean = false

    val isInForeground: Boolean
        get() = phoneStartedCount > 0 || carStarted

    @Synchronized
    fun onPhoneStarted(): Boolean {
        val was = isInForeground
        phoneStartedCount += 1
        return emitIfChanged(was)
    }

    @Synchronized
    fun onPhoneStopped(): Boolean {
        val was = isInForeground
        phoneStartedCount = (phoneStartedCount - 1).coerceAtLeast(0)
        return emitIfChanged(was)
    }

    @Synchronized
    fun onCarStarted(): Boolean {
        val was = isInForeground
        if (carStarted) return false
        carStarted = true
        return emitIfChanged(was)
    }

    @Synchronized
    fun onCarStopped(): Boolean {
        val was = isInForeground
        if (!carStarted) return false
        carStarted = false
        return emitIfChanged(was)
    }

    private fun emitIfChanged(was: Boolean): Boolean {
        val now = isInForeground
        if (was == now) return false
        onForegroundChanged(now)
        return true
    }
}

/**
 * Process-wide tracker wired from [fr.geoking.gaston.GastonApplication] (phone Activities)
 * and [fr.geoking.gaston.auto.CarAppSession] (car session start/stop).
 *
 * Until the first source event, [RadarCorridorStore] keeps its default foreground=true so a
 * car-only process (no phone Activity) can load corridors once the session starts — and even
 * briefly before [onCarStarted] if a request races the lifecycle.
 */
object RadarCorridorProcessForeground {
    private val tracker = RadarCorridorForegroundTracker { foreground ->
        RadarCorridorStore.setAppInForeground(foreground)
    }

    fun onPhoneStarted(): Boolean = tracker.onPhoneStarted()

    fun onPhoneStopped(): Boolean = tracker.onPhoneStopped()

    fun onCarStarted(): Boolean = tracker.onCarStarted()

    fun onCarStopped(): Boolean = tracker.onCarStopped()
}
