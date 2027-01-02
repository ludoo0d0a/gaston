package fr.geoking.gaston.auto.map

import androidx.car.app.CarContext
import androidx.car.app.Screen
import fr.geoking.gaston.CarMapMode
import fr.geoking.gaston.R
import fr.geoking.gaston.SettingsManager
import fr.geoking.gaston.auto.map.mapsforge.MapsforgePoiScreen
import fr.geoking.gaston.di.MapDeps

/** [Screen.setMarker] id so settings can [androidx.car.app.ScreenManager.popTo] the live map. */
const val AA_MAP_SCREEN_MARKER = "gaston_aa_map"

/** Creates the Android Auto map [Screen] for the current [CarMapMode]. */
object AutoMapScreenFactory {

    fun createMapPoiScreen(
        carContext: CarContext,
        mapDeps: MapDeps,
        settingsManager: SettingsManager,
        title: String = carContext.getString(R.string.dashboard_nearby_stations),
        /** Session-only override (e.g. temporary Custom after MapLibre style failure). Does not persist. */
        modeOverride: CarMapMode? = null,
    ): Screen {
        val screen = when (modeOverride ?: settingsManager.settings.value.carMapMode) {
            CarMapMode.Native -> NativeMapPoiScreen(
                carContext = carContext,
                poiProvider = mapDeps.poiProvider,
                availabilityProviderFactory = mapDeps.availabilityProviderFactory,
                settingsManager = settingsManager,
                communityRepo = mapDeps.communityRepo,
                favoritesRepo = mapDeps.favoritesRepo,
                title = title,
                mapDeps = mapDeps,
            )
            CarMapMode.Raster -> CustomMapPoiScreen(
                carContext = carContext,
                poiProvider = mapDeps.poiProvider,
                availabilityProviderFactory = mapDeps.availabilityProviderFactory,
                settingsManager = settingsManager,
                routePlanner = mapDeps.routePlanner,
                routingClient = mapDeps.routingClient,
                tollCalculator = mapDeps.tollCalculator,
                trafficProviderFactory = mapDeps.trafficProviderFactory,
                geocodingClient = mapDeps.geocodingClient,
                communityRepo = mapDeps.communityRepo,
                favoritesRepo = mapDeps.favoritesRepo,
                title = title,
                mapDeps = mapDeps,
            )
            CarMapMode.MapLibreMapSnapshotter ->
                mapLibreScreen(carContext, mapDeps, settingsManager, title, CanvasMapModeConfig.mapLibreSnapshotter(carContext))
            CarMapMode.MapLibreVirtualDisplay ->
                mapLibreScreen(carContext, mapDeps, settingsManager, title, CanvasMapModeConfig.mapLibreVirtualDisplay(carContext))
            // TODO(MapLibreEglDirect): native EGL pipeline not implemented; use the VirtualDisplay path meanwhile.
            CarMapMode.MapLibreEglDirect ->
                mapLibreScreen(carContext, mapDeps, settingsManager, title, CanvasMapModeConfig.mapLibreVirtualDisplay(carContext))
            CarMapMode.Mapbox ->
                mapLibreScreen(carContext, mapDeps, settingsManager, title, CanvasMapModeConfig.mapbox(carContext))
            CarMapMode.Mapsforge -> MapsforgePoiScreen(
                carContext = carContext,
                poiProvider = mapDeps.poiProvider,
                availabilityProviderFactory = mapDeps.availabilityProviderFactory,
                settingsManager = settingsManager,
                routePlanner = mapDeps.routePlanner,
                routingClient = mapDeps.routingClient,
                tollCalculator = mapDeps.tollCalculator,
                trafficProviderFactory = mapDeps.trafficProviderFactory,
                geocodingClient = mapDeps.geocodingClient,
                communityRepo = mapDeps.communityRepo,
                favoritesRepo = mapDeps.favoritesRepo,
                title = title,
                mapDeps = mapDeps,
            )
        }
        screen.setMarker(AA_MAP_SCREEN_MARKER)
        return screen
    }

    private fun mapLibreScreen(
        carContext: CarContext,
        mapDeps: MapDeps,
        settingsManager: SettingsManager,
        title: String,
        config: CanvasMapModeConfig,
    ): Screen = MapLibrePoiScreen(
        carContext = carContext,
        poiProvider = mapDeps.poiProvider,
        availabilityProviderFactory = mapDeps.availabilityProviderFactory,
        settingsManager = settingsManager,
        routePlanner = mapDeps.routePlanner,
        routingClient = mapDeps.routingClient,
        tollCalculator = mapDeps.tollCalculator,
        trafficProviderFactory = mapDeps.trafficProviderFactory,
        geocodingClient = mapDeps.geocodingClient,
        communityRepo = mapDeps.communityRepo,
        favoritesRepo = mapDeps.favoritesRepo,
        title = title,
        canvasMapModeConfig = config,
        mapDeps = mapDeps,
    )
}
