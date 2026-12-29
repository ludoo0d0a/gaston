package fr.geoking.gaston.auto.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MapLibreAaCameraFlushPolicyTest {

    @Test
    fun vehicleFix_alwaysRunsVehicleCamera() {
        assertEquals(
            MapLibreAaCameraFlushPolicy.Action.RunVehicleCamera,
            MapLibreAaCameraFlushPolicy.decide(
                MapLibreAaCameraFlushPolicy.Request.VehicleFix,
                vehicleCameraBusy = false,
            ),
        )
        assertEquals(
            MapLibreAaCameraFlushPolicy.Action.RunVehicleCamera,
            MapLibreAaCameraFlushPolicy.decide(
                MapLibreAaCameraFlushPolicy.Request.VehicleFix,
                vehicleCameraBusy = true,
            ),
        )
    }

    @Test
    fun visibleArea_duringEase_defersInsteadOfRestarting() {
        assertEquals(
            MapLibreAaCameraFlushPolicy.Action.DeferUntilVehicleEaseEnds,
            MapLibreAaCameraFlushPolicy.decide(
                MapLibreAaCameraFlushPolicy.Request.VisibleArea,
                vehicleCameraBusy = true,
            ),
        )
    }

    @Test
    fun visibleArea_whenIdle_appliesNow() {
        assertEquals(
            MapLibreAaCameraFlushPolicy.Action.ApplyNonVehicleNow,
            MapLibreAaCameraFlushPolicy.decide(
                MapLibreAaCameraFlushPolicy.Request.VisibleArea,
                vehicleCameraBusy = false,
            ),
        )
    }

    @Test
    fun orientationFieldsOnly_isNoop_soGpsPathDoesNotDoubleFlush() {
        assertEquals(
            MapLibreAaCameraFlushPolicy.Action.Noop,
            MapLibreAaCameraFlushPolicy.decide(
                MapLibreAaCameraFlushPolicy.Request.OrientationFieldsOnly,
                vehicleCameraBusy = true,
            ),
        )
    }

    @Test
    fun orientationToggle_appliesNowEvenIfEaseActive() {
        assertEquals(
            MapLibreAaCameraFlushPolicy.Action.ApplyNonVehicleNow,
            MapLibreAaCameraFlushPolicy.decide(
                MapLibreAaCameraFlushPolicy.Request.OrientationToggle,
                vehicleCameraBusy = true,
            ),
        )
    }

    @Test
    fun linearEaseFlag_isFalse() {
        // easeCamera(update, durationMs, false) → constant speed; true would accelerate/brake.
        assertFalse(MapLibreAaCameraFlushPolicy.LINEAR_EASING_INTERPOLATOR)
    }
}
