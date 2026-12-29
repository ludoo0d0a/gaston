package fr.geoking.gaston.radar

/**
 * Pure helpers for the discreet "corridors unavailable" map hint and debug labels.
 * No synthetic shapes — pins stay; only a short message when the Worker API failed.
 */
object RadarCorridorUnavailableUi {
    fun shouldShowHint(
        drawCorridors: Boolean,
        availability: RadarCorridorAvailability,
        ringCount: Int,
    ): Boolean = drawCorridors && availability.unavailable && ringCount == 0

    /** French debug reason for RadarDebugScreen (not the map hint). */
    fun debugReasonFr(availability: RadarCorridorAvailability): String {
        if (!availability.unavailable) return ""
        val base = when (availability.reason) {
            CorridorUnavailableReason.Unconfigured ->
                "API Worker non configurée (GASTON_API_KEY manquante ou URL vide)"
            CorridorUnavailableReason.Unauthorized ->
                "API Worker refusée (401/403) — clé invalide ou absente côté Worker"
            CorridorUnavailableReason.Network ->
                "Échec réseau lors du chargement des tuiles / approches"
            CorridorUnavailableReason.Unknown, CorridorUnavailableReason.None ->
                "Corridors indisponibles"
        }
        val detail = availability.detail?.takeIf { it.isNotBlank() } ?: return base
        return "$base — $detail"
    }
}
