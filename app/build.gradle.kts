plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "nl.phonekit"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "nl.phonekit"
        minSdk = 37
        targetSdk = 37
        versionCode = 1
        versionName = "1.0-stage1"
        // The map has a part for each kind of phone. Mine is arm64; -Pemulator adds the one for the test phone on the PC.
        ndk { abiFilters += if (providers.gradleProperty("emulator").isPresent) listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a") }
    }
    buildFeatures { compose = true }
    buildTypes {
        // Only for my own phone, so the normal debug key is enough. Release is the fast, small build.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    // For Parking, which looks like the apps of the Pixel itself.
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core:1.20.0")
    // The map under the rain.
    implementation("org.maplibre.gl:android-sdk-opengl:13.9.0")
    // What the map uses for the internet. Named here so it says as little as the rest of the app.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    compileOnly(project(":hidden"))
}
