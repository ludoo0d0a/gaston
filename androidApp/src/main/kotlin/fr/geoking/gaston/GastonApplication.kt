package fr.geoking.gaston

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.google.android.gms.ads.MobileAds
import fr.geoking.gaston.diagnostics.DiagnosticsPersistence
import fr.geoking.gaston.di.appModule
import fr.geoking.gaston.feature.location.LocationHelper
import fr.geoking.gaston.premium.RevenueCatInitializer
import fr.geoking.gaston.radar.RadarCorridorStore
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import java.util.concurrent.atomic.AtomicInteger

class GastonApplication : Application() {

    private val startedActivityCount = AtomicInteger(0)

    override fun onCreate() {
        super.onCreate()
        setupUncaughtExceptionHandler()
        setupCorridorForegroundTracking()
        android.util.Log.d("GastonApplication", "onCreate start")
        try {
            // Dev overrides must load before any FeatureFlag reads (settings, map backends).
            FeatureFlagOverridesStore.load(this)

            // Initialize MapLibre singleton globally
            try {
                org.maplibre.android.MapLibre.getInstance(this)
            } catch (e: Throwable) {
                android.util.Log.e("GastonApplication", "MapLibre init failed", e)
            }

            // Safe to call once; uses test ids by default unless overridden by local.properties/env
            fr.geoking.gaston.shared.logging.DebugLogPayloadCache.storage =
                fr.geoking.gaston.feature.logging.AndroidDebugPayloadStorage(this)
            MobileAds.initialize(this)
            RevenueCatInitializer.initialize(this, BuildConfig.REVENUECAT_API_KEY)
            startKoin {
                androidContext(this@GastonApplication)
                modules(appModule)
            }
            android.util.Log.d("GastonApplication", "Koin started OK")
        } catch (e: Throwable) {
            initError = e
            android.util.Log.e("GastonApplication", "Koin/DI init failed", e)
        }

        if (BuildConfig.IS_PLAYSTORE_DISTRIBUTION) {
            try {
                MobileAds.initialize(this) {}
            } catch (e: Throwable) {
                android.util.Log.e("GastonApplication", "AdMob init failed", e)
            }
        }
    }

    /**
     * Tracks process-visible Activities so corridor loads do not poll while backgrounded.
     * Android Auto Car sessions are separate; phone/map Activity start/stop is enough for
     * the phone map path that drives [RadarCorridorStore.request].
     */
    private fun setupCorridorForegroundTracking() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (startedActivityCount.getAndIncrement() == 0) {
                    RadarCorridorStore.setAppInForeground(true)
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (startedActivityCount.decrementAndGet() <= 0) {
                    startedActivityCount.set(0)
                    RadarCorridorStore.setAppInForeground(false)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun setupUncaughtExceptionHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // On some devices Play Services reports LocationServices.API as unavailable by
            // throwing ApiException 17 on GoogleApiHandler (uncaught). Do not kill the process;
            // LocationHelper already falls back to LocationManager after this.
            if (isIgnorableLocationServicesCrash(thread, throwable)) {
                android.util.Log.w(
                    "GastonApplication",
                    "Ignoring uncaught LocationServices ApiException on ${thread.name}",
                    throwable
                )
                LocationHelper.markFusedLocationUnavailable()
                return@setDefaultUncaughtExceptionHandler
            }
            try {
                android.util.Log.e("GastonApplication", "Uncaught exception in thread ${thread.name}", throwable)
                DiagnosticsPersistence.persistCrash(this, throwable)
            } catch (e: Throwable) {
                android.util.Log.e("GastonApplication", "Failed to log uncaught exception", e)
            } finally {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun isIgnorableLocationServicesCrash(thread: Thread, throwable: Throwable): Boolean {
        if (!thread.name.startsWith("GoogleApiHandler")) return false
        return LocationHelper.isLocationServicesUnavailable(throwable)
    }

    companion object {
        /** Set when startKoin or module init fails; MainActivity shows this instead of crashing. */
        @Volatile
        var initError: Throwable? = null
            private set
    }
}
