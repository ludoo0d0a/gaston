package fr.geoking.gaston.aac

/**
 * Incremental merge for [DangerZoneRepository]'s in-memory zone cache (GAS-24).
 *
 * Map corridors and alert geometry must not blink when the vehicle / camera moves enough
 * to refresh the primary radar feed: keep stable ids, preserve already-fetched approaches
 * and corridor rings, retain zones still inside the new radius that a capped feed dropped,
 * and never erase the cache on an empty / failed incoming payload.
 */
object DangerZoneCacheMerge {

    /**
     * Merges [incoming] into [previous] around ([latitude], [longitude]) with [radiusKm].
     *
     * - Empty [incoming] → [previous] unchanged (failed / cancelled / empty load).
     * - Matching ids → keep [incoming] fields but copy corridor / approach enrichments from
     *   [previous] when the fresh zone has none yet.
     * - Previous zones still inside the radius and missing from [incoming] are retained
     *   (Lufop / tile feeds are capped; a center shift must not drop in-range radars).
     * - Zones outside the radius are dropped so memory stays bounded.
     */
    fun merge(
        previous: List<DangerZone>,
        incoming: List<DangerZone>,
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
    ): List<DangerZone> {
        if (incoming.isEmpty()) return previous

        val prevById = previous.associateBy { it.id }
        val merged = LinkedHashMap<String, DangerZone>(previous.size + incoming.size)

        for (fresh in incoming) {
            val prev = prevById[fresh.id]
            merged[fresh.id] = if (prev != null) preserveEnrichment(prev, fresh) else fresh
        }

        val retainMeters = radiusKm * 1000.0
        for (prev in previous) {
            if (prev.id in merged) continue
            if (prev.distanceMetersFrom(latitude, longitude) <= retainMeters + prev.radiusMeters) {
                merged[prev.id] = prev
            }
        }

        return merged.values.toList()
    }

    /**
     * Copies road-corridor / approach state from [previous] onto [fresh] when the refresh
     * has not yet re-fetched them. Direction fields prefer fresh when present.
     */
    fun preserveEnrichment(previous: DangerZone, fresh: DangerZone): DangerZone {
        val keepCorridor = fresh.corridorRings.isEmpty() && previous.corridorRings.isNotEmpty()
        val keepPaths = fresh.approachPaths.isEmpty() && previous.approachPaths.isNotEmpty()
        if (!keepCorridor && !keepPaths) {
            return fresh
        }
        return fresh.copy(
            corridorRings = if (keepCorridor) previous.corridorRings else fresh.corridorRings,
            corridorIsSynthetic = if (keepCorridor) previous.corridorIsSynthetic else fresh.corridorIsSynthetic,
            approachPaths = if (keepPaths) previous.approachPaths else fresh.approachPaths,
            monitoredBearingDegrees = fresh.monitoredBearingDegrees ?: previous.monitoredBearingDegrees,
            monitoredBidirectional = if (fresh.monitoredBearingDegrees != null) {
                fresh.monitoredBidirectional
            } else {
                previous.monitoredBidirectional
            },
            directionConfidence = if (fresh.directionConfidence != DirectionConfidence.None) {
                fresh.directionConfidence
            } else {
                previous.directionConfidence
            },
        )
    }
}
