plugins {
    id("com.android.application")
}

android {
    buildFeatures { buildConfig = true }
    namespace = "com.topstatusisland.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.topstatusisland.app"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
