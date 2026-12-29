package fr.geoking.gaston.aac

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CorridorEnrichAttemptPolicyTest {

    @Test
    fun confirmedEmpty_blocksUntilTtlThenAllowsRetry() {
        val t0 = 1_000_000L
        val empty = CorridorEnrichAttemptPolicy.recordEmpty(t0)
        assertTrue(CorridorEnrichAttemptPolicy.isBlocked(empty, t0))
        assertTrue(
            CorridorEnrichAttemptPolicy.isBlocked(
                empty,
                t0 + CorridorEnrichAttemptPolicy.EMPTY_TTL_MS - 1,
            ),
        )
        assertFalse(
            CorridorEnrichAttemptPolicy.isBlocked(
                empty,
                t0 + CorridorEnrichAttemptPolicy.EMPTY_TTL_MS,
            ),
            "after TTL, empty areas may be re-checked",
        )
    }

    @Test
    fun failed_blocksBrieflyThenRetriesWhileNearby() {
        val t0 = 2_000_000L
        val failed = CorridorEnrichAttemptPolicy.recordFailed(t0)
        assertTrue(CorridorEnrichAttemptPolicy.isBlocked(failed, t0 + 1_000L))
        assertFalse(
            CorridorEnrichAttemptPolicy.isBlocked(
                failed,
                t0 + CorridorEnrichAttemptPolicy.FAILURE_RETRY_MS,
            ),
            "failed loads must become eligible again at a paced interval",
        )
    }

    @Test
    fun nullAttempt_neverBlocks() {
        assertFalse(CorridorEnrichAttemptPolicy.isBlocked(null, 0L))
    }
}
