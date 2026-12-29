package fr.geoking.gaston.auto.map.maplibre

/**
 * Decides whether a VirtualDisplay MapLibre host must recreate, resize, rebind, pause,
 * or reuse its Presentation / MapView when the Android Auto surface changes.
 *
 * Official draw-maps guidance: tear down an existing VirtualDisplay before creating another
 * when a full recreate is required; prefer [VirtualDisplay.setSurface] / [VirtualDisplay.resize]
 * when the platform allows keeping the map alive across surface loss.
 */
object MapLibreAaAttachPolicy {

    enum class Action {
        /** Same surface and size — keep VirtualDisplay / MapView alive. */
        Reuse,
        /** Same surface, different size/dpi — [android.hardware.display.VirtualDisplay.resize]. */
        Resize,
        /**
         * Live map exists but the Surface instance changed — try
         * [android.hardware.display.VirtualDisplay.setSurface] (+ resize) without destroying MapView.
         * If the platform rejects it, callers fall back to [Recreate].
         */
        RebindSurface,
        /**
         * Surface was destroyed while the host should stay warm — clear VD surface, pause MapView,
         * keep Presentation / MapLibreMap for the next [RebindSurface].
         */
        PauseKeepAlive,
        /** No live map, invalid surface, or rebind failed — full teardown + create. */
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
        surfacePaused: Boolean = false,
    ): Action {
        if (!newSurfaceValid || newSurfaceIdentity == null) {
            return if (hasLiveMap) Action.PauseKeepAlive else Action.Recreate
        }
        if (!hasLiveMap) {
            return Action.Recreate
        }
        if (surfacePaused || previousSurfaceIdentity == null) {
            return Action.RebindSurface
        }
        if (previousSurfaceIdentity != newSurfaceIdentity) {
            return Action.RebindSurface
        }
        if (previousWidth != newWidth || previousHeight != newHeight || previousDpi != newDpi) {
            return Action.Resize
        }
        return Action.Reuse
    }

    /** SurfaceCallback.onSurfaceDestroyed while the AA map screen is still alive. */
    fun decideSurfaceDestroyed(hasLiveMap: Boolean): Action =
        if (hasLiveMap) Action.PauseKeepAlive else Action.Recreate
}
