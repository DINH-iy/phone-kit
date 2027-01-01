// Parking as an app of its own, for the family. It has no code of its own: it takes that of Parking in the big app, so
// both get every change. Build it with: gradlew :parking:assembleRelease
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val big = rootDir.resolve("app/src/main")
val taken = layout.buildDirectory.dir("taken")

val take = tasks.register<Sync>("take") {
    into(taken)
    from(big.resolve("java/nl/phonekit")) {
        include("parking/*.kt", "shared/Drawing.kt", "shared/MapParts.kt", "shared/Marks.kt", "shared/Times.kt")
        exclude("parking/ParkSources.kt")
        into("java")
    }
    from(big.resolve("res")) {
        include("font/figtree.ttf", "drawable/ic_park_sign.xml", "drawable/ic_park_small.xml", "mipmap-anydpi/ic_park.xml", "values/park.xml")
        into("res")
    }
    from(big.resolve("assets")) {
        include("map/**", "parkmap.json", "fares.txt", "parking/*.json")
        into("assets")
    }
}

android {
    namespace = "nl.phonekit"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "nl.phonekit.parking"
        // Android 10. Their phones are older than mine.
        minSdk = 29
        targetSdk = 37
        // A higher number with each new one that they get.
        versionCode = 10
        versionName = "1.9"
        // The cheaper phones of Samsung still need the old kind.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + if (providers.gradleProperty("emulator").isPresent) listOf("x86_64") else emptyList() }
    }
    buildFeatures { compose = true }
    sourceSets["main"].apply {
        kotlin.directories += taken.get().dir("java").asFile.path
        res.directories += taken.get().dir("res").asFile.path
        assets.directories += taken.get().dir("assets").asFile.path
    }
    buildTypes {
        // The key of this PC. An update only installs over it when it was made with the same one.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

tasks.named("preBuild") { dependsOn(take) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core:1.20.0")
    implementation("org.maplibre.gl:android-sdk-opengl:13.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
