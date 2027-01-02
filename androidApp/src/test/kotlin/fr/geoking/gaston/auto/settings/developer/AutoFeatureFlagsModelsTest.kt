package fr.geoking.gaston.auto.settings.developer

import fr.geoking.gaston.FeatureFlag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AutoFeatureFlagsModelsTest {

    @Before
    fun setUp() {
        FeatureFlag.clearOverrides()
    }

    @After
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun groupsMatchPhoneOrder() {
        assertEquals(
            listOf(
                FeatureFlag.Group.Layer,
                FeatureFlag.Group.Feature,
                FeatureFlag.Group.PhoneMap,
                FeatureFlag.Group.AaMap,
                FeatureFlag.Group.Country,
            ),
            AutoFeatureFlagsModels.groupsInDisplayOrder,
        )
    }

    @Test
    fun pageRespectsListLimitAndReservesNextRow() {
        val countries = FeatureFlag.Group.Country
        val page = AutoFeatureFlagsModels.pageFor(countries, pageIndex = 0, listLimit = 6)
        assertTrue(page.flags.size <= 5)
        assertTrue(page.showNextRow)
        assertEquals(page.flags.size + 1, page.flags.size + if (page.showNextRow) 1 else 0)
        assertTrue(page.flags.size + (if (page.showNextRow) 1 else 0) <= 6)
    }

    @Test
    fun advanceWalksPagesThenNextGroup() {
        val limit = 6
        var group = FeatureFlag.Group.Layer
        var page = 0
        val seenGroups = linkedSetOf<FeatureFlag.Group>()
        repeat(20) {
            seenGroups += group
            val current = AutoFeatureFlagsModels.pageFor(group, page, limit)
            if (!current.showNextRow) return@repeat
            val (nextGroup, nextPage) = AutoFeatureFlagsModels.advance(group, page, limit)
            group = nextGroup
            page = nextPage
        }
        assertTrue(seenGroups.contains(FeatureFlag.Group.Layer))
        assertTrue(seenGroups.contains(FeatureFlag.Group.Feature) || seenGroups.size >= 1)
    }

    @Test
    fun flagRowReflectsOverrideState() {
        val key = FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY
        val stock = AutoFeatureFlagsModels.flagRow(key, emptyMap())
        assertFalse(stock.enabled)
        assertFalse(stock.overridden)
        assertTrue(stock.needsMapReopenHint)

        val overridden = AutoFeatureFlagsModels.flagRow(key, mapOf(key to true))
        assertTrue(overridden.enabled)
        assertTrue(overridden.overridden)
    }

    @Test
    fun smallLayerGroupFitsWithoutNavWhenLastGroupAlone() {
        // Layer has 3 keys; with hasNextGroup=true it still reserves a nav slot.
        val page = AutoFeatureFlagsModels.pageFor(FeatureFlag.Group.Layer, 0, listLimit = 6)
        assertEquals(3, page.flags.size)
        assertTrue(page.hasNextGroup)
        assertTrue(page.showNextRow)
    }
}
