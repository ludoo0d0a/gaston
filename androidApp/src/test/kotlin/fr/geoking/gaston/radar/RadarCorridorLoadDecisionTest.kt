package fr.geoking.gaston.radar

import org.junit.Assert.assertEquals
import org.junit.Test

class RadarCorridorLoadDecisionTest {

    @Test
    fun cachedRingsPlusFetchError_keepsRetry() {
        assertEquals(
            RadarCorridorLoadDecision.Action.FailureKeepRingsAndRetry,
            RadarCorridorLoadDecision.decide(ringCount = 3, fetchError = "connection timeout"),
        )
    }

    @Test
    fun emptyRingsPlusFetchError_retriesEmpty() {
        assertEquals(
            RadarCorridorLoadDecision.Action.FailureEmptyAndRetry,
            RadarCorridorLoadDecision.decide(ringCount = 0, fetchError = "HTTP 503"),
        )
    }

    @Test
    fun ringsWithoutError_success() {
        assertEquals(
            RadarCorridorLoadDecision.Action.SuccessWithRings,
            RadarCorridorLoadDecision.decide(ringCount = 2, fetchError = null),
        )
    }

    @Test
    fun emptyWithoutError_successEmpty() {
        assertEquals(
            RadarCorridorLoadDecision.Action.SuccessEmpty,
            RadarCorridorLoadDecision.decide(ringCount = 0, fetchError = null),
        )
        assertEquals(
            RadarCorridorLoadDecision.Action.SuccessEmpty,
            RadarCorridorLoadDecision.decide(ringCount = 0, fetchError = "  "),
        )
    }
}
