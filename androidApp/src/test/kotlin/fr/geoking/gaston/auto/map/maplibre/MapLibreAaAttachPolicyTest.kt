package fr.geoking.gaston.auto.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Test

class MapLibreAaAttachPolicyTest {

    @Test
    fun recreate_whenNoLiveMap() {
        assertEquals(
            MapLibreAaAttachPolicy.Action.Recreate,
            MapLibreAaAttachPolicy.decide(
                hasLiveMap = false,
                previousSurfaceIdentity = 1,
                previousWidth = 800,
                previousHeight = 480,
                previousDpi = 160,
                newSurfaceIdentity = 1,
                newWidth = 800,
                newHeight = 480,
                newDpi = 160,
                newSurfaceValid = true,
            ),
        )
    }

    @Test
    fun recreate_whenSurfaceIdentityChanges() {
        assertEquals(
            MapLibreAaAttachPolicy.Action.Recreate,
            MapLibreAaAttachPolicy.decide(
                hasLiveMap = true,
                previousSurfaceIdentity = 1,
                previousWidth = 800,
                previousHeight = 480,
                previousDpi = 160,
                newSurfaceIdentity = 2,
                newWidth = 800,
                newHeight = 480,
                newDpi = 160,
                newSurfaceValid = true,
            ),
        )
    }

    @Test
    fun resize_whenSameSurfaceDifferentSize() {
        assertEquals(
            MapLibreAaAttachPolicy.Action.Resize,
            MapLibreAaAttachPolicy.decide(
                hasLiveMap = true,
                previousSurfaceIdentity = 9,
                previousWidth = 800,
                previousHeight = 480,
                previousDpi = 160,
                newSurfaceIdentity = 9,
                newWidth = 1024,
                newHeight = 600,
                newDpi = 160,
                newSurfaceValid = true,
            ),
        )
    }

    @Test
    fun reuse_whenSameSurfaceSameSize() {
        assertEquals(
            MapLibreAaAttachPolicy.Action.Reuse,
            MapLibreAaAttachPolicy.decide(
                hasLiveMap = true,
                previousSurfaceIdentity = 9,
                previousWidth = 800,
                previousHeight = 480,
                previousDpi = 160,
                newSurfaceIdentity = 9,
                newWidth = 800,
                newHeight = 480,
                newDpi = 160,
                newSurfaceValid = true,
            ),
        )
    }

    @Test
    fun recreate_whenSurfaceInvalid() {
        assertEquals(
            MapLibreAaAttachPolicy.Action.Recreate,
            MapLibreAaAttachPolicy.decide(
                hasLiveMap = true,
                previousSurfaceIdentity = 9,
                previousWidth = 800,
                previousHeight = 480,
                previousDpi = 160,
                newSurfaceIdentity = 9,
                newWidth = 800,
                newHeight = 480,
                newDpi = 160,
                newSurfaceValid = false,
            ),
        )
    }
}
