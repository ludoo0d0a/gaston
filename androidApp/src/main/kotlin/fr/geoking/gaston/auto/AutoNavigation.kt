package fr.geoking.gaston.auto

import androidx.car.app.AppManager
import androidx.car.app.CarToast
import androidx.car.app.Screen
import fr.geoking.gaston.CarMapMode
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.di.MapDeps
import fr.geoking.gaston.auto.map.AA_MAP_SCREEN_MARKER
import fr.geoking.gaston.auto.map.AaSurfaceSession
import fr.geoking.gaston.auto.map.AutoMapScreenFactory
import fr.geoking.gaston.auto.map.MapSurfaceOwner
import fr.geoking.gaston.auto.map.displayLabel

/**
 * Common navigation helpers for Android Auto.
 */

fun Screen.pushMapScreen(
    settingsManager: SettingsManager,
    mapDeps: MapDeps,
    title: String? = null
) {
    val finalTitle = title ?: carContext.getString(R.string.dashboard_nearby_stations)
    screenManager.push(
        AutoMapScreenFactory.createMapPoiScreen(
            carContext = carContext,
            mapDeps = mapDeps,
            settingsManager = settingsManager,
            title = finalTitle,
        )
    )
}

/** Cycles [CarMapMode] and replaces the current map screen with the one matching the new mode. */
fun Screen.swapMapMode(
    settingsManager: SettingsManager,
    mapDeps: MapDeps,
    title: String? = null
) {
    val newMode = settingsManager.settings.value.carMapMode.next()
    // Give the Surface back first so the next screen never attaches while this one still renders on it.
    (this as? MapSurfaceOwner)?.releaseSurface()
    settingsManager.setCarMapMode(newMode)
    carContext.getCarService(AppManager::class.java)
        .showToast(newMode.displayLabel(carContext), CarToast.LENGTH_SHORT)
    screenManager.pop()
    pushMapScreen(settingsManager, mapDeps, title)
}

/**
 * Persists [mode] (shared with the phone AA map-mode setting). When a map screen marked
 * [AA_MAP_SCREEN_MARKER] is under the settings stack and [mapDeps] is available, replaces that
 * map with the new mode; otherwise the next map open picks up the setting.
 */
fun Screen.applyCarMapModeSelection(
    mode: CarMapMode,
    settingsManager: SettingsManager,
    mapDeps: MapDeps?,
    title: String? = null,
) {
    val previous = settingsManager.settings.value.carMapMode
    settingsManager.setCarMapMode(mode)
    carContext.getCarService(AppManager::class.java)
        .showToast(mode.displayLabel(carContext), CarToast.LENGTH_SHORT)
    if (mode == previous) {
        invalidate()
        return
    }
    if (mapDeps == null) {
        invalidate()
        return
    }
    try {
        screenManager.popTo(AA_MAP_SCREEN_MARKER)
    } catch (_: IllegalArgumentException) {
        // No map in this task — setting is persisted for the next open.
        invalidate()
        return
    } catch (_: IllegalStateException) {
        invalidate()
        return
    }
    // Top is the previous map screen (marker). Release any cached surface owner, then replace.
    AaSurfaceSession.surfaceOwner?.releaseSurface()
    AaSurfaceSession.surfaceOwner = null
    screenManager.pop()
    pushMapScreen(settingsManager, mapDeps, title)
}
