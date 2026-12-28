package fr.geoking.gaston.poi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Live snapshot (2026-12-26) around Maizières-lès-Metz / Talange / Semécourt.
 *
 * Sources (fetched the same day):
 * - Etalab flux instantané v2 (data.economie.gouv.fr) — **marque always null**
 * - GasAPI (gas-api.ovh) — brands Système U (Talange) / Auchan hypermarché (Semécourt)
 * - OSM Lidl supermarket ~173 m from Talange PDV (must not steal brand when GasAPI merged)
 *
 * Snapshots also under `commonTest/resources/live/maizieres_*_2026-12-26.json`.
 */
class MaizieresLiveBrandMergeSnapshotTest {

    @Test
    fun liveDualFeed_talangeAndSemecourt_mergeToGasApiBrands() {
        val merged = PoiMerger.mergePois(etalabPois() + gasApiPois())
        assertEquals(2, merged.size, "Etalab+GasAPI must dedupe to 2 physical stations")

        val talange = merged.single { it.address.contains("Triangle", ignoreCase = true) }
        assertEquals("Super U", BrandRegistry.findBrand(talange.name, talange.brand))
        assertTrue(
            talange.source.orEmpty().contains("GasAPI") &&
                talange.source.orEmpty().contains("DataGouv"),
            "Talange sources: ${talange.source}",
        )

        val semecourt = merged.single { it.address.contains("ROMAINE", ignoreCase = true) }
        assertEquals("Auchan", BrandRegistry.findBrand(semecourt.name, semecourt.brand))
    }

    @Test
    fun liveEtalabAlone_hasNoMarque_supermarketMustNotBrandTalangeAsLidl() {
        // Repro: GasAPI down → unbranded Etalab + nearby Lidl supermarket @ ~173 m.
        // Naive enrich @ 300 m stamped Lidl on Super U Talange.
        val etalabOnly = etalabPois()
        val afterKnown = PoiMerger.enrichKnownBrands(etalabOnly)
        assertTrue(afterKnown.all { PoiMerger.hasNoBrand(it) || it.brand.isNullOrBlank() })

        val enriched = PoiMerger.enrichBrandsFromSupermarkets(afterKnown, osmSupermarkets())
        val talange = enriched.single { it.id == TALANGE_DATAGOUV_ID }
        assertNotEquals(
            "Lidl",
            BrandRegistry.findBrand(talange.name, talange.brand),
            "Lidl supermarket ~173 m away must not brand Super U Talange fuel",
        )
    }

    @Test
    fun liveDualFeedThenSupermarket_preservesSuperUNotLidl() {
        val merged = PoiMerger.mergePois(etalabPois() + gasApiPois())
        val enriched = PoiMerger.enrichBrandsFromSupermarkets(merged, osmSupermarkets())
        val talange = enriched.single { it.address.contains("Triangle", ignoreCase = true) }
        assertEquals("Super U", BrandRegistry.findBrand(talange.name, talange.brand))
    }

    @Test
    fun liveSemecourt_coarseGeom_gasApiSameCoords_mergesAuchan() {
        val etalab = etalabPois().single { it.id == SEMECOURT_DATAGOUV_ID }
        val gas = gasApiPois().single { it.name.contains("COMMERCIAL", ignoreCase = true) }
        assertEquals(etalab.latitude, gas.latitude, 1e-5)
        assertEquals(etalab.longitude, gas.longitude, 1e-5)
        val merged = PoiMerger.mergePois(listOf(etalab, gas)).single()
        assertEquals("Auchan", BrandRegistry.findBrand(merged.name, merged.brand))
    }

    @Test
    fun mergeVersion_bumpedForLiveBrandFix() {
        assertTrue(PoiMergeVersion.CURRENT >= 4)
    }

    private fun etalabPois(): List<Poi> = listOf(
        Poi(
            id = TALANGE_DATAGOUV_ID,
            refId = TALANGE_DATAGOUV_ID,
            name = "Station TALANGE",
            address = "Zone commerciale du Triangle, 57525, Talange",
            postcode = "57525",
            latitude = 49.241211869693,
            longitude = 6.1720329781475,
            brand = null,
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.909, updatedAt = "2026-12-15T05:56:47Z")),
            source = "DataGouvPrixCarburant",
        ),
        Poi(
            id = SEMECOURT_DATAGOUV_ID,
            refId = SEMECOURT_DATAGOUV_ID,
            name = "Station SEMéCOURT",
            address = "VOIE ROMAINE, 57280, SEMéCOURT",
            postcode = "57280",
            latitude = 49.199,
            longitude = 6.15,
            brand = null,
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.944, updatedAt = "2026-12-21T10:53:55Z")),
            source = "DataGouvPrixCarburant",
        ),
    )

    private fun gasApiPois(): List<Poi> = listOf(
        Poi(
            id = "c3b03aba-8489-4cdc-83da-3b3160ae4e0e",
            name = "Super U Talange",
            address = "Zone commerciale du Triangle, 57525, Talange",
            postcode = "57525",
            latitude = 49.241212,
            longitude = 6.172033,
            brand = "Système U",
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.909, updatedAt = "2026-12-15T05:56:47Z")),
            source = "GasAPI",
        ),
        Poi(
            id = "02148f81-9289-4022-ac6e-1709896ac564",
            name = "CENTRE COMMERCIAL",
            address = "VOIE ROMAINE, 57280, SEMéCOURT",
            postcode = "57280",
            latitude = 49.199,
            longitude = 6.15,
            brand = "Auchan hypermarché",
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("Gazole", 1.944, updatedAt = "2026-12-21T10:53:55Z")),
            source = "GasAPI",
        ),
    )

    private fun osmSupermarkets(): List<Poi> = listOf(
        Poi(
            id = "osm:way:134759237",
            name = "Lidl",
            address = "Zone commerciale du Triangle, Talange",
            latitude = 49.24265,
            longitude = 6.1711379,
            brand = "Lidl",
            poiCategory = PoiCategory.Supermarket,
            source = "Overpass",
        ),
        Poi(
            id = "osm:node:5467200318",
            name = "Auchan",
            address = "Parc commercial de Auchan Semécourt",
            latitude = 49.1946182,
            longitude = 6.1465251,
            brand = "Auchan",
            poiCategory = PoiCategory.Supermarket,
            source = "Overpass",
        ),
    )

    companion object {
        const val TALANGE_DATAGOUV_ID = "57525001"
        const val SEMECOURT_DATAGOUV_ID = "57280001"
    }
}
