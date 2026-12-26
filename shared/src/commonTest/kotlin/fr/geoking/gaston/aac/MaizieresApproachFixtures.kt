package fr.geoking.gaston.aac

/**
 * Maizières-lès-Metz area — single upstream D953 section for fr_radar_51555.
 * Coordinates approximate the D953 approach (not a neighbourhood street mesh).
 */
object MaizieresApproachFixtures {
    const val RADAR_ID = "fr_radar_51555"
    const val RADAR_LAT = 49.21240
    const val RADAR_LON = 6.15980
    const val VMA = 80
    /** Monitored bearing along D953 (vehicles approach from the south). */
    const val BEARING_DEG = 8.0

    /** Ordered toward the radar tip — one carriageway section only. */
    val d953Upstream: List<Pair<Double, Double>> = listOf(
        49.20550 to 6.15890,
        49.20680 to 6.15910,
        49.20820 to 6.15930,
        49.20960 to 6.15950,
        49.21090 to 6.15965,
        49.21240 to 6.15980,
    )

    fun approachPaths(): List<List<Pair<Double, Double>>> = listOf(d953Upstream)
}
