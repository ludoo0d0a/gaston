package fr.geoking.gaston.aac

import fr.geoking.gaston.api.overpass.OverpassClient
import fr.geoking.gaston.api.overpass.OverpassElement
import fr.geoking.gaston.api.overpass.OverpassEnforcementRelation
import fr.geoking.gaston.api.overpass.OverpassRelationMember
import fr.geoking.gaston.api.overpass.SpeedCameraOverpassBundle
import fr.geoking.gaston.api.radars.FranceRadarRecord
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OsmSpeedCameraDirectionTest {

    @Test
    fun enforcementIsHighConfidence() {
        val info = OsmSpeedCameraDirection.resolve(
            directionTag = null,
            enforcementBearingDegrees = 90.0,
            osmNodeId = 1L,
            matchedDistanceMeters = 12.0,
        )
        assertEquals(DirectionConfidence.High, info.confidence)
        assertEquals(90.0, info.monitoredBearingDegrees!!, 0.01)
    }

    @Test
    fun forwardBackwardAlongWayIsHigh() {
        val forward = OsmSpeedCameraDirection.resolve(
            directionTag = "forward",
            wayBearingDegrees = 10.0,
        )
        assertEquals(DirectionConfidence.High, forward.confidence)
        assertEquals(10.0, forward.monitoredBearingDegrees!!, 0.01)

        val backward = OsmSpeedCameraDirection.resolve(
            directionTag = "backward",
            wayBearingDegrees = 10.0,
        )
        assertEquals(DirectionConfidence.High, backward.confidence)
        assertEquals(190.0, backward.monitoredBearingDegrees!!, 0.01)
    }

    @Test
    fun bothIsBidirectionalHigh() {
        val info = OsmSpeedCameraDirection.resolve(directionTag = "both")
        assertEquals(DirectionConfidence.High, info.confidence)
        assertTrue(info.bidirectional)
        assertNull(info.monitoredBearingDegrees)
    }

    @Test
    fun bothKeepsWayBearingAsAxis() {
        val info = OsmSpeedCameraDirection.resolve(
            directionTag = "both",
            wayBearingDegrees = 115.0,
        )
        assertEquals(DirectionConfidence.High, info.confidence)
        assertTrue(info.bidirectional)
        assertEquals(115.0, info.monitoredBearingDegrees!!, 0.01)
    }

    @Test
    fun degreesAreLowConfidence() {
        val info = OsmSpeedCameraDirection.resolve(directionTag = "270")
        assertEquals(DirectionConfidence.Low, info.confidence)
        assertEquals(270.0, info.monitoredBearingDegrees!!, 0.01)
    }

    @Test
    fun directionFilteringWith30DegreeTolerance() {
        val low = OsmSpeedCameraDirection.resolve(directionTag = "N")
        assertEquals(DirectionConfidence.Low, low.confidence)
        assertEquals(0.0, low.monitoredBearingDegrees)
        assertTrue(OsmSpeedCameraDirection.isVehicleCompatible(20.0, low))
        assertFalse(OsmSpeedCameraDirection.isVehicleCompatible(180.0, low))
    }

    @Test
    fun highConfidenceFiltersOppositeSense() {
        val high = OsmSpeedCameraDirection.resolve(
            directionTag = null,
            enforcementBearingDegrees = 0.0,
        )
        assertTrue(OsmSpeedCameraDirection.isVehicleCompatible(10.0, high))
        assertFalse(OsmSpeedCameraDirection.isVehicleCompatible(180.0, high))
    }
}

class RadarOsmEnricherTest {

    @Test
    fun matchWithin40m() {
        val enricher = RadarOsmEnricher(FakeSpeedCameraOverpassClient(SpeedCameraOverpassBundle()))
        val cameras = listOf(
            OverpassElement(10, 48.8566, 2.3522, mapOf("highway" to "speed_camera", "maxspeed" to "130")),
            OverpassElement(11, 48.8700, 2.3522, mapOf("highway" to "speed_camera")),
        )
        val match = enricher.bestMatch(48.8566, 2.3522, vma = 130, cameras = cameras)
        assertNotNull(match)
        assertEquals(10L, match.first.id)
        assertTrue(match.second <= RadarOsmEnricher.DEFAULT_MATCH_RADIUS_METERS)
    }

    @Test
    fun noMatchBeyond40m() {
        val enricher = RadarOsmEnricher(FakeSpeedCameraOverpassClient(SpeedCameraOverpassBundle()))
        val cameras = listOf(
            OverpassElement(10, 48.8600, 2.3522, mapOf("highway" to "speed_camera")),
        )
        // ~380 m north of Paris center sample
        val match = enricher.bestMatch(48.8566, 2.3522, vma = null, cameras = cameras)
        assertNull(match)
    }

