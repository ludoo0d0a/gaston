package fr.geoking.gaston.aac

/**
 * Who gets a corridor enrich attempt (GAS-39).
 *
 * The phone / AA map draws corridors for every speed-control zone inside the **map query
 * radius** (same circle as [fr.geoking.gaston.radar.RadarCorridorStore] /
 * [DangerZoneRepository.roadCorridorRingsNear]). Enrich must use that same radius —
 * not `zone.radiusMeters + pad`, which left urban (VMA ≤50 → 300 m alert) radars beyond
 * ~3.3 km of the camera without corridors while their pins stayed visible.
 *
 * The AAC alert loop still uses the tight per-zone prefetch so a 100 km collect does not
 * enrich every radar in France on each tick.
 */
object CorridorEnrichEligibility {
    /** Alert-path pad beyond [DangerZone.radiusMeters] (historical GAS-24 behaviour). */
    const val AAC_PREFETCH_PAD_METERS = 3_000.0

    /** AAC: a few zones per tick — alert loop does not need the whole viewport. */
    const val AAC_ENRICH_PER_CALL = 3

    /**
     * Map: one Worker tile fetch already returns approaches for the whole query circle —
     * attach corridors to every in-range radar in that pass (avoid “only 2 of 12” until
     * the next 20 s throttle).
     */
    const val MAP_ENRICH_PER_CALL = 48

    /**
     * Max distance from the query center at which a zone may be enriched.
     *
     * @param mapQueryRadiusMeters when non-null (map overlay path), use this fixed radius;
     *   when null (AAC), use [zoneRadiusMeters] + [AAC_PREFETCH_PAD_METERS].
     */
    fun maxDistanceMeters(
        zoneRadiusMeters: Double,
        mapQueryRadiusMeters: Double?,
    ): Double =
        if (mapQueryRadiusMeters != null && mapQueryRadiusMeters > 0.0) {
            mapQueryRadiusMeters
        } else {
            zoneRadiusMeters + AAC_PREFETCH_PAD_METERS
        }

    fun isInRange(
        distanceMeters: Double,
        zoneRadiusMeters: Double,
        mapQueryRadiusMeters: Double?,
    ): Boolean =
        distanceMeters <= maxDistanceMeters(zoneRadiusMeters, mapQueryRadiusMeters)
}
