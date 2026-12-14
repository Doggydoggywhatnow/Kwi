plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.kwi"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.kwi"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"

        // OAuth2 client IDs for Kwi. Register an OAuth2 application on each server with the
        // redirect URI "kwi://oauth/callback" and put the client ids in gradle.properties
        // (or ~/.gradle/gradle.properties).
        fun prop(name: String) = (project.findProperty(name) as String?) ?: ""
        buildConfigField("String", "OSM_OAUTH_CLIENT_ID", "\"${prop("kwi.osmOAuthClientId")}\"")
        buildConfigField("String", "OSM_DEV_OAUTH_CLIENT_ID", "\"${prop("kwi.osmDevOAuthClientId")}\"")
        buildConfigField("String", "OHM_OAUTH_CLIENT_ID", "\"${prop("kwi.ohmOAuthClientId")}\"")
        buildConfigField("String", "OGF_OAUTH_CLIENT_ID", "\"${prop("kwi.ogfOAuthClientId")}\"")
        // Imagery API keys (empty disables the corresponding imagery)
        buildConfigField("String", "BING_MAPS_KEY", "\"${prop("kwi.bingMapsKey")}\"")
        buildConfigField("String", "MAPBOX_LOCATOR_TOKEN", "\"${prop("kwi.mapboxLocatorToken")}\"")
        buildConfigField("String", "MAXAR_PREMIUM_URL", "\"${prop("kwi.maxarPremiumUrl")}\"")
        buildConfigField("String", "THUNDERFOREST_API_KEY", "\"${prop("kwi.thunderforestApiKey")}\"")
        buildConfigField("String", "NSI_LOGO_BASE_URL", "\"${prop("kwi.nsiLogoBaseUrl")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key for now, so it installs over a debug build.
            // Use your own release key before publishing anywhere.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources {
        noCompress += listOf("json", "svg", "sqlite")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("kwi.assets", "${projectDir}/src/main/assets")
            // Screenshot tests boot the app under Robolectric; run them with -Pkwi.screenshots
            if (project.hasProperty("kwi.screenshots")) {
                it.systemProperty("kwi.screenshots", "${projectDir}/build/screenshots")
                it.systemProperty("roborazzi.test.record", "true")
            }
            // Rendering benchmark on a real OSM extract: -Pkwi.bench=/path/to/area.osm
            if (project.hasProperty("kwi.bench")) {
                it.systemProperty("kwi.bench", project.property("kwi.bench") as String)
                it.outputs.upToDateWhen { false }
                it.testLogging.showStandardStreams = true
            }
            it.maxHeapSize = "3g"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.caverock:androidsvg-aar:1.4")
    val cameraX = "1.6.2"
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // vector basemaps (MapLibreVectorTilesView)
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("androidx.test:core-ktx:1.7.0")
    testImplementation("androidx.test.espresso:espresso-core:3.7.0")
}
