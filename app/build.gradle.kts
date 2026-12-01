plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    // The app's permanent ID on Google Play. It can't be changed after the first upload.
    namespace = "com.calimlimcapital.wholeday"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.calimlimcapital.wholeday"
        minSdk = 26          // Android 8.0 and newer
        targetSdk = 36       // Google Play requires Android 16 (API 36) for new apps
        versionCode = 1
        versionName = "0.1"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.work:work-runtime:2.10.0")
}
