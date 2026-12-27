package fr.geoking.gaston.api.radars

/**
 * Human-readable radar category — mirrors `backend/src/radarCategory.ts` /
 * `backend/scripts/ingest/lib/radarCategory.mjs` (gaston-radars.geoking.fr).
 *
 * Keep categorization rules in sync with the web/backend when they change.
 */
enum class RadarCategoryId {
    FeuRouge,
    PassageNiveau,
    Troncon,
    Discriminant,
    Travaux,
    Autoroute,
    Ville,
    Mobile,
    Fixe,
}

data class RadarCategory(
    val id: RadarCategoryId,
    /** Compact French label for in-app lists / detail (e.g. "Radar ville"). */
    val displayLabel: String,
    /** Full legend label used on the web map (kept for parity / docs). */
    val webLabel: String,
)

object RadarCategories {
    val FeuRouge = RadarCategory(
        id = RadarCategoryId.FeuRouge,
        displayLabel = "Radar feu rouge",
        webLabel = "Radar feu rouge",
    )
    val PassageNiveau = RadarCategory(
        id = RadarCategoryId.PassageNiveau,
        displayLabel = "Radar passage à niveau",
        webLabel = "Radar passage à niveau",
    )
    val Troncon = RadarCategory(
        id = RadarCategoryId.Troncon,
        displayLabel = "Radar tronçon",
        webLabel = "Radar tronçon (vitesse moyenne)",
    )
    val Discriminant = RadarCategory(
        id = RadarCategoryId.Discriminant,
        displayLabel = "Radar discriminant",
        webLabel = "Radar discriminant",
    )
    val Travaux = RadarCategory(
        id = RadarCategoryId.Travaux,
        displayLabel = "Radar chantier",
        webLabel = "Radar travaux / chantier",
    )
    val Autoroute = RadarCategory(
        id = RadarCategoryId.Autoroute,
        displayLabel = "Radar autoroute",
        webLabel = "Radar autoroute",
    )
    val Ville = RadarCategory(
        id = RadarCategoryId.Ville,
        displayLabel = "Radar ville",
        webLabel = "Radar ville",
    )
    val Mobile = RadarCategory(
        id = RadarCategoryId.Mobile,
        displayLabel = "Radar mobile",
        webLabel = "Radar mobile / autonome",
    )
    /** Mid-range fixed speed cameras (web: "Radar fixe") → app "Radar route". */
    val Fixe = RadarCategory(
        id = RadarCategoryId.Fixe,
        displayLabel = "Radar route",
        webLabel = "Radar fixe",
    )

    private val MotorwayClasses = setOf(
        "motorway",
        "motorway_link",
        "trunk",
        "trunk_link",
    )

    /**
     * Categorize a radar from source type codes + optional VMA / road class.
     *
     * [type] may be an official FR code (ETF, ETFR, …), a Lufop numeric code,
     * a keyword ("CHANTIER"), or a legacy display string ("Radar Fixe FR 50").
     */
    fun categorize(
        type: String? = null,
        vma: Int? = null,
        roadClass: String? = null,
        legacyName: String? = null,
    ): RadarCategory {
        val rawType = type?.trim().orEmpty()
        val normalizedType = normalizeLufopTypeCode(rawType)
        val haystack = listOfNotNull(normalizedType, legacyName?.trim()?.takeIf { it.isNotEmpty() })
            .joinToString(" ")
            .uppercase()
        val vmaValue = vma?.takeIf { it > 0 }
        val road = roadClass?.trim()?.lowercase().orEmpty()

        if (
            haystack.contains("FEU") ||
            haystack == "ETFR" ||
            haystack.contains("ETFR") ||
            haystack.contains("RED_LIGHT")
        ) {
            return FeuRouge
        }
        if (
            haystack.contains("ETPN") ||
            haystack.contains("PASSAGE") ||
            haystack.contains("LEVEL_CROSSING")
        ) {
            return PassageNiveau
        }
        if (
            haystack.contains("ETVM") ||
            haystack.contains("TRONCON") ||
            haystack.contains("TRONÇON") ||
            haystack.contains("AVERAGE") ||
            haystack.contains("SECTION")
        ) {
            return Troncon
        }
        if (haystack.contains("ETD") || haystack.contains("DISCRIMINANT")) {
            return Discriminant
        }
        if (
            haystack.contains("CHANTIER") ||
            haystack.contains("TRAVAUX") ||
            haystack.contains("WORKS")
        ) {
            return Travaux
        }
        if (
            haystack.contains("MOBILE") ||
            haystack.contains("AUTONOME") ||
            haystack.contains("ITINERANT")
        ) {
            return Mobile
        }

        // Urban / motorway context for generic speed types (ETF, ETT, ETU, FIXE, Lufop…).
        val t = normalizedType.uppercase()
        val isSpeedish =
            t.isEmpty() ||
                t == "ETF" ||
                t == "ETT" ||
                t == "ETU" ||
                t == "FIXE" ||
                t.contains("VITESSE") ||
                t.contains("SPEED") ||
                t.contains("FIXE") ||
                // Lufop / OSM numeric or generic codes → treat as speed cameras.
                t.all { it.isDigit() } ||
                haystack.contains("FIXE") ||
                haystack.contains("VITESSE") ||
                haystack.contains("SPEED") ||
                haystack.contains("ZONE DE DANGER") ||
                haystack.contains("RADAR")

        if (isSpeedish) {
            if (t == "ETU" || (vmaValue != null && vmaValue <= 50)) {
                return Ville
            }
            if (road in MotorwayClasses || (vmaValue != null && vmaValue >= 110)) {
                return Autoroute
            }
        }

        if (t == "ETT" || t == "ETF" || t.contains("FIXE") || haystack.contains("FIXE")) {
            return Fixe
        }

        return Fixe
    }

    /** Lufop numeric type codes → keyword so categorization matches web rules. */
    private fun normalizeLufopTypeCode(type: String): String = when (type.trim()) {
        "154" -> "CHANTIER"
        else -> type.trim()
    }
}
