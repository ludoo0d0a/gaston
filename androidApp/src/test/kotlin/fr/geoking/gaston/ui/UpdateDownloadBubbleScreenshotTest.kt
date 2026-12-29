package fr.geoking.gaston.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import fr.geoking.gaston.ThemeMode
import fr.geoking.gaston.ui.dashboard.GastonTheme
import fr.geoking.gaston.update.UpdateBubbleState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the update bubble at ~412×915 (phone) in light/dark for 0%, ~45%, and installing.
 *
 * Progress is simulated — a real Play flexible update cannot run in this environment.
 * PNGs are written under /opt/cursor/artifacts when that directory exists.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    // mdpi so 412×915 px == 412×915 dp (phone-sized frame requested for artifacts).
    qualifiers = "fr-rFR-w412dp-h915dp-normal-long-port-mdpi",
    application = android.app.Application::class,
)
class UpdateDownloadBubbleScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun bubble_light_0_percent() {
        export("gas-29-update-bubble-light-0.png", dark = false) {
            UpdateDownloadBubbleCard(
                state = UpdateBubbleState.Downloading(progressFraction = 0f, percent = 0),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
    }

    @Test
    fun bubble_light_45_percent() {
        export("gas-29-update-bubble-light-45.png", dark = false) {
            UpdateDownloadBubbleCard(
                state = UpdateBubbleState.Downloading(progressFraction = 0.45f, percent = 45),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
    }

    @Test
    fun bubble_light_installing() {
        export("gas-29-update-bubble-light-installing.png", dark = false) {
            UpdateDownloadBubbleCard(
                state = UpdateBubbleState.Installing,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
    }

    @Test
    fun bubble_dark_0_percent() {
        export("gas-29-update-bubble-dark-0.png", dark = true) {
            UpdateDownloadBubbleCard(
                state = UpdateBubbleState.Downloading(progressFraction = 0f, percent = 0),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
    }

    @Test
    fun bubble_dark_45_percent() {
        export("gas-29-update-bubble-dark-45.png", dark = true) {
            UpdateDownloadBubbleCard(
                state = UpdateBubbleState.Downloading(progressFraction = 0.45f, percent = 45),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
    }

    @Test
    fun bubble_dark_installing() {
        export("gas-29-update-bubble-dark-installing.png", dark = true) {
            UpdateDownloadBubbleCard(
                state = UpdateBubbleState.Installing,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
    }

    private fun export(name: String, dark: Boolean, bubble: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            GastonTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    // Fake map/dashboard backdrop so the floating card reads in context.
                    Text(
                        text = "Gaston",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.35f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 24.dp)
                            .fillMaxWidth(),
                    ) {
                        bubble()
                    }
                }
            }
        }
        composeRule.waitForIdle()
        Thread.sleep(400)
        val decor = composeRule.activity.window.decorView
        decor.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(TARGET_W, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(TARGET_H, android.view.View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, TARGET_W, TARGET_H)
        var bitmap = decor.drawToBitmap()
        if (bitmap.width != TARGET_W || bitmap.height != TARGET_H) {
            bitmap = Bitmap.createScaledBitmap(bitmap, TARGET_W, TARGET_H, true)
        }
        val dirs = listOf(
            File("/opt/cursor/artifacts"),
            File(repoRoot(), "androidApp/build/reports/update-bubble-screenshots"),
        )
        for (dir in dirs) {
            dir.mkdirs()
            FileOutputStream(File(dir, name)).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }

    private fun repoRoot(): File {
        val cwd = File(checkNotNull(System.getProperty("user.dir")))
        return if (File(cwd, "androidApp").isDirectory) cwd else checkNotNull(cwd.parentFile)
    }

    private companion object {
        const val TARGET_W = 412
        const val TARGET_H = 915
    }
}
