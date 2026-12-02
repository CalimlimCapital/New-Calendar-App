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
        versionCode = 5
        versionName = "0.5"
    }

    // Wholeday's permanent signing key, supplied by GitHub secrets during cloud builds.
    // Without the secrets (e.g. a local build) Android's temporary debug key is used instead.
    val keystorePath = System.getenv("WHOLEDAY_KEYSTORE")
    val keystorePassword = System.getenv("WHOLEDAY_KEYSTORE_PASSWORD")
    val hasKey = !keystorePath.isNullOrBlank() && !keystorePassword.isNullOrBlank()

    signingConfigs {
        if (hasKey) {
            create("wholeday") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = "wholeday"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasKey) signingConfig = signingConfigs.getByName("wholeday")
        }
        getByName("release") {
            if (hasKey) signingConfig = signingConfigs.getByName("wholeday")
        }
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
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
}
