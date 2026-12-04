plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.bundy.wear"
    compileSdk = 34

    defaultConfig {
        // Must match the phone app so the Data Layer pairs them.
        applicationId = "app.bundy.timeclock"
        minSdk = 30
        targetSdk = 34
        versionCode = 6
        versionName = "1.3.0"
    }

    signingConfigs {
        create("bundy") {
            storeFile = file("../app/bundy.keystore")
            storePassword = "bundy123"
            keyAlias = "bundy"
            keyPassword = "bundy123"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("bundy") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("bundy")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("com.google.guava:guava:33.0.0-android")
}
