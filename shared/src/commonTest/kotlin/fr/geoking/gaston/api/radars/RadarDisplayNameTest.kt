package fr.geoking.gaston.api.radars

import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadarDisplayNameTest {

    @Test
    fun categorizesOfficialFranceCodes() {
        assertEquals(RadarCategoryId.FeuRouge, RadarCategories.categorize(type = "ETFR").id)
        assertEquals(RadarCategoryId.PassageNiveau, RadarCategories.categorize(type = "ETPN").id)
        assertEquals(RadarCategoryId.Troncon, RadarCategories.categorize(type = "ETVM").id)
        assertEquals(RadarCategoryId.Discriminant, RadarCategories.categorize(type = "ETD").id)
        assertEquals(RadarCategoryId.Fixe, RadarCategories.categorize(type = "ETF").id)
        assertEquals(RadarCategoryId.Fixe, RadarCategories.categorize(type = "ETT").id)
        assertEquals(RadarCategoryId.Ville, RadarCategories.categorize(type = "ETU").id)
    }

    @Test
    fun usesVmaAndRoadClassForVilleVsAutoroute() {
        assertEquals(
            RadarCategoryId.Autoroute,
            RadarCategories.categorize(type = "ETT", vma = 130, roadClass = "motorway").id,
        )
        assertEquals(
            RadarCategoryId.Ville,
            RadarCategories.categorize(type = "ETF", vma = 50, roadClass = "residential").id,
        )
        assertEquals(
            RadarCategoryId.Fixe,
            RadarCategories.categorize(type = "FIXE", vma = 90, roadClass = "primary").id,
        )
    }

    @Test
    fun mapsTravauxAndMobileKeywords() {
        assertEquals(RadarCategoryId.Travaux, RadarCategories.categorize(type = "CHANTIER").id)
        assertEquals(RadarCategoryId.Mobile, RadarCategories.categorize(type = "radar mobile").id)
    }

    @Test
    fun formatsCompactFrenchTitlesWithVma() {
        assertEquals("Radar ville 50", RadarDisplayName.format(type = "ETF", vma = 50))
        assertEquals("Radar autoroute 130", RadarDisplayName.format(type = "ETT", vma = 130, roadClass = "motorway"))
        assertEquals("Radar route 80", RadarDisplayName.format(type = "FIXE", vma = 80, roadClass = "primary"))
        assertEquals("Radar chantier 70", RadarDisplayName.format(type = "CHANTIER", vma = 70))
        assertEquals("Radar tronçon 110", RadarDisplayName.format(type = "ETVM", vma = 110))
        assertEquals("Radar feu rouge", RadarDisplayName.format(type = "ETFR", vma = 50))
        assertEquals("Radar passage à niveau", RadarDisplayName.format(type = "ETPN"))
    }

    @Test
    fun cleansLegacyLufopStrings() {
        assertEquals(
            "Radar ville 50",
            RadarDisplayName.format(
                type = "15",
                vma = 50,
                legacyName = "fr radar fixe fr 50",
            ),
        )
        assertEquals(
            "Radar ville 50",
            RadarDisplayName.format(
                type = "15",
                vma = 50,
                legacyName = "Radar Fixe FR 50",
            ),
        )
        assertEquals(
            "Radar autoroute 130",
            RadarDisplayName.format(
                type = "105",
                vma = 130,
                legacyName = "Zone de danger FR 130",
            ),
        )
        assertEquals(
            "Radar chantier",
            RadarDisplayName.format(
                type = "154",
                vma = null,
                legacyName = "Zone de danger FR Chantier",
            ),
        )
        val cleaned = RadarDisplayName.format(type = "15", vma = 50, legacyName = "fr radar fixe fr 50")
        assertEquals("Radar ville 50", cleaned)
        assertFalse(cleaned.contains("fixe fr", ignoreCase = true))
        assertFalse(cleaned.lowercase().startsWith("fr "))
    }

    @Test
    fun luxembourgDefaultsToRouteWithoutCountryPrefix() {
        val title = RadarDisplayName.format(type = "FIXE", vma = null, legacyName = "Place de l'étoile")
        assertEquals("Radar route", title)
        assertFalse(title.contains("lu", ignoreCase = true))
    }

    @Test
    fun normalizePoiRewritesCachedLegacyNameWithoutChangingId() {
        val cached = Poi(
            id = "osc_radar_235323",
            name = "fr radar fixe fr 50",
            address = "Quai, Paris",
            latitude = 48.9,
            longitude = 2.35,
            poiCategory = PoiCategory.Radar,
            source = "LufopOpenSpeedCam",
            rawSourceData = mapOf(
                "vma" to "50",
                "type" to "15",
                "id" to "235323",
            ),
        )
        val normalized = RadarDisplayName.normalizePoi(cached)
        assertEquals("osc_radar_235323", normalized.id)
        assertEquals("Radar ville 50", normalized.name)
        assertEquals("50", normalized.rawSourceData?.get("vma"))
        assertEquals("15", normalized.rawSourceData?.get("type"))
    }

    @Test
    fun normalizeLeavesNonRadarUnchanged() {
        val gas = Poi(
            id = "gas_1",
            name = "Station Total",
            address = "Paris",
            latitude = 48.0,
            longitude = 2.0,
            poiCategory = PoiCategory.Gas,
        )
        assertTrue(RadarDisplayName.normalizePoi(gas) === gas)
    }

    @Test
    fun formatFromPoiUsesRawSourceData() {
        val poi = Poi(
            id = "fr_radar_1",
            name = "Zone 110 km/h",
            address = "France",
            latitude = 48.0,
            longitude = 2.0,
            poiCategory = PoiCategory.Radar,
            source = "FranceRadars",
            rawSourceData = mapOf("type" to "ETT", "vma" to "110"),
        )
        assertEquals("Radar autoroute 110", RadarDisplayName.format(poi))
    }
}
