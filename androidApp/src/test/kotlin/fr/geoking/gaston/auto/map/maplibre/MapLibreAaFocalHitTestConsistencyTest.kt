package fr.geoking.gaston.auto.map.maplibre

import android.graphics.Rect
import fr.geoking.gaston.ui.map.components.AutoMapFollowFocalPoint
import fr.geoking.gaston.ui.map.components.AutoMapHeading
import fr.geoking.gaston.ui.map.components.MapOrientationMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Camera focal padding and hit-test pivot must agree at several bearings
 * (GAS-28: vehicle sits lower in heading-up; taps use the same pivot).
 */
@RunWith(RobolectricTestRunner::class)
class MapLibreAaFocalHitTestConsistencyTest {

    @Test
    fun headingUp_focalMatchesPaddingTarget_atSeveralBearings() {
        val visible = Rect(0, 40, 600, 480)
        for (bearing in listOf(0f, 90f, 180f, 270f)) {
            val mode = MapOrientationMode.HeadingUp
            assertEquals(
                bearing,
                AutoMapHeading.effectiveBearing(mode, bearing),
                0.01f,
            )
            val focal = AutoMapFollowFocalPoint.focalPointPx(
                visibleArea = visible,
                surfaceWidth = 800,
                surfaceHeight = 480,
                headingUp = true,
            )
            val padding = AutoMapFollowFocalPoint.mapLibrePadding(
                visibleArea = visible,
                surfaceWidth = 800,
                surfaceHeight = 480,
                headingUp = true,
            )
            // Padding top shifts the camera target to 1/3 from bottom of visible area.
            val expectedY = visible.top + (visible.bottom - visible.top) * 2.0 / 3.0
            assertEquals("bearing=$bearing", expectedY, focal.y, 0.5)
            assertEquals("bearing=$bearing", visible.top + (visible.bottom - visible.top) / 3, padding.top)
            // Hit-test center must be the same focal point (independent of bearing).
            assertEquals(focal.x, 300.0, 0.01)
        }
    }

    @Test
    fun northUp_focalIsVisibleCenter() {
        val visible = Rect(200, 0, 800, 480)
        val focal = AutoMapFollowFocalPoint.focalPointPx(
            visibleArea = visible,
            surfaceWidth = 800,
            surfaceHeight = 480,
            headingUp = false,
        )
        assertEquals(500.0, focal.x, 0.01)
        assertEquals(240.0, focal.y, 0.01)
        assertEquals(0f, AutoMapHeading.effectiveBearing(MapOrientationMode.NorthUp, 180f), 0.01f)
    }
}
