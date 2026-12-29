package fr.geoking.gaston.road

/**
 * Why Worker tiles / radar-roads cannot be used.
 * [fr.geoking.gaston.aac.DangerZoneRepository] treats this as fetchFailed so zones are
 * not permanently marked as corridor-attempted and can retry once the API works
 * (except permanent kinds: unconfigured / malformed key / 401 / 403).
 */
enum class RoadGeometryFailureKind {
    /** Blank base URL or blank API key. */
    Unconfigured,
    /** Key has characters illegal in an HTTP Authorization header. */
    MalformedKey,
    /** HTTP 401. */
    Unauthorized,
    /** HTTP 403. */
    Forbidden,
    /** DNS / timeout / connection / offline. */
    Network,
    /** HTTP 5xx. */
    Server,
    /** Other client / parse / unexpected errors. */
    Client,
    ;

    /** Auth / config failures must not auto-retry or fall through to the other Worker endpoint. */
    val isPermanent: Boolean
        get() = when (this) {
            Unconfigured, MalformedKey, Unauthorized, Forbidden -> true
            Network, Server, Client -> false
        }
}

/**
 * Raised when Worker tiles / radar-roads cannot be used.
 * [kind] is the typed cause preserved up to RadarCorridorStore / debug UI.
 */
class RoadGeometryUnavailableException(
    val kind: RoadGeometryFailureKind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** Legacy single-arg construction — kind inferred from the message. */
    constructor(message: String) : this(inferKind(message), message)

    companion object {
        fun inferKind(detail: String?): RoadGeometryFailureKind {
            val d = detail.orEmpty().lowercase()
            return when {
                d.contains("api_key_malformed") ||
                    d.contains("malformed") ||
                    (d.contains("illegal") && d.contains("header")) ->
                    RoadGeometryFailureKind.MalformedKey
                d.contains("unconfigured") || d.contains("tiles_api_unconfigured") ||
                    d.contains("road_geometry_source_missing") ||
                    d.contains("radar_roads_api_unconfigured") ->
                    RoadGeometryFailureKind.Unconfigured
                d.contains("http 401") || d.contains("unauthorized") ->
                    RoadGeometryFailureKind.Unauthorized
                d.contains("http 403") || d.contains("forbidden") ->
                    RoadGeometryFailureKind.Forbidden
                d.contains("network") || d.contains("unable to resolve") ||
                    d.contains("timeout") || d.contains("connection") ->
                    RoadGeometryFailureKind.Network
                d.contains("http 429") || Regex("""http 5\d\d""").containsMatchIn(d) ->
                    RoadGeometryFailureKind.Server
                else -> RoadGeometryFailureKind.Client
            }
        }

        fun fromHttpStatus(status: Int?, message: String = ""): RoadGeometryFailureKind {
            when (status) {
                401 -> return RoadGeometryFailureKind.Unauthorized
                403 -> return RoadGeometryFailureKind.Forbidden
                null -> {
                    // Prefer message-based inference when status is unknown.
                    val inferred = inferKind(message)
                    return if (inferred == RoadGeometryFailureKind.Client) {
                        RoadGeometryFailureKind.Network
                    } else {
                        inferred
                    }
                }
                in 500..599 -> return RoadGeometryFailureKind.Server
                in 400..499 -> return RoadGeometryFailureKind.Client
                else -> return RoadGeometryFailureKind.Client
            }
        }
    }
}
