package fr.geoking.gaston.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarCorridorUnavailableUiTest {

    @Test
    fun hintOnlyWhenAmenityOnEmptyRingsAndUnavailable() {
        val unavailable = RadarCorridorAvailability(
            unavailable = true,
            reason = CorridorUnavailableReason.Unconfigured,
            detail = "tiles_api_unconfigured",
        )
        assertTrue(
            RadarCorridorUnavailableUi.shouldShowHint(
                drawCorridors = true,
                availability = unavailable,
                ringCount = 0,
            ),
        )
        assertFalse(
            RadarCorridorUnavailableUi.shouldShowHint(
                drawCorridors = false,
                availability = unavailable,
                ringCount = 0,
            ),
        )
        assertFalse(
            RadarCorridorUnavailableUi.shouldShowHint(
                drawCorridors = true,
                availability = unavailable,
                ringCount = 2,
            ),
        )
        assertFalse(
            RadarCorridorUnavailableUi.shouldShowHint(
                drawCorridors = true,
                availability = RadarCorridorAvailability(),
                ringCount = 0,
            ),
        )
    }

    @Test
    fun debugReasonMentionsMissingKey() {
        val text = RadarCorridorUnavailableUi.debugReasonFr(
            RadarCorridorAvailability(
                unavailable = true,
                reason = CorridorUnavailableReason.Unconfigured,
                detail = "tiles_api_unconfigured",
            ),
        )
        assertTrue(text.contains("GASTON_API_KEY"))
        assertTrue(text.contains("tiles_api_unconfigured"))
    }

    @Test
    fun debugReasonEmptyWhenAvailable() {
        assertEquals("", RadarCorridorUnavailableUi.debugReasonFr(RadarCorridorAvailability()))
    }

    @Test
    fun debugReasonMalformedKeyIsFrenchAndRedactsSecret() {
        val secret = "leaked-secret-value"
        val text = RadarCorridorUnavailableUi.debugReasonFr(
            RadarCorridorAvailability(
                unavailable = true,
                reason = CorridorUnavailableReason.MalformedKey,
                detail = "Header value 'Bearer $secret' contains illegal characters",
            ),
        )
        assertTrue(text.contains("malform", ignoreCase = true) || text.contains("illégal", ignoreCase = true))
        assertTrue(!text.contains(secret))
    }
}
