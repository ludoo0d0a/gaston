package fr.geoking.gaston.poi

/**
 * Bump when POI match/merge or brand-resolution rules change so Room / memory
 * caches that stored pre-fix payloads are discarded instead of surviving for
 * [PoiCacheTtl.STATION_MS] (1 month).
 *
 * Mirrored by backend ingest `MERGE_VERSION` in `scripts/ingest/lib/merge.mjs`.
 */
object PoiMergeVersion {
    /** Current merge + brand-resolution schema. */
    const val CURRENT: Int = 2

    /** SharedPreferences / ingest_meta key. */
    const val PREFS_KEY: String = "poi_merge_version"
}
