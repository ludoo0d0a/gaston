package fr.geoking.gaston.auto.settings.map

import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.test.core.app.ApplicationProvider
import fr.geoking.gaston.CarMapMode
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.auto.map.displayLabel
import fr.geoking.gaston.auto.testutil.CarScreenTestHarness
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
import fr.geoking.gaston.shared.network.NetworkService
import fr.geoking.gaston.auto.settings.developer.FakeNetworkService

@RunWith(RobolectricTestRunner::class)
class AutoMapModeSelectionScreenTest {

    private lateinit var settingsManager: SettingsManager

    @Before
    fun setUp() {
        FeatureFlag.clearOverrides()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        settingsManager = SettingsManager(context)
        startKoin {
            modules(
                module {
                    single { settingsManager }
                    single<NetworkService> { FakeNetworkService() }
                },
            )
        }
    }

    @After
    fun tearDown() {
        stopKoin()
        FeatureFlag.clearOverrides()
    }

    @Test
    fun mapSettingsHidesModeRowWhenOnlyOneSelectable() {
        assertEquals(1, CarMapMode.entries.count { it.isSelectable })
        val carContext = CarScreenTestHarness.newTestCarContext()
        val screen = AutoMapSettingsScreen(carContext, settingsManager)
        val template = screen.onGetTemplate() as ListTemplate
        val titles = template.singleList!!.items.map { (it as Row).title.toString() }
        assertFalse(titles.contains(carContext.getString(R.string.settings_map_mode)))
    }

    @Test
    fun mapSettingsShowsBrowsableModeRowWhenTwoModesEnabled() {
        FeatureFlag.setResolved(FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY, true)
        settingsManager.saveSettings(settingsManager.settings.value)
        assertTrue(CarMapMode.MapLibreVirtualDisplay.isSelectable)

        val carContext = CarScreenTestHarness.newTestCarContext()
        val screen = AutoMapSettingsScreen(carContext, settingsManager)
        val template = screen.onGetTemplate() as ListTemplate
        val rows = template.singleList!!.items.map { it as Row }
        val modeRow = rows.find { it.title.toString() == carContext.getString(R.string.settings_map_mode) }
        assertTrue(modeRow != null)
        assertTrue(modeRow!!.isBrowsable)
        assertTrue(modeRow.texts.any { it.toString().contains(settingsManager.settings.value.carMapMode.displayLabel(carContext)) })
    }

    @Test
    fun selectionScreenListsEnabledModesAndMarksCurrent() {
        FeatureFlag.setResolved(FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY, true)
        settingsManager.setCarMapMode(CarMapMode.Mapsforge)

        val carContext = CarScreenTestHarness.newTestCarContext()
        val screen = AutoMapModeSelectionScreen(carContext, settingsManager)
        val template = screen.onGetTemplate() as ListTemplate
        val rows = template.singleList!!.items.map { it as Row }
        val titles = rows.map { it.title.toString() }

        assertTrue(titles.contains(CarMapMode.Mapsforge.displayLabel(carContext)))
        assertTrue(titles.contains(CarMapMode.MapLibreVirtualDisplay.displayLabel(carContext)))
        assertTrue(rows.size <= 6)

        val selectedRow = rows.find { it.title.toString() == CarMapMode.Mapsforge.displayLabel(carContext) }
        assertTrue(selectedRow!!.texts.any { it.toString() == carContext.getString(R.string.filter_selected) })
    }

    @Test
    fun selectingModePersistsSharedSetting() {
        FeatureFlag.setResolved(FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY, true)
        settingsManager.setCarMapMode(CarMapMode.Mapsforge)

        settingsManager.setCarMapMode(CarMapMode.MapLibreVirtualDisplay)
        assertEquals(CarMapMode.MapLibreVirtualDisplay, settingsManager.settings.value.carMapMode)

        // Reload from prefs — same store the phone "Android Auto map mode" uses.
        val reloaded = SettingsManager(ApplicationProvider.getApplicationContext())
        assertEquals(CarMapMode.MapLibreVirtualDisplay, reloaded.settings.value.carMapMode)
    }
}
