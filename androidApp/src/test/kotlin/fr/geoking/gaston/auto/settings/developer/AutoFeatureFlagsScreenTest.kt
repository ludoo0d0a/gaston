package fr.geoking.gaston.auto.settings.developer

import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.test.core.app.ApplicationProvider
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.FeatureFlagOverridesStore
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.auto.testutil.CarScreenTestHarness
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AutoFeatureFlagsScreenTest {

    private lateinit var settingsManager: SettingsManager

    @Before
    fun setUp() {
        FeatureFlag.clearOverrides()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        settingsManager = SettingsManager(context)
        FeatureFlagOverridesStore.persist(context)
    }

    @After
    fun tearDown() {
        FeatureFlag.clearOverrides()
        FeatureFlagOverridesStore.persist(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun developerScreenIncludesFeatureFlagsEntry() {
        val carContext = CarScreenTestHarness.newTestCarContext()
        // AutoDeveloperScreen needs Koin for injected deps — exercise the row via a minimal ListTemplate check
        // on AutoFeatureFlagsScreen itself; entry wiring is covered in AutoDeveloperScreenTest.
        val screen = AutoFeatureFlagsScreen(carContext, settingsManager)
        val template = screen.onGetTemplate() as ListTemplate
        assertNotNull(template.singleList)
        assertTrue(template.singleList!!.items.isNotEmpty())
    }

    @Test
    fun togglePersistsAndIsSharedWithPhoneStore() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val key = FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY
        assertFalse(FeatureFlag.resolved(key))

        FeatureFlag.setResolved(key, true)
        FeatureFlagOverridesStore.persist(context)

        FeatureFlag.clearOverrides()
        FeatureFlagOverridesStore.load(context)
        assertTrue(FeatureFlag.resolved(key))
        assertTrue(FeatureFlag.isOverridden(key))
    }

    @Test
    fun resetClearsOverridesAndStore() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        FeatureFlag.setResolved(FeatureFlag.Key.RADAR, true)
        FeatureFlagOverridesStore.persist(context)
        assertTrue(FeatureFlag.overrides.value.isNotEmpty())

        FeatureFlag.clearOverrides()
        FeatureFlagOverridesStore.persist(context)
        FeatureFlagOverridesStore.load(context)
        assertTrue(FeatureFlag.overrides.value.isEmpty())
        assertFalse(FeatureFlag.RADAR)
    }

    @Test
    fun screenShowsToggleRowsWithinListLimit() {
        val carContext = CarScreenTestHarness.newTestCarContext()
        val screen = AutoFeatureFlagsScreen(carContext, settingsManager)
        val template = screen.onGetTemplate() as ListTemplate
        val items = template.singleList!!.items
        assertTrue(items.size <= 6)
        assertTrue(items.any { it is Row && it.toggle != null })
    }

    @Test
    fun resetRowAppearsWhenOverridesExist() {
        FeatureFlag.setResolved(FeatureFlag.Key.METEO, true)
        val carContext = CarScreenTestHarness.newTestCarContext()
        val screen = AutoFeatureFlagsScreen(carContext, settingsManager)
        val template = screen.onGetTemplate() as ListTemplate
        val titles = template.singleList!!.items.map { (it as Row).title.toString() }
        assertTrue(titles.contains(carContext.getString(R.string.dev_feature_flags_reset)))
    }

    @Test
    fun aaMapFlagAppearsInSelectableModesAfterToggle() {
        assertEquals(1, fr.geoking.gaston.CarMapMode.entries.count { it.isSelectable })
        FeatureFlag.setResolved(FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY, true)
        settingsManager.saveSettings(settingsManager.settings.value)
        assertTrue(fr.geoking.gaston.CarMapMode.MapLibreVirtualDisplay.isSelectable)
        assertTrue(fr.geoking.gaston.CarMapMode.entries.count { it.isSelectable } >= 2)
    }
}
