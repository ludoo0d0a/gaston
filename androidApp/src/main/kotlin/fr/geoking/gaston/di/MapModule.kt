package fr.geoking.gaston.di

import org.koin.core.context.GlobalContext

import fr.geoking.gaston.api.austria.AustriaEControlEvAvailabilityProvider
import fr.geoking.gaston.api.austria.AustriaEControlEvClient
import fr.geoking.gaston.api.afdc.AfdcAvailabilityClient
import fr.geoking.gaston.api.afdc.AfdcAvailabilityProvider
import fr.geoking.gaston.api.belgiumnap.BelgiumNapAvailabilityClient
import fr.geoking.gaston.api.belgiumnap.BelgiumNapAvailabilityProvider
import fr.geoking.gaston.api.belib.BelibAvailabilityClient
import fr.geoking.gaston.api.belib.BelibAvailabilityProvider
import fr.geoking.gaston.api.belib.BorneAvailabilityProvider
import fr.geoking.gaston.api.belib.BorneAvailabilityProviderFactory
import fr.geoking.gaston.api.belib.WifiGatedBulkAvailabilityProvider
import fr.geoking.gaston.api.dotnl.DotNlAvailabilityClient
import fr.geoking.gaston.api.dotnl.DotNlAvailabilityProvider
import fr.geoking.gaston.api.finland.DigitrafficAfirAvailabilityClient
import fr.geoking.gaston.api.finland.DigitrafficAfirAvailabilityProvider
import fr.geoking.gaston.api.italy.ItalyPunAvailabilityClient
import fr.geoking.gaston.api.italy.ItalyPunAvailabilityProvider
import fr.geoking.gaston.api.nobil.NobilAvailabilityProvider
import fr.geoking.gaston.api.nobil.NobilClient
import fr.geoking.gaston.api.nobil.SwedenNobilAvailabilityProvider
import fr.geoking.gaston.api.poland.EipaAvailabilityClient
import fr.geoking.gaston.api.poland.EipaAvailabilityProvider
import fr.geoking.gaston.api.atlante.AtlanteClient
import fr.geoking.gaston.api.atlante.AtlanteProvider
import fr.geoking.gaston.api.freshmile.FreshmileClient
import fr.geoking.gaston.api.freshmile.FreshmileProvider
import fr.geoking.gaston.api.qualicharge.QualiChargeAvailabilityProvider
import fr.geoking.gaston.api.qualicharge.QualiChargeDynamiqueClient
import fr.geoking.gaston.api.qualicharge.QualiChargeProvider
import fr.geoking.gaston.api.gireve.GireveAvailabilityProvider
import fr.geoking.gaston.api.gireve.GireveClient
import fr.geoking.gaston.api.gireve.GireveProvider
import fr.geoking.gaston.api.switzerland.IchTankeStromAvailabilityClient
import fr.geoking.gaston.api.switzerland.IchTankeStromAvailabilityProvider
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.api.chargy.ChargyProvider
import fr.geoking.gaston.api.chargyuk.CharGyUkProvider
import fr.geoking.gaston.api.dkv.DkvOcpiClient
import fr.geoking.gaston.api.dkv.DkvOcpiProvider
import fr.geoking.gaston.api.ecomovement.EcoMovementAvailabilityProvider
import fr.geoking.gaston.api.ecomovement.EcoMovementOcpiClient
import fr.geoking.gaston.api.ecomovement.EcoMovementOcpiProvider
import fr.geoking.gaston.api.fastned.FastnedOcpiClient
import fr.geoking.gaston.api.fastned.FastnedOcpiProvider
import fr.geoking.gaston.api.evpricesfr.EvPricesFrClient
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.api.radars.FranceRadarsProvider
import fr.geoking.gaston.api.radars.LufopOpenSpeedCamClient
import fr.geoking.gaston.api.radars.LufopOpenSpeedCamProvider
import fr.geoking.gaston.api.radars.LuxembourgRadarsClient
import fr.geoking.gaston.api.radars.LuxembourgRadarsProvider
import fr.geoking.gaston.api.datagouv.DataGouvCampingClient
import fr.geoking.gaston.api.datagouv.DataGouvCampingProvider
import fr.geoking.gaston.api.datagouv.DataGouvElecProvider
import fr.geoking.gaston.api.datagouv.DataGouvPrixQuotidienProvider
import fr.geoking.gaston.api.datagouv.DataGouvPrixCarburantProvider
import fr.geoking.gaston.api.minetur.SpainMineturProvider
import fr.geoking.gaston.api.tankerkoenig.GermanyTankerkoenigProvider
import fr.geoking.gaston.api.econtrol.AustriaEControlProvider
import fr.geoking.gaston.api.argentina.ArgentinaEnergiaProvider
import fr.geoking.gaston.api.australia.AustraliaNswFuelCheckProvider
import fr.geoking.gaston.api.australia.FuelWatchProvider
import fr.geoking.gaston.api.australia.PetrolSpyProvider
import fr.geoking.gaston.api.switzerland.ComparisProvider
import fr.geoking.gaston.api.croatia.CroatiaMzoeProvider
import fr.geoking.gaston.api.denmark.FuelpricesDKProvider
import fr.geoking.gaston.api.belgium.BelgiumPetrolPricesClient
import fr.geoking.gaston.api.belgium.BelgiumOfficialProvider
import fr.geoking.gaston.api.us.EiaPetroleumClient
import fr.geoking.gaston.api.us.UsaEiaProvider
import fr.geoking.gaston.api.dgeg.PortugalDgegProvider
import fr.geoking.gaston.api.finland.PolttoaineProvider
import fr.geoking.gaston.api.fuelo.FueloProvider
import fr.geoking.gaston.api.cloudflare.CloudflareFuelFrProvider
import fr.geoking.gaston.api.gas.GasApiProvider
import fr.geoking.gaston.api.greece.GreeceFuelGRProvider
import fr.geoking.gaston.api.ireland.IrelandPickAPumpProvider
import fr.geoking.gaston.api.it.MimitFuelProvider
import fr.geoking.gaston.api.mexico.MexicoCREProvider
import fr.geoking.gaston.api.moldova.MoldovaAnreProvider
import fr.geoking.gaston.api.netherlands.NetherlandsAnwbProvider
import fr.geoking.gaston.api.no.DrivstoffAppenProvider
import fr.geoking.gaston.api.openvan.OpenVanCampClient
import fr.geoking.gaston.api.openvan.OpenVanCampProvider
import fr.geoking.gaston.api.openchargemap.OpenChargeMapClient
import fr.geoking.gaston.api.openchargemap.OpenChargeMapProvider
import fr.geoking.gaston.api.overpass.OverpassClient
import fr.geoking.gaston.api.overpass.OverpassProvider
import fr.geoking.gaston.api.parking.ParkingProviderFactory
import fr.geoking.gaston.api.routing.OsrmRoutingClient
import fr.geoking.gaston.api.routing.RoutePlanner
import fr.geoking.gaston.api.routing.RoutingClient
import fr.geoking.gaston.api.routex.RoutexProvider
import fr.geoking.gaston.api.romania.RomaniaPecoProvider
import fr.geoking.gaston.api.serbia.SerbiaNisProvider
import fr.geoking.gaston.api.si.GorivaSiProvider
import fr.geoking.gaston.api.uk.UkCmaFuelProvider
import fr.geoking.gaston.api.geocoding.GeocodingClient
import fr.geoking.gaston.api.transit.BelgiumTransitProvider
import fr.geoking.gaston.api.transit.FranceTransitProvider
import fr.geoking.gaston.api.transit.LuxembourgTransitProvider
import fr.geoking.gaston.api.traffic.BisonFuteTrafficClient
import fr.geoking.gaston.api.traffic.BisonFuteTrafficProvider
import fr.geoking.gaston.api.traffic.CitaGeoJsonTrafficClient
import fr.geoking.gaston.api.traffic.CitaTrafficProvider
import fr.geoking.gaston.api.traffic.FranceTrafficProvider
import fr.geoking.gaston.api.traffic.GeographicRegion
import fr.geoking.gaston.api.traffic.TipiActionTrafficProvider
import fr.geoking.gaston.api.traffic.TipiRestrictedTrafficClient
import fr.geoking.gaston.api.traffic.TomTomTrafficClient
import fr.geoking.gaston.api.traffic.TomTomTrafficProvider
import fr.geoking.gaston.api.traffic.TrafficPolygonEnricher
import fr.geoking.gaston.api.traffic.TrafficProviderFactory
import fr.geoking.gaston.api.traffic.TrafficProviderRegistration
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.api.weather.MetNorwayWeatherProvider
import fr.geoking.gaston.api.weather.OpenMeteoGeocodingClient
import fr.geoking.gaston.api.weather.OpenMeteoWeatherGridClient
import fr.geoking.gaston.api.weather.OpenMeteoWeatherProvider
import fr.geoking.gaston.api.weather.RainViewerMapsClient
import fr.geoking.gaston.api.weather.WeatherPoiProvider
import fr.geoking.gaston.api.weather.WeatherProvider
import fr.geoking.gaston.api.weather.WeatherProviderFactory
import fr.geoking.gaston.api.toll.GastonTollApiClient
import fr.geoking.gaston.api.toll.OpenTollDataParser
import fr.geoking.gaston.community.CommunityPoiRepository
import fr.geoking.gaston.community.FavoritesRepository
import fr.geoking.gaston.community.LocalCommunityPoiRepository
import fr.geoking.gaston.community.LocalFavoritesRepository
import fr.geoking.gaston.community.storage.CommunityPoiStorage
import fr.geoking.gaston.community.storage.FavoritePoiStorage
import fr.geoking.gaston.parking.ParkingAggregator
import fr.geoking.gaston.poi.MergedPoiProvider
import fr.geoking.gaston.poi.PoiProvider
import fr.geoking.gaston.poi.SelectorPoiProvider
import fr.geoking.gaston.transit.TransitAggregator
import fr.geoking.gaston.transit.TransitApiSelector
import fr.geoking.gaston.transit.TransitProvider
import fr.geoking.gaston.toll.TollCalculator
import fr.geoking.gaston.toll.TollEstimateService
import fr.geoking.gaston.toll.TollRouteComparer
import fr.geoking.gaston.BuildConfig
import fr.geoking.gaston.ui.OpenTollDataHelper
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

