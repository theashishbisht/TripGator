import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Google Maps API key: local.properties (MAPS_API_KEY=...), or env var / Gradle property MAPS_API_KEY (CI secret).
// Never commit it. Without a key the app runs in OpenStreetMap mode.
val mapsApiKey: String = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}.getProperty("MAPS_API_KEY") ?: System.getenv("MAPS_API_KEY") ?: (findProperty("MAPS_API_KEY") as String?) ?: ""

android {
    namespace = "app.tripgator"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.tripgator"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.3.3"
        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsApiKey\"")
    }

    // Use ONE signing key for every build, or Android refuses to install updates over the old app (and a
    // Google API key restricted to this app's SHA-1 stops working). Set these env vars (CI secrets) to use your
    // own keystore; otherwise the local debug key is used.
    val ksFile = System.getenv("TRIPGATOR_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (ksFile != null) create("personal") {
            storeFile = ksFile
            storePassword = System.getenv("TRIPGATOR_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("TRIPGATOR_KEY_ALIAS") ?: "tripgator"
            keyPassword = System.getenv("TRIPGATOR_KEY_PASSWORD") ?: System.getenv("TRIPGATOR_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (ksFile != null) signingConfigs.getByName("personal") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation(project(":core"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Google Maps (phone map). Routes + Places are called over HTTPS with the same key.
    implementation("com.google.maps.android:maps-compose:6.4.1")
    // OpenStreetMap mode with offline map packs (no key).
    implementation("org.maplibre.gl:android-sdk:11.5.2")
}

// Local only: refresh review/index.html after every build.
val updateReview by tasks.registering(Exec::class) {
    workingDir = rootDir
    commandLine("python", "review/update.py")
    onlyIf { System.getenv("CI") == null && File(workingDir, "review/update.py").exists() }
}
tasks.matching { it.name == "assembleDebug" || it.name == "assembleRelease" }.configureEach { finalizedBy(updateReview) }
