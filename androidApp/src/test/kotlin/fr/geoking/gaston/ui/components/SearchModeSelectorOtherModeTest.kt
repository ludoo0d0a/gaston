package fr.geoking.gaston.ui.components

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.view.drawToBitmap
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.ThemeMode
import fr.geoking.gaston.isOtherModeActive
import fr.geoking.gaston.ui.dashboard.GastonTheme
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * GAS-33: tapping Lieux ([mode_other]) must enter Other mode with default FeatureFlags.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class SearchModeSelectorOtherModeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var settingsManager: SettingsManager

    @Before
    fun setUp() {
        FeatureFlag.clearOverrides()
        assertFalse(FeatureFlag.PARKING)
        settingsManager = SettingsManager(RuntimeEnvironment.getApplication(), firestoreSync = null)
    }

    @After
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun clickModeOther_highlightsLieuxAndSelectsAmenityChip() {
        composeRule.setContent {
            val settings by settingsManager.settings.collectAsState()
            val mode = rememberSearchMode(settings)
            GastonTheme(themeMode = ThemeMode.Light) {
                Column {
                    SearchModeSelector(currentMode = mode, settingsManager = settingsManager)
                    SearchCategorySelector(
                        currentMode = mode,
                        settings = settings,
                        settingsManager = settingsManager,
                        onOpenSettings = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mode_other").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val after = settingsManager.settings.value
        assertTrue(after.isOtherModeActive())
        assertTrue(after.selectedOverpassAmenityTypes.isNotEmpty())
        assertFalse("parking" in after.selectedOverpassAmenityTypes)

        val selectedId = after.selectedOverpassAmenityTypes.first()
        composeRule.onNodeWithTag("amenity_$selectedId").assertIsDisplayed()
    }

    @Test
    fun screenshot_lieuxSelected_lightAndDark() {
        val cwd = File(checkNotNull(System.getProperty("user.dir")))
        val outDir = if (File(cwd, "androidApp").isDirectory) {
            File(cwd, "androidApp/build/reports/screenshots")
        } else {
            File(cwd, "build/reports/screenshots")
        }
        outDir.mkdirs()

        var themeMode by mutableStateOf(ThemeMode.Light)
        composeRule.setContent {
            val settings by settingsManager.settings.collectAsState()
            val mode = rememberSearchMode(settings)
            GastonTheme(themeMode = themeMode) {
                Column {
                    SearchModeSelector(currentMode = mode, settingsManager = settingsManager)
                    SearchCategorySelector(
                        currentMode = mode,
                        settings = settings,
                        settingsManager = settingsManager,
                        onOpenSettings = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mode_other").performClick()
        composeRule.waitForIdle()
        assertTrue(settingsManager.settings.value.isOtherModeActive())

        fun capture(name: String) {
            composeRule.waitForIdle()
            val decor = composeRule.activity.window.decorView
            decor.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(400, android.view.View.MeasureSpec.EXACTLY),
            )
            decor.layout(0, 0, 1080, 400)
            val bitmap = decor.drawToBitmap()
            FileOutputStream(File(outDir, name)).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }

        capture("gas33-lieux-light.png")
        themeMode = ThemeMode.Dark
        composeRule.waitForIdle()
        capture("gas33-lieux-dark.png")
    }
}
