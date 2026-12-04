plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.bundy"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.bundy.timeclock"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "1.3.0"
    }

    // Fixed key so every build can be installed over the previous one (keeps your data).
    signingConfigs {
        create("bundy") {
            storeFile = file("bundy.keystore")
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
}
