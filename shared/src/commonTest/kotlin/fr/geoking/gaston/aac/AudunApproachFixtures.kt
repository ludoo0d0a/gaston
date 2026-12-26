package fr.geoking.gaston.aac

/** Auto-generated from OSM Audun-le-Tiche fixture — do not hand-edit. */
object AudunApproachFixtures {
    const val RADAR_51515_LAT = 49.457781
    const val RADAR_51515_LON = 5.961199
    const val RADAR_51515_BIDI = false
    const val RADAR_51515_VMA = 70
    const val RADAR_51514_LAT = 49.44235
    const val RADAR_51514_LON = 5.949428
    const val RADAR_51514_BIDI = true
    const val RADAR_51514_VMA = 70

    data class Approach(
        val radarId: String,
        val bearingDeg: Double,
        val distanceM: Double,
        /** (lat, lon) ordered toward the radar tip. */
        val path: List<Pair<Double, Double>>,
    )

    val approaches: List<Approach> = listOf(
        Approach(
            radarId = "fr_radar_51515",
            bearingDeg = 26.7,
            distanceM = 1987.0,
            path = listOf(
            49.4431674 to 5.9502687,
            49.4434106 to 5.9504074,
            49.4436389 to 5.9504887,
            49.4438804 to 5.950537,
            49.4442806 to 5.9505719,
            49.446287 to 5.9506792,
            49.4476265 to 5.9507596,
            49.4486569 to 5.9508649,
            49.4488635 to 5.9509058,
            49.4490658 to 5.9509434,
            49.4492376 to 5.9509939,
            49.4493509 to 5.9510357,
            49.4494216 to 5.9510714,
            49.4496133 to 5.9511667,
            49.4498574 to 5.9513041,
            49.450507 to 5.9517212,
            49.4548155 to 5.9548138,
            49.4549986 to 5.9549506,
            49.4552479 to 5.9551437,
            49.4554092 to 5.9552926,
            49.4555356 to 5.9554274,
            49.4556607 to 5.9555836,
            49.4557501 to 5.9557197,
            49.4559035 to 5.9559926,
            49.4560308 to 5.9563024,
            49.4563254 to 5.9570897,
            49.4564296 to 5.9573693,
            49.4568894 to 5.9586386,
            49.4569853 to 5.9589015,
            49.4580331 to 5.9617576,
        ),
        ),
        Approach(
            radarId = "fr_radar_51514",
            bearingDeg = 202.6,
            distanceM = 1856.0,
            path = listOf(
            49.4569853 to 5.9589015,
            49.4568894 to 5.9586386,
            49.4564296 to 5.9573693,
            49.4563254 to 5.9570897,
            49.4560308 to 5.9563024,
            49.4559035 to 5.9559926,
            49.4557501 to 5.9557197,
            49.4556607 to 5.9555836,
            49.4555356 to 5.9554274,
            49.4554092 to 5.9552926,
            49.4552479 to 5.9551437,
            49.4549986 to 5.9549506,
            49.4548155 to 5.9548138,
            49.450507 to 5.9517212,
            49.4498574 to 5.9513041,
            49.4496133 to 5.9511667,
            49.4494216 to 5.9510714,
            49.4493509 to 5.9510357,
            49.4492376 to 5.9509939,
            49.4490658 to 5.9509434,
            49.4488635 to 5.9509058,
            49.4486569 to 5.9508649,
            49.4476265 to 5.9507596,
            49.446287 to 5.9506792,
            49.4442806 to 5.9505719,
            49.4438804 to 5.950537,
            49.4436389 to 5.9504887,
            49.4434106 to 5.9504074,
            49.4431674 to 5.9502687,
            49.4430124 to 5.9501645,
            49.4426848 to 5.9498563,
            49.4423485 to 5.9495271,
        ),
        ),
        Approach(
            radarId = "fr_radar_51514",
            bearingDeg = 19.3,
            distanceM = 1305.0,
            path = listOf(
            49.4314148 to 5.9436518,
            49.4323768 to 5.9445007,
            49.4330074 to 5.9449647,
            49.4347857 to 5.9461717,
            49.4369111 to 5.9476101,
            49.4382009 to 5.9484664,
            49.4384686 to 5.9486192,
            49.4387215 to 5.9487332,
            49.4389875 to 5.9487802,
            49.44031 to 5.9488922,
            49.4410018 to 5.9489537,
            49.4414624 to 5.9490082,
            49.441717 to 5.9490732,
            49.4419612 to 5.9491959,
            49.442126 to 5.9493166,
            49.4423485 to 5.9495271,
        ),
        ),
    )

    fun approachesFor(radarId: String): List<Approach> = approaches.filter { it.radarId == radarId }
}
