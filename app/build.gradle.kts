import java.util.Properties

plugins {
    id("com.android.application")
}

// The Neshan API key stays out of the code: put `neshan.apiKey=<your key>` in local.properties.
val neshanApiKey: String = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}.getProperty("neshan.apiKey", "").trim()

android {
    namespace = "com.narspoof"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.narspoof"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"

        buildConfigField("String", "NESHAN_API_KEY", "\"$neshanApiKey\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // A fixed debug key, so every build (local or GitHub) can install over the previous one.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

// No dependencies on purpose: the app uses only the Android framework and the Kotlin stdlib.
