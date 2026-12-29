package fr.geoking.gaston.auto.map.maplibre

/**
 * Decides whether a VirtualDisplay MapLibre host must recreate, resize, or reuse its
 * Presentation / MapView when the Android Auto surface changes.
 *
 * Official draw-maps guidance: tear down an existing VirtualDisplay before creating another;
 * avoid needless rebuilds when only the size changes on the same Surface.
 */
object MapLibreAaAttachPolicy {

    enum class Action {
        /** Same surface and size — keep VirtualDisplay / MapView alive. */
        Reuse,
        /** Same surface, different size/dpi — [android.hardware.display.VirtualDisplay.resize]. */
        Resize,
        /** New or invalid surface, or no live map — full teardown + create. */
        Recreate,
    }

    fun decide(
        hasLiveMap: Boolean,
        previousSurfaceIdentity: Int?,
        previousWidth: Int,
        previousHeight: Int,
        previousDpi: Int,
        newSurfaceIdentity: Int?,
        newWidth: Int,
        newHeight: Int,
        newDpi: Int,
        newSurfaceValid: Boolean,
    ): Action {
        if (!hasLiveMap || previousSurfaceIdentity == null || newSurfaceIdentity == null || !newSurfaceValid) {
            return Action.Recreate
        }
        if (previousSurfaceIdentity != newSurfaceIdentity) {
            return Action.Recreate
        }
        if (previousWidth != newWidth || previousHeight != newHeight || previousDpi != newDpi) {
            return Action.Resize
        }
        return Action.Reuse
    }
}
