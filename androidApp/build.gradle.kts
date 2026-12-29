import com.android.build.api.dsl.ApplicationExtension
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ksp)
}

// Only apply Google Services / Crashlytics when the local (uncommitted) google-services.json is present.
// This keeps CI/clean checkouts buildable without secrets.
// Must run after plugins {} so project.file() resolves against the androidApp module dir
// (java.io.File("…") would use Gradle user.dir / repo root and miss the file).
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
    apply(plugin = "com.google.firebase.crashlytics")
}

configure<ApplicationExtension> {
    namespace = "fr.geoking.gaston"
    compileSdk = 37

    defaultConfig {
        applicationId = "fr.geoking.gaston"
        minSdk = 26
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
        targetSdk = 36
        val localProps = rootProject.file("local.properties").takeIf { it.exists() }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }
        } ?: Properties()
        // Keys: local.properties first, then env (CI must set env on the step that runs Gradle, e.g. GOOGLE_MAPS_KEY).
        // Blank env (unset GitHub secret → "") must not bypass [default] — keep in sync with
        // [fr.geoking.gaston.config.BuildConfigPropResolver].
        fun prop(key: String, default: String = ""): String {
            val fromLocal = localProps.getProperty(key)?.takeIf { it.isNotBlank() }
            val fromEnv = System.getenv(key)?.takeIf { it.isNotBlank() }
            return fromLocal ?: fromEnv ?: default
        }

        // Sanitize for Java string literal: trim, strip newlines, escape backslash and double-quote
        fun sanitizeBuildConfigString(s: String): String =
            s.trim().replace("\\", "\\\\").replace("\"", "\\\"").replace(Regex("[\r\n]+"), " ")
        // GeoKing / geoking-ci: VERSION_CODE/NAME from CI env, else playstore/version.properties.
        val versionProps = Properties().apply {
            rootProject.file("playstore/version.properties").takeIf { it.exists() }
                ?.inputStream()?.use { load(it) }
        }
        val computedVersionCode = (
            System.getenv("VERSION_CODE")?.takeIf { it.isNotBlank() }
                ?: prop("VERSION_CODE").takeIf { it.isNotEmpty() }
                ?: versionProps.getProperty("versionCode")
                ?: "1"
        ).toInt()
        val baseVersionName = (
            System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() }
                ?: prop("VERSION_NAME").takeIf { it.isNotEmpty() }
                ?: versionProps.getProperty("versionName")
                ?: "1.0"
        ).removePrefix("v")
        // Play / About: semver + build, e.g. 1.0.0.345 (idempotent if already suffixed).
        val computedVersionName =
            if (baseVersionName.endsWith(".$computedVersionCode")) baseVersionName
            else "$baseVersionName.$computedVersionCode"
        versionCode = computedVersionCode
        versionName = computedVersionName
        buildConfigField("int", "VERSION_CODE", "$computedVersionCode")
        buildConfigField("String", "VERSION_NAME", "\"$computedVersionName\"")
        val buildDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        buildConfigField("String", "BUILD_DATE", "\"$buildDate\"")

        // TEMP: force developer UI on for all variants (including playstore). Revert before shipping.
        buildConfigField("boolean", "DEBUG_DEV", "true")

        // Optional: GitHub PAT for in-app GitHub features (user can also configure at runtime).
        val githubToken = sanitizeBuildConfigString(prop("GITHUB_TOKEN"))
        val googleWebClientId = sanitizeBuildConfigString(
            prop("GOOGLE_WEB_CLIENT_ID").ifEmpty { prop("WEB_CLIENT_ID") }
        )
        val mobiliteitLuxembourgKey = sanitizeBuildConfigString(prop("MOBILITEIT_LUXEMBOURG_KEY"))
        val tomtomKey = sanitizeBuildConfigString(prop("TOMTOM_KEY"))
        val tipiUser = sanitizeBuildConfigString(prop("TIPI_USER"))
        val tipiPassword = sanitizeBuildConfigString(prop("TIPI_PASSWORD"))
        val openChargeMapKey = sanitizeBuildConfigString(prop("OPENCHARGEMAP_KEY"))
        val lufopApiKey = sanitizeBuildConfigString(prop("LUFOP_API_KEY"))
        val chargyApiKey = sanitizeBuildConfigString(prop("CHARGY_API_KEY"))
        val germanyTankerkoenigKey = sanitizeBuildConfigString(prop("GERMANY_TANKERKOENIG_KEY"))
        val fastnedUkKey = sanitizeBuildConfigString(prop("FASTNED_UK_KEY"))
        val romaniaPecoApplicationId = sanitizeBuildConfigString(prop("ROMANIA_PECO_APPLICATION_ID"))
        val romaniaPecoClientKey = sanitizeBuildConfigString(prop("ROMANIA_PECO_CLIENT_KEY"))
        val dkvSubscriptionKey = sanitizeBuildConfigString(prop("DKV_SUBSCRIPTION_KEY"))
        val dkvAuthorization = sanitizeBuildConfigString(prop("DKV_AUTHORIZATION"))
        val ecoMovementKey = sanitizeBuildConfigString(prop("ECO_MOVEMENT_KEY"))
        val nobilApiKey = sanitizeBuildConfigString(prop("NOBIL_API_KEY"))
        val econtrolEvApiKey = sanitizeBuildConfigString(prop("ECONTROL_EV_API_KEY"))
        val econtrolEvRefererDomain = sanitizeBuildConfigString(prop("ECONTROL_EV_REFERER_DOMAIN"))
        val eipaExportKey = sanitizeBuildConfigString(prop("EIPA_EXPORT_KEY"))
        val revenueCatApiKey = sanitizeBuildConfigString(prop("REVENUECAT_API_KEY"))
        val fuelpricesDkKey = sanitizeBuildConfigString(prop("FUELPRICES_DK_KEY"))
        val nswFuelCheckKey = sanitizeBuildConfigString(prop("NSW_FUELCHECK_KEY"))
        val nswFuelCheckSecret = sanitizeBuildConfigString(prop("NSW_FUELCHECK_SECRET"))
        val eiaKey = sanitizeBuildConfigString(prop("EIA_KEY"))
        val nrelAfdcKey = sanitizeBuildConfigString(prop("NREL_AFDC_KEY"))
        val maptilerKey = sanitizeBuildConfigString(prop("MAPTILER_KEY"))
        val gastonApiKey = sanitizeBuildConfigString(prop("GASTON_API_KEY"))
        val gastonApiBaseUrl = sanitizeBuildConfigString(
            prop("GASTON_API_BASE_URL", "https://gaston-api.ludovic-valente.workers.dev")
        )
        val mapsApiKey = sanitizeBuildConfigString(prop("GOOGLE_MAPS_KEY"))
        manifestPlaceholders["googleMapsApiKey"] = mapsApiKey
        // Exposed for Maps Static API placeholders (Preview / Robolectric screenshots).
        buildConfigField("String", "GOOGLE_MAPS_KEY", "\"$mapsApiKey\"")

        // AdMob (Play Store): defaults to Google-provided test IDs when not configured.
        // Keep these out of git by putting them in local.properties or CI env.
        val admobAppId = sanitizeBuildConfigString(
            prop("ADMOB_APP_ID", "ca-app-pub-3940256099942544~3347511713")
        )
        val admobBannerAdUnitId = sanitizeBuildConfigString(
            prop("ADMOB_BANNER_UNIT_ID", "ca-app-pub-3940256099942544/6300978111")
        )
        manifestPlaceholders["admobAppId"] = admobAppId
        buildConfigField("String", "ADMOB_BANNER_UNIT_ID", "\"$admobBannerAdUnitId\"")

        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
        buildConfigField("String", "GITHUB_TOKEN", "\"$githubToken\"")
        buildConfigField("String", "MOBILITEIT_LUXEMBOURG_KEY", "\"$mobiliteitLuxembourgKey\"")
        buildConfigField("String", "TOMTOM_KEY", "\"$tomtomKey\"")
        buildConfigField("String", "TIPI_USER", "\"$tipiUser\"")
        buildConfigField("String", "TIPI_PASSWORD", "\"$tipiPassword\"")
        buildConfigField("String", "OPENCHARGEMAP_KEY", "\"$openChargeMapKey\"")
        buildConfigField("String", "LUFOP_API_KEY", "\"$lufopApiKey\"")
        buildConfigField("String", "CHARGY_API_KEY", "\"$chargyApiKey\"")
        buildConfigField("String", "GERMANY_TANKERKOENIG_KEY", "\"$germanyTankerkoenigKey\"")
        buildConfigField("String", "FASTNED_UK_KEY", "\"$fastnedUkKey\"")
        buildConfigField("String", "ROMANIA_PECO_APPLICATION_ID", "\"$romaniaPecoApplicationId\"")
        buildConfigField("String", "ROMANIA_PECO_CLIENT_KEY", "\"$romaniaPecoClientKey\"")
        buildConfigField("String", "DKV_SUBSCRIPTION_KEY", "\"$dkvSubscriptionKey\"")
        buildConfigField("String", "DKV_AUTHORIZATION", "\"$dkvAuthorization\"")
        buildConfigField("String", "ECO_MOVEMENT_KEY", "\"$ecoMovementKey\"")
        buildConfigField("String", "NOBIL_API_KEY", "\"$nobilApiKey\"")
        buildConfigField("String", "ECONTROL_EV_API_KEY", "\"$econtrolEvApiKey\"")
        buildConfigField("String", "ECONTROL_EV_REFERER_DOMAIN", "\"$econtrolEvRefererDomain\"")
        buildConfigField("String", "EIPA_EXPORT_KEY", "\"$eipaExportKey\"")
        buildConfigField("String", "REVENUECAT_API_KEY", "\"$revenueCatApiKey\"")
        buildConfigField("String", "FUELPRICES_DK_KEY", "\"$fuelpricesDkKey\"")
        buildConfigField("String", "NSW_FUELCHECK_KEY", "\"$nswFuelCheckKey\"")
        buildConfigField("String", "NSW_FUELCHECK_SECRET", "\"$nswFuelCheckSecret\"")
        buildConfigField("String", "EIA_KEY", "\"$eiaKey\"")
        buildConfigField("String", "NREL_AFDC_KEY", "\"$nrelAfdcKey\"")
        buildConfigField("String", "MAPTILER_KEY", "\"$maptilerKey\"")
        buildConfigField("String", "GASTON_API_KEY", "\"$gastonApiKey\"")
        buildConfigField("String", "GASTON_API_BASE_URL", "\"$gastonApiBaseUrl\"")
        buildConfigField("String", "ADMOB_BANNER_ID", "\"$admobBannerAdUnitId\"")

        // Required for Google Play Services Maps (references legacy Apache HTTP classes removed from Android 9+)
        useLibrary("org.apache.http.legacy")
    }

    // TEMP: debug_dev prop/env ignored while DEBUG_DEV is forced true for all flavors.
    // Restore local.properties / gradle.properties / CI resolution when reverting the force.

    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            // The "full" variant includes more experimental features or categories not allowed by Play Store POI policy.
            buildConfigField("boolean", "IS_PLAYSTORE_DISTRIBUTION", "false")
            // Internal builds may exercise AAC alerts (still off by default in settings).
            buildConfigField("boolean", "AAC_ALERTS_AVAILABLE", "true")
            buildConfigField("boolean", "AAC_ALERTS_KILL_SWITCH", "false")
            // TEMP: forced true above in defaultConfig; keep flavor override in sync.
            buildConfigField("boolean", "DEBUG_DEV", "true")
        }
        create("playstore") {
            dimension = "distribution"
            // The "playstore" variant is restricted to POI category to satisfy Google Play Car App Library requirements.
            buildConfigField("boolean", "IS_PLAYSTORE_DISTRIBUTION", "true")
            // Level A reached: opt-in AAC allowed on Play (still default OFF in settings).
            buildConfigField("boolean", "AAC_ALERTS_AVAILABLE", "true")
            // Emergency kill: set true in a hotfix build to disable AAC alerts without removing the APK.
            buildConfigField("boolean", "AAC_ALERTS_KILL_SWITCH", "false")
            // TEMP: force developer UI on playstore too. Revert to false before shipping AABs.
            buildConfigField("boolean", "DEBUG_DEV", "true")
        }
    }

    // geoking-ci / local build-and-publish: KEYSTORE_FILE + passwords via env.
    // Absent locally → release stays unsigned; CI injects the upload keystore.
    val keystorePath = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
            // Android Auto: home lists every screen for DHU / car testing; release uses a shorter hub.
            buildConfigField("boolean", "AUTO_DASHBOARD_DEV_MODE", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            buildConfigField("boolean", "AUTO_DASHBOARD_DEV_MODE", "false")
            if (keystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }



    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    packaging {
        resources {
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/DEPENDENCIES"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        baseline = file("lint-baseline.xml")
        // Ensure we lint transitive dependencies too (incl. bundled native .so from AARs),
        // which is required to catch 16KB page-size alignment issues early.
        checkDependencies = true
    }

}

// Fichier de désobscurcissement (mapping R8) associé à l’App Bundle.
// Après un bundle*Release, le mapping est copié dans build/deobfuscation/
// pour upload Play Console ou crash reporting.
afterEvaluate {
    // Lint UAST analysis can crash when it races Kotlin compile (AGP/Kotlin 2.3); run after compile.
    tasks.matching { it.name.startsWith("lintAnalyze") }.configureEach {
        mustRunAfter(tasks.matching { it.name.startsWith("compile") })
    }

    val appExt = extensions.getByType(com.android.build.api.dsl.ApplicationExtension::class.java)
    val versionName = appExt.defaultConfig.versionName ?: "unknown"
    val copyMappings = tasks.register("copyReleaseMappings") {
        doLast {
            val buildDir = layout.buildDirectory.get().asFile
            val mappingRoot = buildDir.resolve("outputs/mapping")
            val destDir = buildDir.resolve("deobfuscation")
            if (!mappingRoot.isDirectory) return@doLast
            mappingRoot.listFiles()?.filter { it.isDirectory }?.forEach { variantDir ->
                val mappingFile = File(variantDir, "mapping.txt")
                if (mappingFile.exists()) {
                    destDir.mkdirs()
                    val dest = File(destDir, "mapping-${variantDir.name}-$versionName.txt")
                    mappingFile.copyTo(dest, overwrite = true)
                    logger.lifecycle("Mapping copié: ${dest.absolutePath}")
                }
            }
        }
    }
    tasks.matching { it.name.startsWith("bundle") && it.name.endsWith("Release") }.configureEach {
        finalizedBy(copyMappings)
    }
}

dependencies {
    implementation(project(":shared"))
    val gkToolsPresent = System.getenv("GK_TOOLS") != null ||
        listOf("geoking-tools", "../geoking-tools", "../../geoking-tools")
            .map { rootProject.file(it) }
            .any { it.resolve("android").isDirectory }
    if (gkToolsPresent) {
        implementation(project(":debug-bar"))
        implementation(project(":in-app-update"))
    } else {
        implementation(project(":tools-stub:debug-bar"))
        implementation(project(":tools-stub:in-app-update"))
    }

    // Compose & Activity (lifecycle-runtime ensures LifecycleOwner is on classpath for ComponentActivity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.foundation.layout)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.androidx.core.ktx)
    debugImplementation(libs.compose.ui.tooling)

    // Android Auto
    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.projected)

    // Location (replaces deprecated LocationManager.requestSingleUpdate)
    implementation(libs.play.services.location)
    implementation(libs.kotlinx.coroutines.play.services)

    // Ads (AdMob / Google Mobile Ads SDK)
    implementation(libs.play.services.ads)

    // Maps
    implementation(libs.maps.compose)
    implementation(libs.maplibre.android)
    implementation(libs.mapbox.maps)
    implementation(libs.mapsforge.core)
    implementation(libs.mapsforge.map)
    implementation(libs.mapsforge.map.android) {
        exclude(group = "com.caverock", module = "androidsvg")
    }
    implementation(libs.mapsforge.map.reader)
    implementation(libs.mapsforge.themes)
    // Bundle Apache HTTP legacy classes for Play Services Maps Dynamite (removed from Android 9+ bootclasspath)
    implementation(libs.httpclient.android)

    // Media3 for Dashboard Tile
    implementation(libs.media3.session)
    implementation(libs.media3.common)

    // Ktor
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)

    // DI
    implementation(libs.koin.android)
    implementation(libs.koin.compose)

    // Play In-App Update (warns when update available; flexible flow)
    implementation(libs.play.app.update)
    implementation(libs.play.app.update.ktx)

    // Google Auth / Credentials
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.ksp)

    // Firebase
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.crashlytics)
    // Breadcrumb logs for Crashlytics (enable Analytics in Firebase console if not already)
    implementation(libs.firebase.analytics)

    // Coil for loading API logos in About
    implementation("io.coil-kt.coil3:coil-compose:${libs.versions.coil.get()}")
    implementation("io.coil-kt.coil3:coil-network-okhttp:${libs.versions.coil.get()}")

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.activity.compose)
    testImplementation(libs.androidx.car.app.testing)
    debugImplementation(libs.compose.ui.test.manifest)

    // Ads (AdMob)
    implementation(libs.play.services.ads)

    // AGP 9.4 lint-checks InferredThreadDetector uses PersistentMap but does not ship
    // kotlinx-collections-immutable on androidLintTool — without it lintAnalyze crashes.
    "androidLintTool"("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0")
}

