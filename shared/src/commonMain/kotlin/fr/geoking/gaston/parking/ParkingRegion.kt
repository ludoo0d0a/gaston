package fr.geoking.gaston.parking

import fr.geoking.gaston.shared.location.haversineKm

data class SubBox(
    val latMin: Double,
    val latMax: Double,
    val lonMin: Double,
    val lonMax: Double
) {
    fun contains(lat: Double, lon: Double): Boolean =
        lat in latMin..latMax && lon in lonMin..lonMax

    fun distanceToKm(lat: Double, lon: Double): Double {
        val closestLat = lat.coerceIn(latMin, latMax)
        val closestLon = lon.coerceIn(lonMin, lonMax)
        return haversineKm(lat, lon, closestLat, closestLon)
    }
}

/**
 * Geographic region (country-level) for parking APIs. Used by [ParkingApiSelector] to choose
 * which providers to call based on user location. Smaller regions are checked first so e.g.
 * Luxembourg matches Luxembourg, not Germany or France.
 */
enum class ParkingRegion(
    val latMin: Double,
    val latMax: Double,
    val lonMin: Double,
    val lonMax: Double,
    val countryCode: String
) {
    Luxembourg(
        // South edge ~49.45°N (FR border near Schengen / Cattenom) — Maizières-lès-Metz
        // (49.209) is ~27 km south, so r=20 km must not intersect LU.
        latMin = 49.45,
        latMax = 50.18,
        lonMin = 5.87,
        lonMax = 6.53,
        countryCode = "LU"
    ),
    Belgium(
        latMin = 49.50,
        latMax = 51.51,
        lonMin = 2.54,
        lonMax = 6.41,
        countryCode = "BE"
    ),
    Switzerland(
        latMin = 45.82,
        latMax = 47.81,
        lonMin = 5.96,
        lonMax = 10.49,
        countryCode = "CH"
    ),
    Netherlands(
        latMin = 50.75,
        latMax = 53.56,
        lonMin = 3.36,
        lonMax = 7.23,
        countryCode = "NL"
    ),
    Denmark(
        latMin = 54.56,
        latMax = 57.75,
        lonMin = 8.08,
        lonMax = 15.16,
        countryCode = "DK"
    ),
    Austria(
        latMin = 46.37,
        latMax = 49.02,
        lonMin = 9.53,
        lonMax = 17.16,
        countryCode = "AT"
    ),
    Germany(
        latMin = 47.27,
        latMax = 55.06,
        lonMin = 5.87,
        lonMax = 15.04,
        countryCode = "DE"
    ),
    France(
        latMin = 41.33,
        latMax = 51.09,
        lonMin = -5.14,
        lonMax = 9.56,
        countryCode = "FR"
    ),
    UnitedKingdom(
        latMin = 49.86,
        latMax = 60.86,
        lonMin = -8.65,
        lonMax = 1.76,
        countryCode = "GB"
    ),
    Spain(
        latMin = 35.95,
        latMax = 43.79,
        lonMin = -9.30,
        lonMax = 4.33,
        countryCode = "ES"
    ),
    Italy(
        latMin = 36.65,
        latMax = 47.09,
        lonMin = 6.63,
        lonMax = 18.52,
        countryCode = "IT"
    ),
    Croatia(
        latMin = 42.39,
        latMax = 46.55,
        lonMin = 13.49,
        lonMax = 19.45,
        countryCode = "HR"
    ),
    Slovenia(
        latMin = 45.42,
        latMax = 46.88,
        lonMin = 13.38,
        lonMax = 16.61,
        countryCode = "SI"
    ),
    Montenegro(
        latMin = 41.85,
        latMax = 43.55,
        lonMin = 18.43,
        lonMax = 20.35,
        countryCode = "ME"
    ),
    NorthMacedonia(
        latMin = 40.85,
        latMax = 42.37,
        lonMin = 20.45,
        lonMax = 23.03,
        countryCode = "MK"
    ),
    Norway(
        latMin = 57.9,
        latMax = 71.2,
        lonMin = 4.6,
        lonMax = 31.1,
        countryCode = "NO"
    ),
    Sweden(
        latMin = 55.3,
        latMax = 69.1,
        lonMin = 10.9,
        lonMax = 24.2,
        countryCode = "SE"
    ),
    Portugal(
        latMin = 36.9,
        latMax = 42.2,
        lonMin = -9.5,
        lonMax = -6.1,
        countryCode = "PT"
    ),
    Finland(
        latMin = 59.7,
        latMax = 70.1,
        lonMin = 19.1,
        lonMax = 31.6,
        countryCode = "FI"
    ),
    Greece(
        latMin = 34.8,
        latMax = 41.8,
        lonMin = 19.3,
        lonMax = 28.3,
        countryCode = "GR"
    ),
    Ireland(
        latMin = 51.4,
        latMax = 55.4,
        lonMin = -10.5,
        lonMax = -5.9,
        countryCode = "IE"
    ),
    Poland(
        latMin = 49.00,
        latMax = 54.84,
        lonMin = 14.07,
        lonMax = 24.15,
        countryCode = "PL"
    ),
    Moldova(
        latMin = 45.4,
        latMax = 48.5,
        lonMin = 26.6,
        lonMax = 30.2,
        countryCode = "MD"
    ),
    Romania(
        latMin = 43.6,
        latMax = 48.3,
        lonMin = 20.2,
        lonMax = 29.7,
        countryCode = "RO"
    ),
    Serbia(
        latMin = 42.2,
        latMax = 46.2,
        lonMin = 18.8,
        lonMax = 23.0,
        countryCode = "RS"
    ),
    Mexico(
        latMin = 14.5,
        latMax = 32.8,
        lonMin = -118.4,
        lonMax = -86.7,
        countryCode = "MX"
    ),
    Argentina(
        latMin = -55.2,
        latMax = -21.8,
        lonMin = -73.6,
        lonMax = -53.6,
        countryCode = "AR"
    ),
    Australia(
        latMin = -43.7,
        latMax = -10.0,
        lonMin = 112.9,
        lonMax = 153.6,
        countryCode = "AU"
    ),
    /** Mainland + territories; checked before [UnitedStates] so southern ON/QC win over CONUS overlap. */
    Canada(
        latMin = 41.68,
        latMax = 83.15,
        lonMin = -141.0,
        lonMax = -52.0,
        countryCode = "CA"
    ),
    UnitedStates(
        latMin = 17.0,
        latMax = 71.5,
        lonMin = -170.0,
        lonMax = -64.0,
        countryCode = "US"
    );

    val subBoxes: List<SubBox> = when (this.name) {
        "Germany" -> listOf(
            SubBox(50.5, 55.06, 5.87, 15.04),
            SubBox(48.9, 50.5, 6.35, 15.04),
            SubBox(47.27, 48.9, 7.4, 15.04)
        )
        "Belgium" -> listOf(
            // West of Luxembourg (includes Arlon ~5.82); exclusive of LU lonMin 5.87
            SubBox(49.50, 51.51, 2.54, 5.86),
            // North of Luxembourg (Liège / Eupen); exclusive of LU latMax 50.18
            SubBox(50.181, 51.51, 5.87, 6.41),
        )
        "France" -> listOf(
            SubBox(43.0, 51.09, -5.14, 8.25),
            SubBox(41.33, 43.0, 8.5, 9.56)
        )
        "Canada" -> listOf(
            // North of 49th parallel (Prairies, BC, Territories, most of ON/QC)
            SubBox(49.0, 83.15, -141.0, -52.0),
            // Southern Ontario / Quebec corridor (Toronto, Montreal, Windsor)
            SubBox(41.68, 49.0, -95.0, -74.0),
            // Atlantic Canada (NB, NS, PE, NL south of 49)
            SubBox(43.4, 49.0, -67.0, -52.0),
        )
        "UnitedStates" -> listOf(
            // CONUS (stops at ~49° so Canada subBoxes above take priority north of the border)
            SubBox(24.5, 49.0, -125.0, -66.9),
            // Alaska
            SubBox(51.2, 71.5, -170.0, -130.0),
            // Hawaii
            SubBox(18.9, 22.5, -160.5, -154.8),
            // Puerto Rico + USVI (aligned with UsStateLookup)
            SubBox(17.0, 18.6, -68.0, -64.0),
        )
        else -> listOf(SubBox(latMin, latMax, lonMin, lonMax))
    }

    fun contains(lat: Double, lon: Double): Boolean =
        subBoxes.any { it.contains(lat, lon) }

    /** Shortest distance from (lat, lon) to this region's axis-aligned sub-boxes (0 if inside). */
    fun distanceToKm(lat: Double, lon: Double): Double =
        subBoxes.minOfOrNull { it.distanceToKm(lat, lon) } ?: Double.POSITIVE_INFINITY

    /**
     * True when a circular query around (lat, lon) with [radiusKm] (+ [marginKm])
     * intersects this country's territory (sub-box PIP / distance).
     *
     * Used so national radar feeds (e.g. Luxembourg) are only hit when the search
     * area actually reaches that country — Metz r=20 km must not call geoportail.lu.
     */
    fun intersectsQueryCircle(
        lat: Double,
        lon: Double,
        radiusKm: Double,
        marginKm: Double = QUERY_MARGIN_KM,
    ): Boolean {
        val reachKm = (radiusKm + marginKm).coerceAtLeast(0.0)
        return distanceToKm(lat, lon) <= reachKm
    }

    companion object {
        /** Small slack beyond the requested search radius for border jitter / GPS noise. */
        const val QUERY_MARGIN_KM = 1.0

        /** Order: smaller / more specific regions first so e.g. Luxembourg is chosen over Germany. */
        private val bySpecificity = listOf(
            Luxembourg, Montenegro, NorthMacedonia, Slovenia, Croatia,
            Ireland, Moldova, Portugal, Belgium, Switzerland, Netherlands,
            Denmark, Austria, Poland, Romania, Serbia, Greece, Finland, Norway,
            Sweden, Germany, France, UnitedKingdom, Spain, Italy,
            Mexico, Argentina, Australia,
            // Canada before US so southern ON/QC is not swallowed by CONUS.
            Canada, UnitedStates,
        )

        private val allRegions = bySpecificity

        /** Returns the region containing (lat, lon), or null if none. */
        fun containing(lat: Double, lon: Double): ParkingRegion? =
            bySpecificity.firstOrNull { it.contains(lat, lon) }

        /** Returns all regions containing (lat, lon). Useful for cross-border areas. */
        fun allContaining(lat: Double, lon: Double): List<ParkingRegion> =
            allRegions.filter { it.contains(lat, lon) }

        /** Returns all regions intersecting with the given viewport. */
        fun allInViewport(
            latMin: Double,
            latMax: Double,
            lonMin: Double,
            lonMax: Double
        ): List<ParkingRegion> {
            return allRegions.filter { region ->
                region.subBoxes.any { box ->
                    box.latMin <= latMax && box.latMax >= latMin &&
                        box.lonMin <= lonMax && box.lonMax >= lonMin
                }
            }
        }

        /**
         * Regions whose territory intersects a circular query (radius + [QUERY_MARGIN_KM]).
         * Preferred over point-only checks for DangerZone / national radar source selection.
         */
        fun allIntersectingQueryCircle(
            lat: Double,
            lon: Double,
            radiusKm: Double,
            marginKm: Double = QUERY_MARGIN_KM,
        ): List<ParkingRegion> =
            allRegions.filter { it.intersectsQueryCircle(lat, lon, radiusKm, marginKm) }

        fun countryCodesIntersectingQueryCircle(
            lat: Double,
            lon: Double,
            radiusKm: Double,
            marginKm: Double = QUERY_MARGIN_KM,
        ): Set<String> =
            allIntersectingQueryCircle(lat, lon, radiusKm, marginKm)
                .map { it.countryCode.uppercase() }
                .toSet()
    }
}
