package fr.geoking.gaston.radar

import fr.geoking.gaston.road.RoadGeometryFailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarCorridorTypedFailureTest {

    @Test
    fun classify_usesTypedKindOverAmbiguousDetail() {
        assertEquals(
            CorridorUnavailableReason.MalformedKey,
            RadarCorridorUnavailableUi.classifyFailure(
                detail = "Header value contains illegal characters",
                kind = RoadGeometryFailureKind.MalformedKey,
            ),
        )
        assertEquals(
            CorridorUnavailableReason.Unauthorized,
            RadarCorridorUnavailableUi.classifyFailure(
                detail = "manifest: HTTP 401: unauthorized",
                kind = RoadGeometryFailureKind.Unauthorized,
            ),
        )
        assertEquals(
            CorridorUnavailableReason.Unconfigured,
            RadarCorridorUnavailableUi.classifyFailure(
                detail = "tiles_api_unconfigured",
                kind = RoadGeometryFailureKind.Unconfigured,
            ),
        )
    }

    @Test
    fun retryPolicy_malformedKeyIsPermanent() {
        val policy = RadarCorridorRetryPolicy()
        assertEquals(
            RadarCorridorRetryPolicy.Kind.Permanent,
            policy.classify("api_key_malformed", RoadGeometryFailureKind.MalformedKey),
        )
        val delay = policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Permanent,
            "api_key_malformed",
            lat = 48.0,
            lon = 2.0,
        )
        assertEquals(RadarCorridorRetryPolicy.NO_AUTO_RETRY, delay)
        assertTrue(policy.isPermanentStop())
    }

    @Test
    fun debugReasonFr_malformedKeyIsClearFrenchWithoutSecret() {
        val secret = "super-secret-do-not-leak"
        val text = RadarCorridorUnavailableUi.debugReasonFr(
            RadarCorridorAvailability(
                unavailable = true,
                reason = CorridorUnavailableReason.MalformedKey,
                detail = "Header value 'Bearer $secret' contains illegal characters",
            ),
        )
        assertTrue(text.contains("malform", ignoreCase = true) || text.contains("illégal", ignoreCase = true) ||
            text.contains("caractère", ignoreCase = true))
        assertFalse(text.contains(secret))
    }

    @Test
    fun debugReasonFr_unauthorizedMentions401() {
        val text = RadarCorridorUnavailableUi.debugReasonFr(
            RadarCorridorAvailability(
                unavailable = true,
                reason = CorridorUnavailableReason.Unauthorized,
                detail = "manifest: HTTP 401",
            ),
        )
        assertTrue(text.contains("401") || text.contains("refus"))
    }
}
