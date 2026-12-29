package fr.geoking.gaston.auto.map.maplibre

import android.util.Log
import fr.geoking.gaston.BuildConfig

/**
 * Debug-only MapLibre AA VirtualDisplay metrics. Never drawn on the car surface
 * (Android Auto: controls/HUD belong in templates; surface is map content only).
 * Emits logcat lines when [BuildConfig.DEBUG] is true.
 */
object MapLibreAaDebugMetrics {
    private const val TAG = "MapLibreAaMetrics"

    @Volatile
    var attachStartedAtMs: Long = 0L
        private set

    @Volatile
    var timeToFirstStyleMs: Long? = null
        private set

    @Volatile
    var frameCount: Int = 0
        private set

    @Volatile
    var slowFrameCount: Int = 0
        private set

    private var windowStartMs: Long = 0L
    private var framesInWindow: Int = 0

    fun onAttachStarted() {
        if (!BuildConfig.DEBUG) return
        attachStartedAtMs = System.currentTimeMillis()
        timeToFirstStyleMs = null
        frameCount = 0
        slowFrameCount = 0
        windowStartMs = attachStartedAtMs
        framesInWindow = 0
        Log.i(TAG, "attach started")
    }

    fun onStyleLoaded() {
        if (!BuildConfig.DEBUG) return
        val start = attachStartedAtMs
        if (start > 0L && timeToFirstStyleMs == null) {
            timeToFirstStyleMs = System.currentTimeMillis() - start
            Log.i(TAG, "timeToFirstStyleMs=$timeToFirstStyleMs")
        }
    }

    /**
     * @param encodingTimeMs encoding duration from MapLibre frame callback when available
     */
    fun onFrame(fullyRendered: Boolean, encodingTimeMs: Double) {
        if (!BuildConfig.DEBUG) return
        frameCount++
        framesInWindow++
        if (encodingTimeMs > 33.0) {
            slowFrameCount++
        }
        val now = System.currentTimeMillis()
        if (now - windowStartMs >= 5_000L) {
            val elapsedSec = (now - windowStartMs).coerceAtLeast(1L) / 1000.0
            val fps = framesInWindow / elapsedSec
            Log.i(
                TAG,
                "fps≈${"%.1f".format(fps)} frames=$frameCount slow=$slowFrameCount " +
                    "fullyRendered=$fullyRendered lastEncodeMs=${"%.1f".format(encodingTimeMs)} " +
                    "ttfs=$timeToFirstStyleMs",
            )
            windowStartMs = now
            framesInWindow = 0
        }
    }

    fun reset() {
        attachStartedAtMs = 0L
        timeToFirstStyleMs = null
        frameCount = 0
        slowFrameCount = 0
        windowStartMs = 0L
        framesInWindow = 0
    }
}
