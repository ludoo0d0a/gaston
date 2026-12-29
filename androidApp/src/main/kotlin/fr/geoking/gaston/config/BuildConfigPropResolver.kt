package fr.geoking.gaston.config

/**
 * Mirrors `androidApp/build.gradle.kts` `prop()` resolution.
 *
 * Unset GitHub secrets arrive as empty strings in CI env. Blank values must fall through
 * to [default] (e.g. [GASTON_API_BASE_URL]), not win over it.
 */
object BuildConfigPropResolver {
    fun resolve(fromLocal: String?, fromEnv: String?, default: String = ""): String =
        fromLocal?.takeIf { it.isNotBlank() }
            ?: fromEnv?.takeIf { it.isNotBlank() }
            ?: default

    const val DEFAULT_GASTON_API_BASE_URL = "https://gaston-api.ludovic-valente.workers.dev"
}
