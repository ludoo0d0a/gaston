package fr.geoking.gaston.auto.map.maplibre

/**
 * Separates real GPS vehicle camera updates from incidental AA surface updates
 * (visible area, orientation mode) so the latter cannot cancel or distort a
 * constant-speed ease between fixes.
 */
object MapLibreAaCameraFlushPolicy {

    /** MapLibre [org.maplibre.android.maps.MapLibreMap.easeCamera] 3rd arg: false = linear. */
    const val LINEAR_EASING_INTERPOLATOR = false

    enum class Request {
        /** A GPS fix (or style-first pose) — start/replace the vehicle ease. */
        VehicleFix,
        /** Visible-area padding only — must not restart vehicle motion. */
        VisibleArea,
        /** Orientation mode toggle (NorthUp ↔ HeadingUp) — may interrupt. */
        OrientationToggle,
        /** Bearing/mode fields already applied with a vehicle fix — no camera work. */
        OrientationFieldsOnly,
    }

    enum class Action {
        /** Call scheduler [onFix] / style path and ease (or move) the camera. */
        RunVehicleCamera,
        /** Apply padding/bearing with moveCamera now (no vehicle ease in flight). */
        ApplyNonVehicleNow,
        /** Stash padding; apply when the current vehicle ease finishes (or next fix). */
        DeferUntilVehicleEaseEnds,
        /** No camera API call. */
        Noop,
    }

    /**
     * @param vehicleCameraBusy true when a vehicle ease is in flight **or** a vehicle
     *   flush is already posted on the UI queue (so a same-frame visible-area update
     *   cannot sneak in with moveCamera and cancel the upcoming linear ease).
     */
    fun decide(request: Request, vehicleCameraBusy: Boolean): Action = when (request) {
        Request.VehicleFix -> Action.RunVehicleCamera
        Request.OrientationFieldsOnly -> Action.Noop
        Request.OrientationToggle -> Action.ApplyNonVehicleNow
        Request.VisibleArea -> if (vehicleCameraBusy) {
            Action.DeferUntilVehicleEaseEnds
        } else {
            Action.ApplyNonVehicleNow
        }
    }
}
