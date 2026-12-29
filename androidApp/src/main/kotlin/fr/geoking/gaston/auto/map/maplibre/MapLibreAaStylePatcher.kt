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
            val props = mutableListOf<PropertyValue<*>>()
            patch.textRotationAlignment?.let {
                props.add(PropertyFactory.textRotationAlignment(it))
            }
            patch.textPitchAlignment?.let {
                props.add(PropertyFactory.textPitchAlignment(it))
            }
            patch.textKeepUpright?.let {
                props.add(PropertyFactory.textKeepUpright(it))
            }
            patch.iconRotationAlignment?.let {
                props.add(PropertyFactory.iconRotationAlignment(it))
            }
            // Modest place-name size floor for car viewing distance (constants only).
            val sizePv: PropertyValue<*>? = symbol.textSize
            val constantSize = sizePv?.takeIf { it.isValue }?.value as? Number
            if (MapLibreLabelReadability.shouldBoostPlaceTextSize(symbol.id, constantSize?.toFloat())) {
                props.add(PropertyFactory.textSize(MapLibreLabelReadability.MIN_PLACE_TEXT_SIZE))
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
