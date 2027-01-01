// A tiny app of its own. Google only lets home screens show Discover when they came with the phone or are marked as
// "debuggable". That mark makes an app slow, so only this helper has it: it opens the door and does nothing else.
plugins { id("com.android.application") }

android {
    namespace = "nl.phonekit.discover"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "nl.phonekit.discover"
        minSdk = 37
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        release {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}
