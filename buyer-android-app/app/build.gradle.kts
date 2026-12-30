plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.crazyebooks.shop"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.crazyebooks.shop"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.0.4"
    }

    signingConfigs {
        create("ce") {
            storeFile = file("ce-release.jks")
            storePassword = "crazyebooks2026"
            keyAlias = "crazyebooks"
            keyPassword = "crazyebooks2026"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ce")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ce")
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

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
