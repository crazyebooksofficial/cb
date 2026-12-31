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
        /* The keystore and its passwords are GitHub Actions secrets (2026-12-31 rotation).
           Nothing about the signing identity lives in this repository any more. */
        val ksPath = System.getenv("CE_KEYSTORE_PATH").orEmpty()
        if (ksPath.isNotBlank() && File(ksPath).exists()) {
            create("ce") {
                storeFile = File(ksPath)
                storePassword = System.getenv("CE_KEYSTORE_PASSWORD").orEmpty()
                keyAlias = System.getenv("CE_KEY_ALIAS").orEmpty()
                keyPassword = System.getenv("CE_KEY_PASSWORD").orEmpty()
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("ce")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("ce")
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
