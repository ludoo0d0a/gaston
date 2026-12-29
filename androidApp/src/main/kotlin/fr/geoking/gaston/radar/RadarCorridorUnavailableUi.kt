package fr.geoking.gaston.radar

import fr.geoking.gaston.api.GastonApiCredentials
import fr.geoking.gaston.road.RoadGeometryFailureKind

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

    /** Maps typed kind / detail string to UI reason (pure; JVM-testable). */
    fun classifyFailure(
        detail: String,
        kind: RoadGeometryFailureKind? = null,
    ): CorridorUnavailableReason {
        when (kind) {
            RoadGeometryFailureKind.Unconfigured -> return CorridorUnavailableReason.Unconfigured
            RoadGeometryFailureKind.MalformedKey -> return CorridorUnavailableReason.MalformedKey
            RoadGeometryFailureKind.Unauthorized,
            RoadGeometryFailureKind.Forbidden,
            -> return CorridorUnavailableReason.Unauthorized
            RoadGeometryFailureKind.Network,
            RoadGeometryFailureKind.Server,
            -> return CorridorUnavailableReason.Network
            RoadGeometryFailureKind.Client -> Unit
            null -> Unit
        }
        val d = detail.lowercase()
        return when {
            d.contains("api_key_malformed") ||
                d.contains("malformed") ||
                (d.contains("illegal") && d.contains("header")) ->
                CorridorUnavailableReason.MalformedKey
            d.contains("unconfigured") || d.contains("tiles_api_unconfigured") ||
                d.contains("road_geometry_source_missing") ||
                d.contains("radar_roads_api_unconfigured") ->
                CorridorUnavailableReason.Unconfigured
            d.contains("http 401") || d.contains("unauthorized") ||
                d.contains("http 403") || d.contains("forbidden") ->
                CorridorUnavailableReason.Unauthorized
            d.contains("network") || d.contains("unable to resolve") ||
                d.contains("timeout") || d.contains("http 429") ||
                d.contains("http 5") ->
                CorridorUnavailableReason.Network
            else -> CorridorUnavailableReason.Unknown
        }
    }

    /** French debug reason for RadarDebugScreen (not the map hint). */
    fun debugReasonFr(availability: RadarCorridorAvailability): String {
        if (!availability.unavailable) return ""
        val base = when (availability.reason) {
            CorridorUnavailableReason.Unconfigured ->
                "API Worker non configurée (GASTON_API_KEY manquante ou URL vide)"
            CorridorUnavailableReason.MalformedKey ->
                "Clé API malformée (caractères illégaux pour un en-tête HTTP) — pas de nouvel essai automatique"
            CorridorUnavailableReason.Unauthorized ->
                "API Worker refusée (401/403) — clé invalide ou absente côté Worker"
            CorridorUnavailableReason.Network ->
                "Échec réseau lors du chargement des tuiles / approches"
            CorridorUnavailableReason.Unknown, CorridorUnavailableReason.None ->
                "Corridors indisponibles"
        }
        val detail = availability.detail
            ?.let { GastonApiCredentials.sanitizeMessage(it) }
            ?.takeIf { it.isNotBlank() && it != "unknown_error" }
            ?: return base
        return "$base — $detail"
    }
}
