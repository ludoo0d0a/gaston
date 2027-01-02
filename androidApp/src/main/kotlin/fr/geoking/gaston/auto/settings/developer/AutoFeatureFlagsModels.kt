package fr.geoking.gaston.auto.settings.developer

import fr.geoking.gaston.FeatureFlag

/**
 * Pure helpers for the Android Auto Feature flags screens (paging + row specs).
 * Kept free of Car App types so JVM unit tests can cover list limits without a host.
 */
object AutoFeatureFlagsModels {

    /** Same group order as the phone Feature flags screen. */
    val groupsInDisplayOrder: List<FeatureFlag.Group> = listOf(
        FeatureFlag.Group.Layer,
        FeatureFlag.Group.Feature,
        FeatureFlag.Group.PhoneMap,
        FeatureFlag.Group.AaMap,
        FeatureFlag.Group.Country,
    )

    data class FlagRow(
        val key: FeatureFlag.Key,
        val enabled: Boolean,
        val overridden: Boolean,
        /** True when toggling this flag may need the AA map screen to be reopened. */
        val needsMapReopenHint: Boolean,
    )

    data class GroupPage(
        val group: FeatureFlag.Group,
        val groupIndex: Int,
        val groupCount: Int,
        val pageIndex: Int,
        val pageCount: Int,
        val flags: List<FlagRow>,
        val hasNextPage: Boolean,
        val hasNextGroup: Boolean,
    ) {
        /** Whether the screen should append a next-page / next-group row. */
        val showNextRow: Boolean get() = hasNextPage || hasNextGroup
    }

    fun keysForGroup(group: FeatureFlag.Group): List<FeatureFlag.Key> =
        FeatureFlag.Key.entries.filter { it.group == group }

    fun flagRow(
        key: FeatureFlag.Key,
        overrides: Map<FeatureFlag.Key, Boolean> = FeatureFlag.overrides.value,
    ): FlagRow {
        val enabled = overrides[key] ?: key.default
        val overridden = key in overrides
        return FlagRow(
            key = key,
            enabled = enabled,
            overridden = overridden,
            needsMapReopenHint = key.group == FeatureFlag.Group.AaMap,
        )
    }

    /**
     * One page of flag rows for [group], sized so flags + optional next-row ≤ [listLimit].
     *
     * Reserves the last list slot for navigation whenever more flags remain in this group
     * or another group follows.
     */
    fun pageFor(
        group: FeatureFlag.Group,
        pageIndex: Int,
        listLimit: Int,
        overrides: Map<FeatureFlag.Key, Boolean> = FeatureFlag.overrides.value,
        groups: List<FeatureFlag.Group> = groupsInDisplayOrder,
    ): GroupPage {
        require(listLimit >= 1) { "listLimit must be >= 1" }
        val groupIndex = groups.indexOf(group).let { if (it < 0) 0 else it }
        val keys = keysForGroup(group)
        val hasNextGroup = groupIndex < groups.lastIndex

        // Max flags that fit if we must keep a nav slot.
        val maxFlagsWithNav = (listLimit - 1).coerceAtLeast(1)
        // If everything fits in one screen with no further group, use the full limit.
        val fitsWithoutNav = keys.size <= listLimit && !hasNextGroup
        val pageSize = if (fitsWithoutNav) listLimit else maxFlagsWithNav

        val pageCount = if (keys.isEmpty()) 1 else ((keys.size + pageSize - 1) / pageSize)
        val safePage = pageIndex.coerceIn(0, pageCount - 1)
        val slice = keys.drop(safePage * pageSize).take(pageSize)
        val hasNextPage = safePage < pageCount - 1

        return GroupPage(
            group = group,
            groupIndex = groupIndex,
            groupCount = groups.size,
            pageIndex = safePage,
            pageCount = pageCount,
            flags = slice.map { flagRow(it, overrides) },
            hasNextPage = hasNextPage,
            hasNextGroup = !hasNextPage && hasNextGroup,
        )
    }

    /** Advance to the next page, or the first page of the next group (wraps to start). */
    fun advance(
        group: FeatureFlag.Group,
        pageIndex: Int,
        listLimit: Int,
        groups: List<FeatureFlag.Group> = groupsInDisplayOrder,
    ): Pair<FeatureFlag.Group, Int> {
        val page = pageFor(group, pageIndex, listLimit, groups = groups)
        return when {
            page.hasNextPage -> group to (page.pageIndex + 1)
            page.hasNextGroup -> groups[page.groupIndex + 1] to 0
            else -> groups.first() to 0
        }
    }

    fun shortLabel(key: FeatureFlag.Key): String {
        key.countryCode?.let { return it }
        return when (key) {
            FeatureFlag.Key.CLOUDFLARE_FUEL_FR_API -> "Fuel FR Cloudflare"
            FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES -> "IRVE FR Cloudflare"
            FeatureFlag.Key.AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY -> "AA MapLibre VD"
            FeatureFlag.Key.AA_MAP_MAPLIBRE_SNAPSHOTTER -> "AA MapLibre Snap"
            FeatureFlag.Key.AA_MAP_MAPLIBRE_EGL_DIRECT -> "AA MapLibre EGL"
            FeatureFlag.Key.AA_MAP_MAPSFORGE -> "AA Mapsforge"
            FeatureFlag.Key.AA_MAP_NATIVE -> "AA Google"
            FeatureFlag.Key.AA_MAP_RASTER -> "AA Raster"
            FeatureFlag.Key.AA_MAP_MAPBOX -> "AA Mapbox"
            FeatureFlag.Key.PHONE_MAP_GOOGLE -> "Phone Google"
            FeatureFlag.Key.PHONE_MAP_MAPLIBRE -> "Phone MapLibre"
            FeatureFlag.Key.PHONE_MAP_RASTER -> "Phone Raster"
            FeatureFlag.Key.PHONE_MAP_MAPSFORGE -> "Phone Mapsforge"
            FeatureFlag.Key.PRICE_ESTIMATION -> "Price estimation"
            FeatureFlag.Key.RADAR_DEBUG -> "Radar debug"
            else -> key.name
                .lowercase()
                .split('_')
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
        }
    }
}
