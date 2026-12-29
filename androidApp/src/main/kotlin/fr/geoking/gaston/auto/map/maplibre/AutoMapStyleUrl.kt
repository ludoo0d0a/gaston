package fr.geoking.gaston.auto.map.maplibre

import android.util.Log
import androidx.car.app.CarContext
import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.MapTheme
import fr.geoking.gaston.ThemeMode

/**
 * OpenFreeMap **vector** style URL for Android Auto MapLibre mode.
 *
 * Car app quality [MR-1](https://developer.android.com/docs/quality-guidelines/car-app-quality):
 * follow host light/dark via [CarContext.isDarkMode] when [AppSettings.mapThemeMode] is
 * [ThemeMode.System]; otherwise honour the user's persistent light/dark choice.
 * Draw-maps: update when [androidx.car.app.Session.onCarConfigurationChanged] fires.
 */
fun resolveAutoMapStyleUrl(settings: AppSettings, carContext: CarContext): String {
    val wantDark = when (settings.mapThemeMode) {
        ThemeMode.System -> carContext.isDarkMode
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val theme = resolveThemeForDarkness(settings.mapTheme, wantDark)
    val url = theme.styleUrl
    if (!url.contains("openfreemap.org")) {
        Log.w(
            "AutoMapStyleUrl",
            "Unexpected non-OpenFreeMap styleUrl=$url — MapLibre AA expects OpenFreeMap vector styles",
        )
    }
    return url
}

/**
 * Picks an OpenFreeMap theme whose [MapTheme.isDark] matches [wantDark], preferring [preferred]
 * when it already matches.
 */
fun resolveThemeForDarkness(preferred: MapTheme, wantDark: Boolean): MapTheme {
    if (preferred.isDark == wantDark) return preferred
    return if (wantDark) {
        MapTheme.entries.firstOrNull { it.isDark } ?: MapTheme.Dark
    } else {
        MapTheme.entries.firstOrNull { !it.isDark } ?: MapTheme.Voyager
    }
}

/** Raster XYZ for Android Auto **Custom** mode only (not MapLibre). */
fun resolveAutoRasterTileUrl(settings: AppSettings): String = settings.mapTheme.rasterUrl
