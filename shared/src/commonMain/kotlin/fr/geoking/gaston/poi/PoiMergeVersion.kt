package fr.geoking.gaston.poi

/**
 * Bump when POI match/merge or brand-resolution rules change so Room / memory
 * caches that stored pre-fix payloads are discarded instead of surviving for
 * [PoiCacheTtl.STATION_MS] (1 month).
 *
 * Mirrored by backend ingest `MERGE_VERSION` in `scripts/ingest/lib/merge.mjs`.
 */
object PoiMergeVersion {
    /**
     * Current merge + brand-resolution schema.
     * v3: do not stamp supermarket brands across commercial parks when the
     * nearest shop is farther than [PoiMerger.SUPERMARKET_BRAND_ENRICH_METERS]
     * adjacency (was wrongly branding Super U Talange as Lidl); clear poisoned
     * empty Overpass supermarket-enrich regions that blocked retries for 7 days.
     * v4: never merge Radar/Traffic/Weather with energy stations (within-50 m
     * merges left Gas pins with Radar in extraCategories → leaked in radar-only).
     */
    const val CURRENT: Int = 4

    /** SharedPreferences / ingest_meta key. */
    const val PREFS_KEY: String = "poi_merge_version"
}
