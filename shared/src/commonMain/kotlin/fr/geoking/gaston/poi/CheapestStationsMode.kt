package fr.geoking.gaston.poi

/**
 * Search-energy scope for cheapest FAB modes.
 * Kept in shared so mode compatibility does not depend on Android UI types.
 */
enum class CheapestEnergyScope {
    Fuel,
    Electric,
    Other,
}

/**
 * Phone-map cheapest FAB modes ("stations les moins chères").
 *
 * - [tapCycleModes]: short-tap cycle (Fuel only)
 * - [plusModes]: "Plus" submenu only (never in the short-tap cycle)
 *
 * Callers must reset incompatible modes when leaving Fuel / Electric / Other.
 */
enum class CheapestStationsMode {
    OFF,

    // —— Tap-cycle (Fuel) ——
    TOP_6,
    TOP_15,
    TOP_10_UNDER_10_MIN,
    TOP_10_UNDER_5_MIN,

    // —— Plus submenu ——
    /** Rank by 50 L fill-up + round-trip drive fuel cost. */
    BEST_REAL_COST,
    /** Stations in a forward cone along current heading. */
    AHEAD_ON_ROUTE,
    /** 24/7 / automated stations. */
    OPEN_24H,
    /** Non-highway stations. */
    OFF_HIGHWAY,
    /** In-stock + price updated within 48 h. */
    FRESH_IN_STOCK,
    /** Electric: ≥100 kW with ≥2 free connectors. */
    EV_FAST_AVAILABLE,
    /** Cheapest among preferred brands. */
    MY_BRANDS;

    val isActive: Boolean
        get() = this != OFF

    val isPlusMode: Boolean
        get() = this in plusModes

    val isTapCycleMode: Boolean
        get() = this in tapCycleModes

    /** Energy scope this mode belongs to. */
    val energyScope: CheapestEnergyScope
        get() = when (this) {
            OFF -> CheapestEnergyScope.Other // compatible with any; see [isCompatibleWith]
            EV_FAST_AVAILABLE -> CheapestEnergyScope.Electric
            else -> CheapestEnergyScope.Fuel
        }

    fun isCompatibleWith(scope: CheapestEnergyScope): Boolean = when (this) {
        OFF -> true
        EV_FAST_AVAILABLE -> scope == CheapestEnergyScope.Electric
        else -> scope == CheapestEnergyScope.Fuel
    }

    /** Station-count badge inside the FAB (base time/count modes). */
    val stationCountBadge: String?
        get() = when (this) {
            TOP_6 -> "6"
            TOP_15 -> "15"
            TOP_10_UNDER_10_MIN, TOP_10_UNDER_5_MIN -> "10"
            BEST_REAL_COST, AHEAD_ON_ROUTE, OPEN_24H, OFF_HIGHWAY,
            FRESH_IN_STOCK, MY_BRANDS -> null
            EV_FAST_AVAILABLE -> null
            OFF -> null
        }

    /** Travel-time badge (e.g. "10m") for time-capped base modes. */
    val travelTimeBadge: String?
        get() = when (this) {
            TOP_10_UNDER_10_MIN -> "10m"
            TOP_10_UNDER_5_MIN -> "5m"
            else -> null
        }

    /**
     * Compact Plus / smart indicator inside the FAB (ASCII-safe).
     * Shown when a Plus mode is active so the FAB state is readable at a glance.
     */
    val smartBadge: String?
        get() = when (this) {
            BEST_REAL_COST -> "€"
            AHEAD_ON_ROUTE -> "↗"
            OPEN_24H -> "24"
            OFF_HIGHWAY -> "H"
            FRESH_IN_STOCK -> "ok"
            EV_FAST_AVAILABLE -> "⚡"
            MY_BRANDS -> "★"
            else -> null
        }

    val stationLimit: Int?
        get() = when (this) {
            TOP_6 -> 6
            TOP_15 -> 15
            TOP_10_UNDER_10_MIN, TOP_10_UNDER_5_MIN -> 10
            BEST_REAL_COST, AHEAD_ON_ROUTE, OPEN_24H, OFF_HIGHWAY,
            FRESH_IN_STOCK, MY_BRANDS -> DEFAULT_SMART_LIMIT
            EV_FAST_AVAILABLE -> DEFAULT_SMART_LIMIT
            OFF -> null
        }

    val maxDriveMinutes: Int?
        get() = when (this) {
            TOP_10_UNDER_10_MIN -> 10
            TOP_10_UNDER_5_MIN -> 5
            else -> null
        }

    /**
     * Short-tap transition.
     * - Fuel base cycle: OFF → 6 → 15 → 10(<10) → 10(<5) → OFF
     * - Fuel Plus active → [TOP_6] (re-enters the clean cycle)
     * - Electric: OFF ↔ [EV_FAST_AVAILABLE]
     * - Other: always [OFF]
     */
    fun nextOnTap(scope: CheapestEnergyScope): CheapestStationsMode = when (scope) {
        CheapestEnergyScope.Other -> OFF
        CheapestEnergyScope.Electric -> when (this) {
            EV_FAST_AVAILABLE -> OFF
            else -> EV_FAST_AVAILABLE
        }
        CheapestEnergyScope.Fuel -> when (this) {
            OFF -> TOP_6
            TOP_6 -> TOP_15
            TOP_15 -> TOP_10_UNDER_10_MIN
            TOP_10_UNDER_10_MIN -> TOP_10_UNDER_5_MIN
            TOP_10_UNDER_5_MIN -> OFF
            // Plus → re-enter cycle at 6
            else -> TOP_6
        }
    }

    companion object {
        const val DEFAULT_SMART_LIMIT = 15
        const val DEFAULT_FILL_LITERS = 50.0
        const val DEFAULT_CONSUMPTION_L_PER_100KM = 7.0
        const val FRESH_PRICE_MAX_HOURS = 48
        const val EV_MIN_POWER_KW = 100.0
        const val EV_MIN_AVAILABLE_CONNECTORS = 2
        const val FORWARD_CONE_HALF_ANGLE_DEG = 55.0

        /** Modes cycled by short tap in Fuel scope. */
        val tapCycleModes: List<CheapestStationsMode> = listOf(
            OFF,
            TOP_6,
            TOP_15,
            TOP_10_UNDER_10_MIN,
            TOP_10_UNDER_5_MIN,
        )

        /** Modes listed only under the FAB "Plus" submenu. */
        val plusModes: List<CheapestStationsMode> = listOf(
            BEST_REAL_COST,
            AHEAD_ON_ROUTE,
            OPEN_24H,
            OFF_HIGHWAY,
            FRESH_IN_STOCK,
            EV_FAST_AVAILABLE,
            MY_BRANDS,
        )

        /** Plus modes visible for a given energy scope. */
        fun plusModesFor(scope: CheapestEnergyScope): List<CheapestStationsMode> =
            plusModes.filter { it.isCompatibleWith(scope) }

        /** Root menu modes (tap-cycle entries) for a given scope. */
        fun rootMenuModesFor(scope: CheapestEnergyScope): List<CheapestStationsMode> =
            when (scope) {
                CheapestEnergyScope.Fuel -> tapCycleModes
                CheapestEnergyScope.Electric -> listOf(OFF, EV_FAST_AVAILABLE)
                CheapestEnergyScope.Other -> listOf(OFF)
            }
    }
}
