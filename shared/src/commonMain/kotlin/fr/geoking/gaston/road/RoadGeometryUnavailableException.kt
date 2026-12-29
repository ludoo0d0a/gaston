package fr.geoking.gaston.road

/**
 * Raised when Worker tiles / radar-roads cannot be used (unconfigured, 401, hard failure).
 * [fr.geoking.gaston.aac.DangerZoneRepository] treats this as [fetchFailed] so zones are
 * not permanently marked as corridor-attempted and can retry once the API works.
 */
class RoadGeometryUnavailableException(
    message: String,
) : Exception(message)
