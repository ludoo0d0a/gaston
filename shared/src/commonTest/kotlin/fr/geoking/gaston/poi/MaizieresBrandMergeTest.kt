package fr.geoking.gaston.poi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Maizières-lès-Metz / Talange (57280) fixtures: FR Auto mode loads **both**
 * Etalab (DataGouvPrixCarburant) and GasAPI for the same PDV with different ids
 * (numeric vs UUID). Brand/logo and dedupe must survive that dual feed.
 *
 * Coordinates are realistic local fixtures (not live API snapshots).
 */
class MaizieresBrandMergeTest {

    @Test
    fun lidlTalange_etalabGenericPlusGasApiBrand_bothWithPrices_mergesToLidl() {
        // ~90 m apart — beyond unconditional 50 m, within dual-feed window.
        val etalab = Poi(
            id = LIDL_TALANGE_DATAGOUV_ID,
            refId = LIDL_TALANGE_DATAGOUV_ID,
            name = "Station TALANGE",
            address = "RUE DE LA GARE, 57525, TALANGE",
            latitude = LIDL_TALANGE_LAT,
            longitude = LIDL_TALANGE_LON,
            brand = "Route", // historical fake brand from pop=R — must not block merge
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.65, updatedAt = "2099-01-01T10:00:00Z")),
            source = "DataGouvPrixCarburant",
        )
        val gasApi = Poi(
            id = LIDL_TALANGE_GASAPI_UUID,
            name = "Lidl",
            address = "Rue de la Gare, 57525 Talange",
            latitude = LIDL_TALANGE_LAT + 0.0008, // ~89 m north
            longitude = LIDL_TALANGE_LON,
            brand = "Lidl",
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.649, updatedAt = "2099-01-01T10:05:00Z")),
            source = "GasAPI",
        )

        val merged = PoiMerger.mergePois(listOf(etalab, gasApi))
        assertEquals(1, merged.size, "Etalab + GasAPI Lidl Talange must dedupe")
        val poi = merged.single()
        assertEquals("Lidl", BrandRegistry.findBrand(poi.name, poi.brand))
        assertTrue(poi.fuelPrices?.any { it.fuelName == "Gazole" } == true)
        val sources = assertNotNull(poi.source)
        assertTrue(sources.contains("DataGouvPrixCarburant") || sources.contains("GasAPI"))
    }

    @Test
    fun maizieresMap_coarseDataGouvPlusAccurateGasApi_sameAddress_merges() {
        // Coarse DataGouv geom ~500 m from accurate GasAPI — still same Voie Romaine PDV.
        val coarse = Poi(
            id = SEMECOURT_DATAGOUV_ID,
            refId = SEMECOURT_DATAGOUV_ID,
            name = "Station SEMéCOURT",
            address = "VOIE ROMAINE, 57280, SEMéCOURT",
            postcode = "57280",
            latitude = SEMECOURT_COARSE_LAT,
            longitude = SEMECOURT_COARSE_LON,
            brand = null,
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.70)),
            source = "DataGouvPrixCarburant",
        )
        val accurate = Poi(
            id = "gasapi-semecourt-uuid",
            name = "Auchan",
            address = "Voie Romaine, 57280 Semécourt",
            postcode = "57280",
            latitude = SEMECOURT_ACCURATE_LAT,
            longitude = SEMECOURT_ACCURATE_LON,
            brand = "Auchan",
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.699)),
            source = "GasAPI",
        )

        val merged = PoiMerger.mergePois(listOf(coarse, accurate))
        assertEquals(1, merged.size, "Coarse Etalab + accurate GasAPI same address must merge")
        assertEquals("Auchan", BrandRegistry.findBrand(merged.single().name, merged.single().brand))
        // Prefer branded / GasAPI-quality coords when available
        assertEquals(SEMECOURT_ACCURATE_LAT, merged.single().latitude, 1e-5)
        assertEquals(SEMECOURT_ACCURATE_LON, merged.single().longitude, 1e-5)
    }

    @Test
    fun maizieresMap_twoDistinctStationsWithin300m_differentBrands_staySeparate() {
        val lidl = Poi(
            id = "lidl",
            name = "Lidl",
            address = "Rue A, 57280",
            latitude = MAIZIERES_LAT,
            longitude = MAIZIERES_LON,
            brand = "Lidl",
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.60)),
            source = "GasAPI",
        )
        val total = Poi(
            id = "total",
            name = "Total Access",
            address = "Rue B, 57280",
            latitude = MAIZIERES_LAT + 0.0015, // ~167 m
            longitude = MAIZIERES_LON,
            brand = "Total",
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.72)),
            source = "GasAPI",
        )
        assertEquals(2, PoiMerger.mergePois(listOf(lidl, total)).size)
    }

    @Test
    fun enrichKnownBrands_clearsRouteFakeBrandWhenNameHasLidl() {
        val poi = Poi(
            id = "x",
            name = "Lidl Talange",
            address = "",
            latitude = LIDL_TALANGE_LAT,
            longitude = LIDL_TALANGE_LON,
            brand = "Route",
            poiCategory = PoiCategory.Gas,
        )
        val enriched = PoiMerger.enrichKnownBrands(listOf(poi)).single()
        assertEquals("Lidl", enriched.brand)
    }

    @Test
    fun rematchCachedPois_dedupesStaleRoomDuplicatesAfterRuleBump() {
        // Simulates Room rows written before dual-feed merge existed.
        val stale = listOf(
            Poi(
                id = LIDL_TALANGE_DATAGOUV_ID,
                name = "Station TALANGE",
                address = "RUE DE LA GARE, 57525, TALANGE",
                latitude = LIDL_TALANGE_LAT,
                longitude = LIDL_TALANGE_LON,
                brand = "Route",
                poiCategory = PoiCategory.Gas,
                fuelPrices = listOf(FuelPrice("Gazole", 1.65)),
                source = "DataGouvPrixCarburant",
            ),
            Poi(
                id = LIDL_TALANGE_GASAPI_UUID,
                name = "Lidl",
                address = "Rue de la Gare, 57525 Talange",
                latitude = LIDL_TALANGE_LAT + 0.0008,
                longitude = LIDL_TALANGE_LON,
                brand = "Lidl",
                poiCategory = PoiCategory.Gas,
                fuelPrices = listOf(FuelPrice("Gazole", 1.649)),
                source = "GasAPI",
            ),
        )
        val rematched = PoiMerger.rematchPois(stale)
        assertEquals(1, rematched.size)
        assertEquals("Lidl", BrandRegistry.findBrand(rematched.single().name, rematched.single().brand))
    }

    @Test
    fun mergeVersion_isPositiveAndDocumented() {
        assertTrue(PoiMergeVersion.CURRENT >= 2)
        assertEquals("poi_merge_version", PoiMergeVersion.PREFS_KEY)
    }

    companion object {
        const val MAIZIERES_LAT = 49.212
        const val MAIZIERES_LON = 6.162

        /** Lidl fuel Talange — fixture near Maizières-lès-Metz commercial strip. */
        const val LIDL_TALANGE_LAT = 49.2372
        const val LIDL_TALANGE_LON = 6.1751
        const val LIDL_TALANGE_DATAGOUV_ID = "57525003"
        const val LIDL_TALANGE_GASAPI_UUID = "a1b2c3d4-lidl-talange-0001"

        const val SEMECOURT_DATAGOUV_ID = "57280001"
        const val SEMECOURT_COARSE_LAT = 49.199
        const val SEMECOURT_COARSE_LON = 6.15
        const val SEMECOURT_ACCURATE_LAT = 49.1947746
        const val SEMECOURT_ACCURATE_LON = 6.1464533
    }
}