/**
 * Map-related dependencies (POI, routing, traffic, transit, parking, community, toll).
 * Loaded only when the user opens the map or route planning, so app startup stays light.
 */
val mapModule = module {

    // Map data source: Routex (default), flux instantané prix carburants, gas-api, or quotidien DataGouv.
    single<PoiProvider>(named("routex")) {
        RoutexProvider(get(), radiusKm = 5)
    }
    single<PoiProvider>(named("datagouvprixcarburant")) {
        DataGouvPrixCarburantProvider(get(), radiusKm = 10, limit = 100)
    }
    single<PoiProvider>(named("gasapi")) {
        GasApiProvider(get(), radiusKm = 10, limit = 100)
    }
    single<PoiProvider>(named("cloudflare_fuel_fr")) {
        CloudflareFuelFrProvider(
            client = get(),
            baseUrl = BuildConfig.GASTON_API_BASE_URL,
            apiKey = BuildConfig.GASTON_API_KEY,
            radiusKm = 15,
        )
    }
    single<PoiProvider>(named("ukcma")) {
        UkCmaFuelProvider(get(), radiusKm = 15, limit = 200)
    }
    single<PoiProvider>(named("mimit")) {
        MimitFuelProvider(get(), radiusKm = 15, limit = 200)
    }
    single<PoiProvider>(named("gorivasi")) {
        GorivaSiProvider(get(), radiusKm = 15, limit = 200)
    }
    single<PoiProvider>(named("drivstoffappen")) {
        DrivstoffAppenProvider(get(), country = "Norway", countryIso2 = "NO", radiusKm = 20, limit = 100)
    }
    single<PoiProvider>(named("drivstoffappen_se")) {
        DrivstoffAppenProvider(get(), country = "Sweden", countryIso2 = "SE", radiusKm = 20, limit = 100)
    }
    single<PoiProvider>(named("portugaldgeg")) {
        PortugalDgegProvider(get())
    }
    single<PoiProvider>(named("netherlandsanwb")) {
        NetherlandsAnwbProvider(get(), radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("fuelpricesdk")) {
        FuelpricesDKProvider(get(), apiKey = BuildConfig.FUELPRICES_DK_KEY, radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("fuelo")) {
        FueloProvider(get(), radiusKm = 20, limit = 60)
    }
    single<PoiProvider>(named("nswfuelcheck")) {
        AustraliaNswFuelCheckProvider(
            get(),
            apiKey = BuildConfig.NSW_FUELCHECK_KEY,
            apiSecret = BuildConfig.NSW_FUELCHECK_SECRET,
            radiusKm = 20,
            limit = 60
        )
    }
    single<PoiProvider>(named("australiafuelwatch")) {
        FuelWatchProvider(get(), radiusKm = 30, limit = 80)
    }
    single<PoiProvider>(named("australiapetrolspy")) {
        PetrolSpyProvider(get(), radiusKm = 15, limit = 80)
    }
    single<PoiProvider>(named("switzerlandcomparis")) {
        ComparisProvider(get(), radiusKm = 25, limit = 80)
    }
    single<PoiProvider>(named("croatiamzoe")) {
        CroatiaMzoeProvider(get(), radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("finlandpolttoaine")) {
        PolttoaineProvider(get(), limit = 40)
    }
    single<PoiProvider>(named("greecefuelgr")) {
        GreeceFuelGRProvider(get(), limit = 60)
    }
    single<PoiProvider>(named("irelandpickapump")) {
        IrelandPickAPumpProvider(get(), radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("moldovaanre")) {
        MoldovaAnreProvider(get(), radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("romaniapeco")) {
        RomaniaPecoProvider(
            get(),
            applicationId = BuildConfig.ROMANIA_PECO_APPLICATION_ID,
            clientKey = BuildConfig.ROMANIA_PECO_CLIENT_KEY,
            radiusKm = 20,
            limit = 80,
        )
    }
    single<PoiProvider>(named("serbianis")) {
        SerbiaNisProvider(get(), radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("mexicocre")) {
        MexicoCREProvider(get(), radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("argentinaenergia")) {
        ArgentinaEnergiaProvider(get(), radiusKm = 20, limit = 80)
    }
    single<PoiProvider>(named("datagouv")) {
        DataGouvPrixQuotidienProvider(
            client = get(),
            radiusKm = 10,
            limit = 100
        )
    }
    single<PoiProvider>(named("datagouvelec")) {
        DataGouvElecProvider(get(), radiusKm = 10, limit = 100)
    }
    single<PoiProvider>(named("qualicharge_provider")) {
        QualiChargeProvider(get(), radiusKm = 15, limit = 100)
    }
    single {
        fr.geoking.gaston.api.irve.GastonIrveFrTilesApiClient(
            client = get(),
            baseUrl = BuildConfig.GASTON_API_BASE_URL,
            apiKey = BuildConfig.GASTON_API_KEY,
        )
    }
    single<fr.geoking.gaston.api.irve.IrveFrTileStore> {
        fr.geoking.gaston.api.irve.RoomIrveFrTileStore(
            dao = get<fr.geoking.gaston.persistence.AppDatabase>().irveFrTileDao(),
        )
    }
    single {
        fr.geoking.gaston.api.irve.IrveFrTileRepository(
            apiClient = get(),
            store = get(),
        )
    }
    single<PoiProvider>(named("irve_fr_cloudflare_tiles")) {
        fr.geoking.gaston.api.irve.IrveFrTilesProvider(
            repository = get(),
            radiusKm = 15,
            limit = 500,
        )
    }
    single { GireveClient(get()) }
    single<PoiProvider>(named("gireve_provider")) {
        GireveProvider(get(), radiusKm = 15, limit = 100)
    }
    single { AtlanteClient(get()) }
    single<PoiProvider>(named("atlante_provider")) {
        AtlanteProvider(get(), radiusKm = 15, limit = 100)
    }
    single { FreshmileClient(get()) }
    single<PoiProvider>(named("freshmile_provider")) {
        FreshmileProvider(get(), radiusKm = 15, limit = 150)
    }
    single<OpenChargeMapClient> {
        OpenChargeMapClient(get(), apiKey = BuildConfig.OPENCHARGEMAP_KEY)
    }
    single<PoiProvider>(named("openchargemap")) {
        OpenChargeMapProvider(get(), radiusKm = 10, limit = 50)
    }
    single<PoiProvider>(named("chargy")) {
        ChargyProvider(get(), apiKey = BuildConfig.CHARGY_API_KEY, radiusKm = 15, limit = 100)
    }
    single<PoiProvider>(named("chargyuk")) {
        CharGyUkProvider(get(), radiusKm = 15, limit = 100)
    }
    single { FastnedOcpiClient(get(), apiKey = BuildConfig.FASTNED_UK_KEY) }
    single<PoiProvider>(named("fastned")) {
        FastnedOcpiProvider(get(), radiusKm = 10, limit = 100)
    }

    // Free/public France EV tariff baselines (HTML scraping).
    single { EvPricesFrClient(get()) }
    single {
        DkvOcpiClient(
            client = get(),
            subscriptionKey = BuildConfig.DKV_SUBSCRIPTION_KEY,
            authorization = BuildConfig.DKV_AUTHORIZATION.takeIf { it.isNotBlank() }
        )
    }
    single<PoiProvider>(named("dkv")) {
        DkvOcpiProvider(get(), radiusKm = 10, limit = 100)
    }
    single {
        EcoMovementOcpiClient(get(), apiKey = BuildConfig.ECO_MOVEMENT_KEY)
    }
    single<PoiProvider>(named("ecomovement")) {
        if (BuildConfig.ECO_MOVEMENT_KEY.isBlank()) {
            object : PoiProvider {
                override fun supportedCategories(): Set<fr.geoking.gaston.poi.PoiCategory> =
                    setOf(fr.geoking.gaston.poi.PoiCategory.Irve)

                override suspend fun getGasStations(
                    latitude: Double,
                    longitude: Double,
                    viewport: fr.geoking.gaston.poi.MapViewport?
                ): List<fr.geoking.gaston.poi.Poi> = emptyList()
            }
        } else {
            EcoMovementOcpiProvider(get(), radiusKm = 10, limit = 100)
        }
    }
    single { OverpassClient(get()) }
    single { fr.geoking.gaston.road.RoadGeometryRepository(get()) }
    single {
        fr.geoking.gaston.api.radars.GastonRadarRoadsApiClient(
            client = get(),
            baseUrl = BuildConfig.GASTON_API_BASE_URL,
            apiKey = BuildConfig.GASTON_API_KEY,
        )
    }
    single {
        fr.geoking.gaston.api.radars.GastonRadarTilesApiClient(
            client = get(),
            baseUrl = BuildConfig.GASTON_API_BASE_URL,
            apiKey = BuildConfig.GASTON_API_KEY,
        )
    }
    single {
        fr.geoking.gaston.road.RoomRadarTileStore(
            dao = get<fr.geoking.gaston.persistence.AppDatabase>().radarTileDao(),
        )
    }
    single {
        fr.geoking.gaston.road.RadarTileRepository(
            apiClient = get(),
            store = get<fr.geoking.gaston.road.RoomRadarTileStore>(),
        )
    }
    single {
        fr.geoking.gaston.road.TileRoadGeometrySource(
            tileRepository = get(),
        )
    }
    single {
        fr.geoking.gaston.road.BackendRoadGeometrySource(
            apiClient = get(),
        )
    }
    single<fr.geoking.gaston.road.RoadGeometrySource>(named("compositeRoadGeometry")) {
        // Prefer Worker geohash tiles (Room by cell+version); fall back to /v1/radar-roads.
        // No Overpass fallback: client-side "follow all connected ways" built neighbourhood
        // spider webs (Maizières-lès-Metz). Corridors come from precomputed approaches only.
        fr.geoking.gaston.road.CompositeRoadGeometrySource(
            primary = get<fr.geoking.gaston.road.TileRoadGeometrySource>(),
            fallback = get<fr.geoking.gaston.road.BackendRoadGeometrySource>(),
        )
    }
    single {
        fr.geoking.gaston.road.RoomRoadGeometryRepository(
            delegate = get(named("compositeRoadGeometry")),
            roadCacheDao = get<fr.geoking.gaston.persistence.AppDatabase>().roadCacheDao()
        )
    }
    single {
        get<fr.geoking.gaston.persistence.AppDatabase>().radarCorridorDao()
    }
    single {
        fr.geoking.gaston.road.RoomRadarCorridorRepository(
            corridorDao = get()
        )
    }
    single { fr.geoking.gaston.aac.OsmRoadClassifier(get()) }
    single<PoiProvider>(named("overpass")) {
        OverpassProvider(get(), radiusKm = 5, limit = 100)
    }
    single { OpenVanCampClient(get()) }
    single<PoiProvider>(named("openvancamp")) {
        OpenVanCampProvider(openVanClient = get(), overpassClient = get(), radiusKm = 10, limit = 100)
    }
    single<PoiProvider>(named("spainminetur")) {
        SpainMineturProvider(get(), radiusKm = 10, limit = 50)
    }
    single<PoiProvider>(named("germanytankerkoenig")) {
        GermanyTankerkoenigProvider(get(), apiKey = BuildConfig.GERMANY_TANKERKOENIG_KEY, radiusKm = 10, limit = 50)
    }
    single<PoiProvider>(named("austriaecontrol")) {
        AustriaEControlProvider(get(), limit = 50)
    }
    single { BelgiumPetrolPricesClient(get()) }
    single<PoiProvider>(named("belgiumofficial")) {
        BelgiumOfficialProvider(belgiumClient = get(), overpassClient = get(), radiusKm = 10, limit = 50)
    }
    single { EiaPetroleumClient(get()) }
    single<PoiProvider>(named("usaeia")) {
        UsaEiaProvider(
            eiaClient = get(),
            overpassClient = get(),
            apiKey = BuildConfig.EIA_KEY,
            radiusKm = 15,
            limit = 100,
        )
    }
    single {
        val diskCache = fr.geoking.gaston.aac.AndroidTextFileCache(androidContext())
        val resolver = fr.geoking.gaston.aac.FranceRadarsCsvResolver(
            client = get(),
            fallbackUrl = FranceRadarsClient.DEFAULT_CSV_URL,
        )
        FranceRadarsClient(
            client = get(),
            diskCache = diskCache,
            csvResolver = resolver,
        )
    }
    single {
        LufopOpenSpeedCamClient(
            client = get(),
            apiKey = BuildConfig.LUFOP_API_KEY,
            diskCache = fr.geoking.gaston.aac.AndroidTextFileCache(androidContext()),
        )
    }
    single {
        val diskCache = fr.geoking.gaston.aac.AndroidTextFileCache(androidContext())
        LuxembourgRadarsClient(client = get(), diskCache = diskCache)
    }
    single { fr.geoking.gaston.aac.RadarOsmEnricher(get()) }
    single {
        fr.geoking.gaston.aac.DangerZoneRepository(
            franceRadarsClient = get(),
            lufopOpenSpeedCamClient = get(),
            luxembourgRadarsClient = get(),
            roadGeometryRepository = get<fr.geoking.gaston.road.RoomRoadGeometryRepository>(),
        )
    }
    single<PoiProvider>(named("franceradars")) {
        FranceRadarsProvider(get(), defaultRadiusKm = 25.0)
    }
    single<PoiProvider>(named("lufop_openspeedcam")) {
        LufopOpenSpeedCamProvider(get(), defaultRadiusKm = 100.0)
    }
    single<PoiProvider>(named("luxembourg_radars")) {
        LuxembourgRadarsProvider(get(), defaultRadiusKm = 25.0)
    }
    single { OpenMeteoWeatherGridClient(get()) }
    single { RainViewerMapsClient(get()) }
    single<PoiProvider>(named("open_meteo_weather")) {
        WeatherPoiProvider(get())
    }
    single { DataGouvCampingClient(get()) }
    single<PoiProvider>(named("datagouvcamping")) {
        val base = DataGouvCampingProvider(get(), radiusKm = 15, limit = 50)
        fr.geoking.gaston.poi.CircularGeofencedPoiProvider(
            delegate = base,
            centerLat = 43.5795,
            centerLon = 3.3684,
            radiusKm = 80.0
        )
    }
    single<PoiProvider>(named("selector")) {
        SelectorPoiProvider(
            routex = get(named("routex")),
            dataGouvPrixCarburant = get(named("datagouvprixcarburant")),
            gasApi = get(named("gasapi")),
            cloudflareFuelFr = get(named("cloudflare_fuel_fr")),
            dataGouv = get(named("datagouv")),
            ukCma = get(named("ukcma")),
            italyMimit = get(named("mimit")),
            sloveniaGorivaSi = get(named("gorivasi")),
            norwayDrivstoffAppen = get(named("drivstoffappen")),
            swedenDrivstoffAppen = get(named("drivstoffappen_se")),
            portugalDgeg = get(named("portugaldgeg")),
            netherlandsAnwb = get(named("netherlandsanwb")),
            denmarkFuelpricesDk = get(named("fuelpricesdk")),
            fuelo = get(named("fuelo")),
            australiaNswFuelCheck = get(named("nswfuelcheck")),
            australiaFuelWatch = get(named("australiafuelwatch")),
            australiaPetrolSpy = get(named("australiapetrolspy")),
            switzerlandComparis = get(named("switzerlandcomparis")),
            croatiaMzoe = get(named("croatiamzoe")),
            finlandPolttoaine = get(named("finlandpolttoaine")),
            greeceFuelGr = get(named("greecefuelgr")),
            irelandPickAPump = get(named("irelandpickapump")),
            moldovaAnre = get(named("moldovaanre")),
            romaniaPeco = get(named("romaniapeco")),
            serbiaNis = get(named("serbianis")),
            mexicoCre = get(named("mexicocre")),
            argentinaEnergia = get(named("argentinaenergia")),
            dataGouvElec = get(named("datagouvelec")),
            qualiCharge = get(named("qualicharge_provider")),
            gireve = get(named("gireve_provider")),
            irveFrCloudflareTiles = get(named("irve_fr_cloudflare_tiles")),
            atlante = get(named("atlante_provider")),
            freshmile = get(named("freshmile_provider")),
            openChargeMap = get(named("openchargemap")),
            chargy = get(named("chargy")),
            charGyUk = get(named("chargyuk")),
            fastned = get(named("fastned")),
            dkv = get(named("dkv")),
            ecoMovement = get(named("ecomovement")),
            openVanCamp = get(named("openvancamp")),
            spainMinetur = get(named("spainminetur")),
            germanyTankerkoenig = get(named("germanytankerkoenig")),
            austriaEControl = get(named("austriaecontrol")),
            belgiumOfficial = get(named("belgiumofficial")),
            usaEia = get(named("usaeia")),
            franceRadars = get(named("franceradars")),
            lufopOpenSpeedCam = get(named("lufop_openspeedcam")),
            luxembourgRadars = get(named("luxembourg_radars")),
            openMeteoWeather = get(named("open_meteo_weather")),
            openVanCampClient = get(),
            overpass = get(named("overpass")),
            dataGouvCamping = get(named("datagouvcamping")),
            poiCacheDao = get<fr.geoking.gaston.persistence.AppDatabase>().poiCacheDao(),
            supermarketEnrichRegionDao = get<fr.geoking.gaston.persistence.AppDatabase>().supermarketEnrichRegionDao(),
            osmFuelEnrichRegionDao = get<fr.geoking.gaston.persistence.AppDatabase>().osmFuelEnrichRegionDao(),
            settingsManager = get(),
            networkService = get(),
            historyRepo = get(),
        )
    }
    single { CommunityPoiStorage(androidContext()) }
    single { FavoritePoiStorage(androidContext()) }
    single<CommunityPoiRepository> { LocalCommunityPoiRepository(get()) }
    single<FavoritesRepository> { LocalFavoritesRepository(get()) }
    single<PoiProvider> {
        MergedPoiProvider(base = get(named("selector")), communityRepo = get())
    }

    // Borne availability: national NAPs where open; Eco-Movement OCPI as global fallback.
    single { BelibAvailabilityClient(get()) }
    single<BorneAvailabilityProvider>(named("belib")) {
        BelibAvailabilityProvider(get(), radiusKm = 10, limit = 100)
    }
    single { QualiChargeDynamiqueClient(get()) }
    single<BorneAvailabilityProvider>(named("qualicharge")) {
        WifiGatedBulkAvailabilityProvider(
            QualiChargeAvailabilityProvider(get(), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single<BorneAvailabilityProvider>(named("gireve")) {
        WifiGatedBulkAvailabilityProvider(
            GireveAvailabilityProvider(get(), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single { BelgiumNapAvailabilityClient(get()) }
    single<BorneAvailabilityProvider>(named("belgium_nap")) {
        WifiGatedBulkAvailabilityProvider(
            BelgiumNapAvailabilityProvider(get(), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single { DotNlAvailabilityClient(get()) }
    single<BorneAvailabilityProvider>(named("dotnl")) {
        WifiGatedBulkAvailabilityProvider(
            DotNlAvailabilityProvider(get(), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single { IchTankeStromAvailabilityClient(get()) }
    single<BorneAvailabilityProvider>(named("ich_tanke_strom")) {
        WifiGatedBulkAvailabilityProvider(
            IchTankeStromAvailabilityProvider(get(), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single { DigitrafficAfirAvailabilityClient(get()) }
    single<BorneAvailabilityProvider>(named("digitraffic_afir")) {
        WifiGatedBulkAvailabilityProvider(
            DigitrafficAfirAvailabilityProvider(get(), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single {
        AustriaEControlEvClient(
            client = get(),
            apiKey = BuildConfig.ECONTROL_EV_API_KEY,
            refererDomain = BuildConfig.ECONTROL_EV_REFERER_DOMAIN,
        )
    }
    single<BorneAvailabilityProvider>(named("austria_econtrol_ev")) {
        AustriaEControlEvAvailabilityProvider(get(), radiusKm = 15, limit = 200)
    }
    single {
        EipaAvailabilityClient(
            client = get(),
            exportKey = BuildConfig.EIPA_EXPORT_KEY.ifBlank {
                EipaAvailabilityClient.DEFAULT_EXPORT_KEY
            },
        )
    }
    single<BorneAvailabilityProvider>(named("eipa")) {
        WifiGatedBulkAvailabilityProvider(
            EipaAvailabilityProvider(get(), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single(named("nobil_nor_client")) {
        NobilClient(
            client = get(),
            apiKey = BuildConfig.NOBIL_API_KEY,
            countryCode = NobilClient.DEFAULT_COUNTRY_NOR,
        )
    }
    single<BorneAvailabilityProvider>(named("nobil_nor")) {
        WifiGatedBulkAvailabilityProvider(
            NobilAvailabilityProvider(get(named("nobil_nor_client")), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single(named("nobil_swe_client")) {
        NobilClient(
            client = get(),
            apiKey = BuildConfig.NOBIL_API_KEY,
            countryCode = NobilClient.COUNTRY_SWE,
        )
    }
    single<BorneAvailabilityProvider>(named("nobil_swe")) {
        WifiGatedBulkAvailabilityProvider(
            SwedenNobilAvailabilityProvider(get(named("nobil_swe_client")), radiusKm = 15, limit = 200),
            settingsManager = get(),
            networkService = get(),
        )
    }
    single { ItalyPunAvailabilityClient(get()) }
    single<BorneAvailabilityProvider>(named("italy_pun")) {
        ItalyPunAvailabilityProvider(get(), radiusKm = 15, limit = 200)
    }
    single {
        AfdcAvailabilityClient(
            client = get(),
            apiKey = BuildConfig.NREL_AFDC_KEY,
            country = "all",
        )
    }
    single<BorneAvailabilityProvider>(named("afdc")) {
        AfdcAvailabilityProvider(get(), radiusKm = 15, limit = 200)
    }
    single<BorneAvailabilityProviderFactory> {
        BorneAvailabilityProviderFactory(
            belibProvider = get(named("belib")),
            qualiChargeProvider = get(named("qualicharge")),
            gireveProvider = get(named("gireve")),
            belgiumNapProvider = get(named("belgium_nap")),
            ecoMovementProvider = if (BuildConfig.ECO_MOVEMENT_KEY.isBlank()) {
                null
            } else {
                EcoMovementAvailabilityProvider(get(), radiusKm = 15, limit = 100)
            },
            dotNlProvider = get(named("dotnl")),
            ichTankeStromProvider = get(named("ich_tanke_strom")),
            digitrafficAfirProvider = get(named("digitraffic_afir")),
            austriaEControlEvProvider = get(named("austria_econtrol_ev")),
            eipaProvider = get(named("eipa")),
            nobilNorProvider = get(named("nobil_nor")),
            nobilSweProvider = get(named("nobil_swe")),
            italyPunProvider = get(named("italy_pun")),
            afdcProvider = if (BuildConfig.NREL_AFDC_KEY.isBlank()) {
                null
            } else {
                get(named("afdc"))
            },
        )
    }

    // Traffic: Lux CITA (always), France Tipi/Bison Futé + TomTom (user-selectable for FR),
    // TomTom elsewhere. Selection via Settings → Sources → traffic (TipiBisonFute / TomTomTraffic).
    // Dedicated disk dir (filesDir/tipi/) for multi‑MB national DATEX dumps — not shared with AAC radars.
    // Bind as TextFileCache: BisonFute/Tipi clients inject TextFileCache?, not AndroidTextFileCache.
    single<fr.geoking.gaston.aac.TextFileCache>(named("tipi_disk_cache")) {
        fr.geoking.gaston.aac.AndroidTextFileCache(androidContext(), subdirectory = "tipi")
    }
    single {
        BisonFuteTrafficClient(
            client = get(),
            trafficRepository = getOrNull(),
        )
    }
    single { BisonFuteTrafficProvider(get(), trafficRepository = getOrNull()) }
    single(named("tipi_action_c")) {
        TipiRestrictedTrafficClient(
            client = get(),
            contentUrl = TipiRestrictedTrafficClient.ACTION_C_URL,
            username = BuildConfig.TIPI_USER,
            password = BuildConfig.TIPI_PASSWORD,
            trafficRepository = getOrNull(),
        )
    }
    single(named("tipi_action_b")) {
        TipiRestrictedTrafficClient(
            client = get(),
            contentUrl = TipiRestrictedTrafficClient.ACTION_B_URL,
            username = BuildConfig.TIPI_USER,
            password = BuildConfig.TIPI_PASSWORD,
            trafficRepository = getOrNull(),
        )
    }
    single(named("tipi_action_c_provider")) {
        TipiActionTrafficProvider(
            client = get(named("tipi_action_c")),
            providerId = TipiActionTrafficProvider.ACTION_C_ID,
            trafficRepository = getOrNull(),
        )
    }
    single(named("tipi_action_b_provider")) {
        TipiActionTrafficProvider(
            client = get(named("tipi_action_b")),
            providerId = TipiActionTrafficProvider.ACTION_B_ID,
            trafficRepository = getOrNull(),
        )
    }
    single {
        // Concrete types: Koin does not bind interface TrafficProvider for these singles.
        FranceTrafficProvider(
            openProvider = get<BisonFuteTrafficProvider>(),
            actionB = get<TipiActionTrafficProvider>(named("tipi_action_b_provider")),
            actionC = get<TipiActionTrafficProvider>(named("tipi_action_c_provider")),
        )
    }
    single { TrafficPolygonEnricher(getOrNull(), getOrNull()) }
    single { CitaGeoJsonTrafficClient(get()) }
    single { CitaTrafficProvider(get()) }
    single { TomTomTrafficClient(get()) }
    single { TomTomTrafficProvider(get(), BuildConfig.TOMTOM_KEY) }
    single<TrafficProviderFactory> {
        val franceBbox = GeographicRegion.Bbox(
            BisonFuteTrafficProvider.FRANCE_LAT_MIN,
            BisonFuteTrafficProvider.FRANCE_LON_MIN,
            BisonFuteTrafficProvider.FRANCE_LAT_MAX,
            BisonFuteTrafficProvider.FRANCE_LON_MAX
        )
        val tomtom = get<TomTomTrafficProvider>()
        TrafficProviderFactory(
            listOf(
                TrafficProviderRegistration(
                    region = GeographicRegion.Bbox(49.4, 5.7, 50.2, 6.6),
                    provider = get<CitaTrafficProvider>(),
                    selectionKey = PoiProviderType.CitaTraffic,
                ),
                TrafficProviderRegistration(
                    region = franceBbox,
                    provider = get<FranceTrafficProvider>(),
                    selectionKey = PoiProviderType.TipiBisonFute,
                ),
                TrafficProviderRegistration(
                    region = franceBbox,
                    provider = tomtom,
                    selectionKey = PoiProviderType.TomTomTraffic,
                ),
                TrafficProviderRegistration(
                    region = GeographicRegion.Everywhere,
                    provider = tomtom,
                    selectionKey = PoiProviderType.TomTomTraffic,
                ),
            )
        )
    }

    // Geocoding for weather place names (global; no API key).
    single { OpenMeteoGeocodingClient(get()) }

    // Weather: MET Norway (Nordic), Open-Meteo Meteo-France blend (France + Corsica), Open-Meteo default elsewhere.
    single<WeatherProvider>(named("weather_met_norway")) {
        MetNorwayWeatherProvider(get())
    }
    single<WeatherProvider>(named("weather_open_meteo_fr")) {
        OpenMeteoWeatherProvider(
            get(),
            providerId = "open_meteo_meteofrance",
            models = "meteofrance_seamless"
        )
    }
    single<WeatherProvider>(named("weather_open_meteo")) {
        OpenMeteoWeatherProvider(get(), providerId = "open_meteo", models = null)
    }
    single<WeatherProviderFactory> {
        WeatherProviderFactory(
            listOf(
                GeographicRegion.Bbox(latMin = 55.0, lonMin = -10.0, latMax = 72.0, lonMax = 35.0) to get(named("weather_met_norway")),
                GeographicRegion.Bbox(latMin = 41.0, lonMin = -5.5, latMax = 51.6, lonMax = 10.0) to get(named("weather_open_meteo_fr")),
                GeographicRegion.Everywhere to get(named("weather_open_meteo"))
            )
        )
    }

    single { OsrmRoutingClient(get()) }
    single<RoutingClient> { get<OsrmRoutingClient>() }
    single<RoutePlanner> { RoutePlanner(get()) }

    // Transit (bus/tram): location-based provider selection (France, Luxembourg, Belgium).
    single<TransitProvider>(named("fr_ratp")) { FranceTransitProvider(get()) }
    single<TransitProvider>(named("lu_mobiliteit")) {
        LuxembourgTransitProvider(get(), BuildConfig.MOBILITEIT_LUXEMBOURG_KEY)
    }
    single<TransitProvider>(named("be_stib")) { BelgiumTransitProvider(get()) }
    single<List<TransitProvider>>(named("transitProviders")) {
        listOf(get(named("fr_ratp")), get(named("lu_mobiliteit")), get(named("be_stib")))
    }
    single { TransitApiSelector(get(named("transitProviders"))) }
    single { TransitAggregator(get(named("transitProviders")), get()) }

    // Parking POIs: LiveParking + ParkAPI + OSM, aggregated via factory
    single<ParkingProviderFactory> { ParkingProviderFactory(get(), get()) }
    single<ParkingAggregator> { get<ParkingProviderFactory>().createAggregator() }

    single { OpenTollDataHelper(androidContext(), get()) }
    single<TollCalculator> {
        val settingsManager = get<fr.geoking.gaston.SettingsManager>()
        TollCalculator(dataSource = {
            val path = settingsManager.settings.value.tollDataPath ?: return@TollCalculator null
            val file = java.io.File(path)
            if (!file.exists()) return@TollCalculator null
            OpenTollDataParser.parse(file.readText())
        })
    }
    single {
        GastonTollApiClient(
            client = get(),
            baseUrl = BuildConfig.GASTON_API_BASE_URL,
            apiKey = BuildConfig.GASTON_API_KEY,
        )
    }
    single {
        val settingsManager = get<fr.geoking.gaston.SettingsManager>()
        TollEstimateService(
            localCalculator = get(),
            backendClient = get(),
            useBackend = { settingsManager.settings.value.useBackendTollEstimate },
        )
    }
    single { TollRouteComparer(get()) }
}

/** All map/route dependencies resolved after [MapModuleLoader.ensureLoaded]. */
data class MapDeps(
    val poiProvider: PoiProvider,
    val availabilityProviderFactory: BorneAvailabilityProviderFactory,
    val communityRepo: CommunityPoiRepository,
    val favoritesRepo: FavoritesRepository,
    val trafficProviderFactory: TrafficProviderFactory,
    val weatherProviderFactory: WeatherProviderFactory,
    val routePlanner: RoutePlanner,
    val routingClient: RoutingClient,
    val tollCalculator: TollCalculator,
    val tollEstimateService: TollEstimateService,
    val tollRouteComparer: TollRouteComparer,
    val osrmRoutingClient: OsrmRoutingClient,
    val geocodingClient: GeocodingClient,
    val dangerZoneRepository: fr.geoking.gaston.aac.DangerZoneRepository,
)

/**
 * Loads [mapModule] only when needed (e.g. when user opens the map). Call from a [org.koin.core.component.KoinComponent]
 * before resolving any map-related dependency, or use [ensureLoaded] and then resolve via Koin.
 */
object MapModuleLoader {

    @Volatile
    private var loadedKoin: org.koin.core.Koin? = null

    private val lock = Any()

    /** True after [ensureLoaded] has registered [mapModule] in the current Koin process. */
    fun isLoaded(): Boolean = loadedKoin != null && loadedKoin === org.koin.core.context.GlobalContext.getOrNull()

    fun ensureLoaded() {
        val current = org.koin.core.context.GlobalContext.getOrNull() ?: return
        if (loadedKoin === current) return
        synchronized(lock) {
            val koin = org.koin.core.context.GlobalContext.getOrNull() ?: return
            if (loadedKoin === koin) return
            android.util.Log.d("MapModuleLoader", "Loading map module (first map open)")
            org.koin.core.context.loadKoinModules(mapModule)
            loadedKoin = koin
        }
    }

    /** For unit tests that [org.koin.core.context.stopKoin] and restart. */
    internal fun resetForTests() {
        synchronized(lock) {
            loadedKoin = null
        }
    }
}
