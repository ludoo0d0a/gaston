package fr.geoking.gaston.config

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildConfigPropResolverTest {

    @Test
    fun blankEnvFallsThroughToDefaultBaseUrl() {
        val url = BuildConfigPropResolver.resolve(
            fromLocal = null,
            fromEnv = "", // unset GitHub secret → empty string
            default = BuildConfigPropResolver.DEFAULT_GASTON_API_BASE_URL,
        )
        assertEquals(BuildConfigPropResolver.DEFAULT_GASTON_API_BASE_URL, url)
    }

    @Test
    fun blankLocalFallsThroughToEnvThenDefault() {
        assertEquals(
            "https://from.env",
            BuildConfigPropResolver.resolve(fromLocal = "  ", fromEnv = "https://from.env", default = "https://default"),
        )
        assertEquals(
            "https://default",
            BuildConfigPropResolver.resolve(fromLocal = "", fromEnv = null, default = "https://default"),
        )
    }

    @Test
    fun localWinsOverEnv() {
        assertEquals(
            "https://local",
            BuildConfigPropResolver.resolve(
                fromLocal = "https://local",
                fromEnv = "https://env",
                default = BuildConfigPropResolver.DEFAULT_GASTON_API_BASE_URL,
            ),
        )
    }

    @Test
    fun blankKeyStaysBlankWithoutDefault() {
        assertEquals(
            "",
            BuildConfigPropResolver.resolve(fromLocal = null, fromEnv = "", default = ""),
        )
    }
}
