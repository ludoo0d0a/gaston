package fr.geoking.gaston.auto.map.maplibre

/**
 * Idempotent registration for host resources that must not leak across open/close cycles
 * (RadarCorridorStore redraw listener + coroutine scope cancel).
 */
class MapLibreAaResourceGuard(
    private val register: (() -> Unit) -> Unit,
    private val unregister: (() -> Unit) -> Unit,
    private val onCancel: () -> Unit = {},
) {
    private val listener: () -> Unit = { redrawHandler() }
    private var redrawHandler: () -> Unit = {}
    private var registered: Boolean = false
    private var released: Boolean = false

    val isRegistered: Boolean get() = registered
    val isReleased: Boolean get() = released

    fun start(onRedraw: () -> Unit) {
        if (released) return
        redrawHandler = onRedraw
        if (!registered) {
            register(listener)
            registered = true
        }
    }

    /** Safe to call repeatedly; unregisters once and cancels the scope once. */
    fun release() {
        if (released) return
        released = true
        if (registered) {
            unregister(listener)
            registered = false
        }
        onCancel()
    }
}
