package fr.geoking.gaston.auto.map.maplibre

import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.test.core.app.ApplicationProvider
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory
import fr.geoking.gaston.auto.map.AaSurfaceSession
import fr.geoking.gaston.auto.map.CanvasMapModeConfig
import fr.geoking.gaston.auto.map.MapLibrePoiScreen
import fr.geoking.gaston.auto.testutil.ActionStripLimits
import fr.geoking.gaston.auto.testutil.CarScreenTestHarness
import fr.geoking.gaston.auto.testutil.FakeBorneAvailabilityProvider
import fr.geoking.gaston.auto.testutil.FakePoiProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner

/**
 * Android Auto compliance smoke tests for MapLibre VirtualDisplay mode
 * (Car App Library testing harness).
 *
 * Passing these does **not** guarantee Google Play review outcome.
 */
@RunWith(RobolectricTestRunner::class)
class MapLibreVirtualDisplayAaComplianceTest {

    @Before
    fun setUp() {
        AaSurfaceSession.container = null
        AaSurfaceSession.visibleArea = null
        FeatureFlag.setOverride(FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY, true)
        startKoin {
            modules(module { single { SettingsManager(ApplicationProvider.getApplicationContext()) } })
        }
    }

    @After
    fun tearDown() {
        FeatureFlag.clearOverrides()
        AaSurfaceSession.container = null
        AaSurfaceSession.visibleArea = null
        stopKoin()
    }

    @Test
    fun virtualDisplayScreen_returnsMapWithContentTemplate() {
        val carContext = CarScreenTestHarness.newTestCarContext()
        val screen = MapLibrePoiScreen(
            carContext = carContext,
            poiProvider = FakePoiProvider(),
            availabilityProviderFactory = BorneAvailabilityProviderFactory(
                belibProvider = FakeBorneAvailabilityProvider(),
            ),
            settingsManager = SettingsManager(ApplicationProvider.getApplicationContext()),
            canvasMapModeConfig = CanvasMapModeConfig.mapLibreVirtualDisplay(carContext),
        )
        CarScreenTestHarness.createAndStart(screen)
        val template = screen.onGetTemplate()
        assertTrue(
            "POI MapLibre VD must use MapWithContentTemplate, got ${template.javaClass.name}",
            template is MapWithContentTemplate,
        )
    }

    @Test
    fun virtualDisplay_actionStripWithinMapCap() {
        val carContext = CarScreenTestHarness.newTestCarContext()
        val screen = MapLibrePoiScreen(
            carContext = carContext,
            poiProvider = FakePoiProvider(),
            availabilityProviderFactory = BorneAvailabilityProviderFactory(
                belibProvider = FakeBorneAvailabilityProvider(),
            ),
            settingsManager = SettingsManager(ApplicationProvider.getApplicationContext()),
            canvasMapModeConfig = CanvasMapModeConfig.mapLibreVirtualDisplay(carContext),
        )
        CarScreenTestHarness.createAndStart(screen)
        val template = screen.onGetTemplate() as MapWithContentTemplate
        ActionStripLimits.assertWithinMapTemplateLimits(template.actionStrip)
    }

    @Test
    fun featureFlag_virtualDisplayStillOffByDefault() {
        FeatureFlag.clearOverrides()
        assertFalse(FeatureFlag.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY)
    }

    @Test
    fun attachPolicy_documentedReuseVsRecreate() {
        // Surface-only map content path must not rebuild VirtualDisplay on every visible-area tweak.
        assertEquals(
            MapLibreAaAttachPolicy.Action.Reuse,
            MapLibreAaAttachPolicy.decide(
                hasLiveMap = true,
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
}
