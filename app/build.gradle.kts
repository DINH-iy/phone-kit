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
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core:1.20.0")
    compileOnly(project(":hidden"))
}