    @Test
    fun enrichUsesEnforcementBearing() = runBlocking {
        val camera = OverpassElement(100, 48.8566, 2.3522, mapOf("highway" to "speed_camera"))
        val from = OverpassElement(1, 48.8500, 2.3522, emptyMap())
        val to = OverpassElement(2, 48.8600, 2.3522, emptyMap())
        val bundle = SpeedCameraOverpassBundle(
            cameras = listOf(camera),
            nodesById = mapOf(100L to camera, 1L to from, 2L to to),
            enforcementRelations = listOf(
                OverpassEnforcementRelation(
                    id = 9,
                    tags = mapOf("type" to "enforcement"),
                    members = listOf(
                        OverpassRelationMember("node", 100, "device"),
                        OverpassRelationMember("node", 1, "from"),
                        OverpassRelationMember("node", 2, "to"),
                    ),
                )
            ),
        )
        val enricher = RadarOsmEnricher(FakeSpeedCameraOverpassClient(bundle))
        val zones = enricher.enrichToZones(
            listOf(FranceRadarRecord("r1", "FIXE", 110, 48.8566, 2.3522))
        )
        assertEquals(1, zones.size)
        assertEquals(DirectionConfidence.High, zones[0].directionConfidence)
        assertNotNull(zones[0].monitoredBearingDegrees)
        // from south to north ≈ 0°
        assertEquals(0.0, zones[0].monitoredBearingDegrees!!, 5.0)
    }

    @Test
    fun enrichPoisLufopForwardGivesDrawableBearing() = runBlocking {
        val camera = OverpassElement(
            200,
            48.8566,
            2.3522,
            mapOf("highway" to "speed_camera", "direction" to "forward", "maxspeed" to "90"),
        )
        val way = fr.geoking.gaston.api.overpass.OverpassWayGeom(
            id = 1,
            tags = mapOf("highway" to "primary"),
            // northbound way (≈ 0°), center near the camera so nearestWayBearing matches
            points = listOf(48.8560 to 2.3522, 48.8572 to 2.3522),
        )
        val bundle = SpeedCameraOverpassBundle(
            cameras = listOf(camera),
            nodesById = mapOf(200L to camera),
            ways = listOf(way),
        )
        val enricher = RadarOsmEnricher(FakeSpeedCameraOverpassClient(bundle))
        val lufop = Poi(
            id = "osc_radar_42",
            name = "Zone 90 km/h",
            address = "Lufop",
            latitude = 48.8566,
            longitude = 2.3522,
            poiCategory = PoiCategory.Radar,
            source = "LufopOpenSpeedCam",
            rawSourceData = mapOf("vma" to "90", "type" to "FIXE", "id" to "42", "aac_zone" to "true"),
        )
        val out = enricher.enrichPois(listOf(lufop))
        assertEquals(1, out.size)
        assertTrue(RadarOsmEnricher.alreadyHasDirection(out[0]))
        val bearing = assertNotNull(DangerZoneTriangle.monitoredBearingDegrees(out[0]))
        assertEquals(0.0, bearing, 5.0)
        assertNotNull(DangerZoneTriangle.latLngRingForRadarPoi(out[0]))
        Unit
    }

    @Test
    fun enrichPoisSkipsWhenDirectionAlreadyPresent() = runBlocking {
        val camera = OverpassElement(
            200,
            48.8566,
            2.3522,
            mapOf("highway" to "speed_camera", "direction" to "forward"),
        )
        val enricher = RadarOsmEnricher(
            FakeSpeedCameraOverpassClient(
                SpeedCameraOverpassBundle(cameras = listOf(camera), nodesById = mapOf(200L to camera)),
            )
        )
        val lufop = Poi(
            id = "osc_radar_1",
            name = "Zone",
            address = "",
            latitude = 48.8566,
            longitude = 2.3522,
            poiCategory = PoiCategory.Radar,
            source = "LufopOpenSpeedCam",
            rawSourceData = mapOf(
                DangerZoneTriangle.RAW_DIRECTION to "90",
                DangerZoneTriangle.RAW_MONITORED_BEARING to "90.0",
                "vma" to "90",
            ),
        )
        assertTrue(RadarOsmEnricher.alreadyHasDirection(lufop))
        val out = enricher.enrichPois(listOf(lufop))
        assertEquals("90.0", out[0].rawSourceData?.get(DangerZoneTriangle.RAW_MONITORED_BEARING))
        Unit
    }

