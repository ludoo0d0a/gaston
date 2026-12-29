package fr.geoking.gaston.auto.map.maplibre

import android.util.Log
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.SymbolLayer

/**
 * Applies [MapLibreLabelReadability] rules to a loaded OpenFreeMap style so labels stay
 * readable at any map bearing on Android Auto.
 */
object MapLibreAaStylePatcher {
    private const val TAG = "MapLibreAaStylePatch"

    fun applyLabelReadability(style: Style) {
        var patched = 0
        for (layer in style.layers) {
            val symbol = layer as? SymbolLayer ?: continue
            val placement = readPlacement(symbol)
            val patch = MapLibreLabelReadability.patchForSymbolLayer(symbol.id, placement)
            val props = buildList {
                patch.textRotationAlignment?.let {
                    add(PropertyFactory.textRotationAlignment(it))
                }
                patch.textPitchAlignment?.let {
                    add(PropertyFactory.textPitchAlignment(it))
                }
                patch.textKeepUpright?.let {
                    add(PropertyFactory.textKeepUpright(it))
                }
                patch.iconRotationAlignment?.let {
                    add(PropertyFactory.iconRotationAlignment(it))
                }
            }
            if (props.isNotEmpty()) {
                symbol.setProperties(*props.toTypedArray())
                patched++
            }
        }
        Log.i(TAG, "Patched $patched symbol layers for upright labels")
    }

    private fun readPlacement(layer: SymbolLayer): String? {
        val pv: PropertyValue<*>? = layer.symbolPlacement
        if (pv == null || pv.isNull) return null
        return when {
            pv.isExpression -> MapLibreLabelReadability.PLACEMENT_EXPRESSION
            pv.isValue -> {
                when (val v = pv.value) {
                    is String -> v
                    else -> v?.toString()
                }
            }
            else -> null
        }
    }

    /** Ensures POI marker icons stay screen-upright (viewport), independent of map bearing. */
    fun applyPoiIconViewportAlignment(style: Style, poiLayerId: String) {
        val layer = style.getLayer(poiLayerId) as? SymbolLayer ?: return
        layer.setProperties(
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        )
    }
}
