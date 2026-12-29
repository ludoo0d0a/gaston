package fr.geoking.gaston.auto.map.maplibre

import fr.geoking.gaston.MapTheme

/**
 * Rules that keep MapLibre symbol labels readable when the Android Auto map rotates.
 *
 * Place / point names stay horizontal on screen. Street names follow the road but flip
 * upright ([text-keep-upright]). POI icons stay viewport-aligned (never upside down).
 *
 * Pure logic — applied to a loaded style via [MapLibreAaStylePatcher].
 */
object MapLibreLabelReadability {

    const val ALIGN_VIEWPORT = "viewport"
    const val ALIGN_MAP = "map"
    const val PLACEMENT_POINT = "point"
    const val PLACEMENT_LINE = "line"
    const val PLACEMENT_LINE_CENTER = "line-center"
    /** Symbol-placement is a style expression (e.g. zoom step shields). */
    const val PLACEMENT_EXPRESSION = "expression"

    data class SymbolPatch(
        val textRotationAlignment: String? = null,
        val textPitchAlignment: String? = null,
        val textKeepUpright: Boolean? = null,
        val iconRotationAlignment: String? = null,
    )

    /**
     * OpenFreeMap vector style URLs actually used by [MapTheme] for MapLibre AA.
     * Duplicate themes that share a URL are collapsed.
     */
    fun uniqueOpenFreeMapStyleUrls(): List<String> =
        MapTheme.entries.map { it.styleUrl }.distinct().sorted()

    fun isDirectionalIconLayer(layerId: String): Boolean {
        val id = layerId.lowercase()
        return id.contains("oneway") ||
            id.contains("one_way") ||
            id.contains("one-way") ||
            id.contains("arrow")
    }

    /**
     * @param symbolPlacement raw placement value, [PLACEMENT_EXPRESSION], or null when unset
     *   (MapLibre defaults point symbols to viewport alignment).
     */
    fun patchForSymbolLayer(layerId: String, symbolPlacement: String?): SymbolPatch {
        if (isDirectionalIconLayer(layerId)) {
            // One-way arrows must rotate with the road; no text rules needed.
            return SymbolPatch(iconRotationAlignment = ALIGN_MAP)
        }
        return when (normalizePlacement(symbolPlacement)) {
            PLACEMENT_LINE, PLACEMENT_LINE_CENTER -> SymbolPatch(
                textRotationAlignment = ALIGN_MAP,
                textPitchAlignment = ALIGN_VIEWPORT,
                textKeepUpright = true,
                iconRotationAlignment = ALIGN_VIEWPORT,
            )
            PLACEMENT_EXPRESSION -> SymbolPatch(
                // Shields often switch point↔line; keep upright on line segments and
                // viewport-align text when drawn as points.
                textRotationAlignment = ALIGN_VIEWPORT,
                textPitchAlignment = ALIGN_VIEWPORT,
                textKeepUpright = true,
                iconRotationAlignment = ALIGN_VIEWPORT,
            )
            else -> SymbolPatch(
                textRotationAlignment = ALIGN_VIEWPORT,
                textPitchAlignment = ALIGN_VIEWPORT,
                textKeepUpright = true,
                iconRotationAlignment = ALIGN_VIEWPORT,
            )
        }
    }

    /**
     * True when [bearingDegrees] would make a map-aligned label without keep-upright
     * read upside down (roughly past ±90° from north-up screen).
     */
    fun mapAlignedLabelWouldBeUpsideDown(bearingDegrees: Float): Boolean {
        val b = ((bearingDegrees % 360f) + 360f) % 360f
        return b > 90f && b < 270f
    }

    /**
     * Minimum place-name text size (style units) for car displays. Applied only when the
     * layer's text-size is a constant below this floor — expressions are left alone.
     */
    const val MIN_PLACE_TEXT_SIZE = 12.0f

    fun shouldBoostPlaceTextSize(layerId: String, currentSize: Float?): Boolean {
        if (currentSize == null || currentSize >= MIN_PLACE_TEXT_SIZE) return false
        val id = layerId.lowercase()
        return id.contains("place") || id.contains("label_city") || id.contains("label_town") ||
            id.contains("label_village") || id.contains("settlement")
    }

    private fun normalizePlacement(symbolPlacement: String?): String? =
        when (val p = symbolPlacement?.lowercase()) {
            null, "" -> null
            PLACEMENT_EXPRESSION -> PLACEMENT_EXPRESSION
            PLACEMENT_LINE -> PLACEMENT_LINE
            PLACEMENT_LINE_CENTER -> PLACEMENT_LINE_CENTER
            PLACEMENT_POINT -> PLACEMENT_POINT
            else -> p
        }
}
