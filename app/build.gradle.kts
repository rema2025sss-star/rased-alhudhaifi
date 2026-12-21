plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.alhudhaifi.rased"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.alhudhaifi.rased"
        minSdk = 26
        targetSdk = 34
        versionCode = 18
        versionName = "3.0.4"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("rased-debug.jks")
            storePassword = "rasedalhudhaifi2026"
            keyAlias = "rased"
            keyPassword = "rasedalhudhaifi2026"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
}
