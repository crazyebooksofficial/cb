plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.crazyebook.app"
    compileSdk = 34

    defaultConfig {
        /* Same identity as Akki's own app, so it replaces his copy rather than sitting beside it. */
        applicationId = "com.crazyebook.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 4
        versionName = "1.3"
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
