plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dz.kadri.tvairmouse"
    compileSdk = 35

    defaultConfig {
        applicationId = "dz.kadri.tvairmouse"
        minSdk = 23
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"
    }

    kotlinOptions { jvmTarget = "17" }
}
