package fr.geoking.gaston.api.radars

import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory

private val VmaInText = Regex("""(?:^|\D)(\d{2,3})\s*(?:km/?h)?\s*$""", RegexOption.IGNORE_CASE)

/**
 * Compact French radar titles for map / list / detail — same category rules as
 * gaston-radars.geoking.fr, with VMA appended when known.
 *
 * Examples: `"Radar ville 50"`, `"Radar autoroute 130"`, `"Radar feu rouge"`.
 */
object RadarDisplayName {
    /** Categories where a known VMA is appended to the title. */
    private val AppendVma = setOf(
        RadarCategoryId.Ville,
        RadarCategoryId.Autoroute,
        RadarCategoryId.Fixe,
        RadarCategoryId.Travaux,
        RadarCategoryId.Troncon,
        RadarCategoryId.Discriminant,
        RadarCategoryId.Mobile,
    )

    fun format(
        type: String? = null,
        vma: Int? = null,
        roadClass: String? = null,
        legacyName: String? = null,
    ): String {
        val category = RadarCategories.categorize(
            type = type,
            vma = vma,
            roadClass = roadClass,
            legacyName = legacyName,
        )
        val speed = vma?.takeIf { it > 0 }
            ?: legacyName?.let { extractVma(it) }
        return if (speed != null && category.id in AppendVma) {
            "${category.displayLabel} $speed"
        } else {
            category.displayLabel
        }
    }

    /**
     * Human-readable title for a radar [Poi], derived from `rawSourceData` and
     * optional legacy [Poi.name]. Non-radar POIs are returned unchanged.
     */
    fun format(poi: Poi): String {
        if (poi.poiCategory != PoiCategory.Radar) return poi.name
        val raw = poi.rawSourceData.orEmpty()
        val vma = raw["vma"]?.toIntOrNull()?.takeIf { it > 0 }
            ?: extractVma(poi.name)
        return format(
            type = raw["type"],
            vma = vma,
            roadClass = raw["road_class"] ?: raw["highway"]?.takeIf { it != "speed_camera" },
            legacyName = poi.name,
        )
    }

    /** Rewrites [Poi.name] for radar amenities; leaves id / raw data untouched. */
    fun normalizePoi(poi: Poi): Poi {
        if (poi.poiCategory != PoiCategory.Radar) return poi
        val clean = format(poi)
        return if (poi.name == clean) poi else poi.copy(name = clean)
    }

    fun normalizePois(pois: List<Poi>): List<Poi> = pois.map { normalizePoi(it) }

    fun extractVma(text: String): Int? {
        val match = VmaInText.find(text.trim()) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it in 20..160 }
    }
}