    @Test
    fun enrichPoisUpgradesAzimutOnlyToBidirectional() = runBlocking {
        val camera = OverpassElement(
            200,
            48.8566,
            2.3522,
            mapOf("highway" to "speed_camera", "direction" to "both", "maxspeed" to "90"),
        )
        val way = fr.geoking.gaston.api.overpass.OverpassWayGeom(
            id = 1,
            tags = mapOf("highway" to "primary"),
            points = listOf(48.8560 to 2.3522, 48.8572 to 2.3522),
        )
        val enricher = RadarOsmEnricher(
            FakeSpeedCameraOverpassClient(
                SpeedCameraOverpassBundle(
                    cameras = listOf(camera),
                    nodesById = mapOf(200L to camera),
                    ways = listOf(way),
                ),
            )
        )
        // Lufop azimut alone must not block OSM direction=both enrich.
        val lufop = Poi(
            id = "osc_radar_1",
            name = "Zone",
            address = "",
            latitude = 48.8566,
            longitude = 2.3522,
            poiCategory = PoiCategory.Radar,
            source = "LufopOpenSpeedCam",
            rawSourceData = mapOf(
                DangerZoneTriangle.RAW_MONITORED_BEARING to "90.0",
                "vma" to "90",
            ),
        )
        assertFalse(RadarOsmEnricher.alreadyHasDirection(lufop))
        val out = enricher.enrichPois(listOf(lufop))
        assertTrue(DangerZoneTriangle.isBidirectional(out[0]))
        assertNotNull(DangerZoneTriangle.axisBearingDegrees(out[0]))
        assertEquals(2, DangerZoneTriangle.latLngRingsForRadarPoi(out[0]).size)
        Unit
    }

    @Test
    fun evaluatorDropsOppositeHighDirection() {
        val tipLat = 48.8566
        val tipLon = 2.3522
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z",
            latitude = tipLat,
            longitude = tipLon,
            speedLimitKmH = 90,
            source = "test",
        ).withOsmDirection(
            OsmDirectionInfo(
                confidence = DirectionConfidence.High,
                monitoredBearingDegrees = 0.0, // northbound traffic controlled
            )
        )
        // Inside sector from the south but heading south — opposite to monitored sense → High drops
        val onApproach = DangerZoneTriangle.offsetMeters(tipLat, tipLon, 180.0, 800.0)
        val evalOpposite = DangerZoneEvaluator.evaluate(
            vehLat = onApproach.first,
            vehLon = onApproach.second,
            vehSpeedKmH = 80.0,
            vehBearing = 180.0,
            zone = zone,
        )
        assertFalse(evalOpposite.isInside)

        // Same position, heading north — compatible with monitored sense
        val evalOk = DangerZoneEvaluator.evaluate(
            vehLat = onApproach.first,
            vehLon = onApproach.second,
            vehSpeedKmH = 80.0,
            vehBearing = 0.0,
            zone = zone,
        )
        assertTrue(evalOk.isInside)
    }

    @Test
    fun lowDirectionDoesNotDropAlert() {
        val tipLat = 48.8566
        val tipLon = 2.3522
        val zone = DangerZoneFactory.fromSpeedControlPoint(
            id = "z",
            latitude = tipLat,
            longitude = tipLon,
            speedLimitKmH = 90,
            source = "test",
        ).withOsmDirection(
            OsmDirectionInfo(
                confidence = DirectionConfidence.Low,
                monitoredBearingDegrees = 0.0,
            )
        )
        // Inside approach sector (south of tip), heading toward tip.
        // Low confidence must NOT drop via OSM sense filter (trajectory ahead still applies).
        val onApproach = DangerZoneTriangle.offsetMeters(tipLat, tipLon, 180.0, 800.0)
        val eval = DangerZoneEvaluator.evaluate(
            vehLat = onApproach.first,
            vehLon = onApproach.second,
            vehSpeedKmH = 80.0,
            vehBearing = 0.0,
            zone = zone,
        )
        assertTrue(eval.isInside)
    }

    private class FakeSpeedCameraOverpassClient(
        private val bundle: SpeedCameraOverpassBundle,
    ) : OverpassClient(HttpClient()) {
        override suspend fun querySpeedCamerasInBbox(
            minLat: Double,
            minLon: Double,
            maxLat: Double,
            maxLon: Double,
            limit: Int,
        ): SpeedCameraOverpassBundle = bundle
    }
}

class RadarPoiMergerTest {

    @Test
    fun dropsOsmNearLufopOpenSpeedCam() {
        val lufop = Poi(
            id = "osc_radar_1",
            name = "Zone 90 km/h",
            address = "Lufop",
            latitude = 48.8566,
            longitude = 2.3522,
            poiCategory = PoiCategory.Radar,
            source = "LufopOpenSpeedCam",
        )
        val osm = Poi(
            id = "osm:99",
            name = "Zone de danger",
            address = "",
            latitude = 48.8567,
            longitude = 2.3522,
            poiCategory = PoiCategory.Radar,
            source = "OpenStreetMap",
        )
        val parking = Poi(
            id = "osm:1",
            name = "P",
            address = "",
            latitude = 48.85,
            longitude = 2.35,
            poiCategory = PoiCategory.Parking,
            source = "OpenStreetMap",
        )
        val out = RadarPoiMerger.dedupeRadarAmenities(listOf(lufop, osm, parking))
        assertEquals(2, out.size)
        assertTrue(out.any { it.id == "osc_radar_1" })
        assertTrue(out.any { it.id == "osm:1" })
        assertFalse(out.any { it.id == "osm:99" })
        // Legacy titles are rewritten for display without changing ids.
        assertEquals("Radar route 90", out.first { it.id == "osc_radar_1" }.name)
    }
}
