package fr.geoking.gaston.auto.settings.map

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import fr.geoking.gaston.CarMapMode
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.auto.applyCarMapModeSelection
import fr.geoking.gaston.auto.map.displayDescription
import fr.geoking.gaston.auto.map.displayLabel
import fr.geoking.gaston.auto.safeCarTemplate
import fr.geoking.gaston.di.MapDeps

/**
 * Templated picker for Android Auto map modes currently enabled by [fr.geoking.gaston.FeatureFlag].
 * Persists [SettingsManager.setCarMapMode] (same setting as the phone "Android Auto map mode").
 */
class AutoMapModeSelectionScreen(
    carContext: CarContext,
    private val settingsManager: SettingsManager,
    private val getMapDeps: (() -> MapDeps?)? = null,
) : Screen(carContext) {

    override fun onGetTemplate(): Template = safeCarTemplate(carContext, "AutoMapModeSelectionScreen", "ListTemplate") {
        val settings = settingsManager.settings.value
        val listLimit = listContentLimit()
        val modes = CarMapMode.entries.filter { it.isSelectable }.take(listLimit)
        val selectedIndex = modes.indexOf(settings.carMapMode).coerceAtLeast(0)

        val listBuilder = ItemList.Builder()
            .setOnSelectedListener { index ->
                val mode = modes.getOrNull(index) ?: return@setOnSelectedListener
                applyCarMapModeSelection(mode, settingsManager, getMapDeps?.invoke())
            }
        if (modes.isNotEmpty()) {
            listBuilder.setSelectedIndex(selectedIndex.coerceIn(0, modes.lastIndex))
        }

        modes.forEach { mode ->
            val selected = settings.carMapMode == mode
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(mode.displayLabel(carContext))
                    .addText(
                        if (selected) carContext.getString(R.string.filter_selected)
                        else mode.displayDescription(carContext),
                    )
                    .build(),
            )
        }

        ListTemplate.Builder()
            .setSingleList(listBuilder.build())
            .setHeader(
                Header.Builder()
                    .setTitle(carContext.getString(R.string.settings_map_mode))
                    .setStartHeaderAction(Action.BACK)
                    .build(),
            )
            .build()
    }

    private fun listContentLimit(): Int = try {
        carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
    } catch (_: Exception) {
        6
    }
}
