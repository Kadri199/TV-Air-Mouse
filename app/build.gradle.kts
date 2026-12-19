plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val permanentSigningReady = listOf(
    "ANDROID_KEYSTORE_FILE",
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_ALIAS",
    "ANDROID_KEY_PASSWORD"
).all { !System.getenv(it).isNullOrBlank() }

android {
    namespace = "dz.kadri.tvairmouse"
    compileSdk = 35

    defaultConfig {
        applicationId = "dz.kadri.tvairmouse"
        minSdk = 23
        targetSdk = 33
        versionCode = System.getenv("ANDROID_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("ANDROID_VERSION_NAME") ?: "1.0"
    }

    signingConfigs {
        if (permanentSigningReady) {
            create("permanent") {
                storeFile = file(System.getenv("ANDROID_KEYSTORE_FILE")!!)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (permanentSigningReady) signingConfig = signingConfigs.getByName("permanent")
        }
        getByName("release") {
            if (permanentSigningReady) {
                signingConfig = signingConfigs.getByName("permanent")
            }
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
