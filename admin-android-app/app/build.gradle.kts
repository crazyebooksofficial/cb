plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.crazyebooks.admin"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.crazyebooks.admin"
        minSdk = 24
        targetSdk = 34
        versionCode = 38
        versionName = "1.8.9"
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
            applicationIdSuffix = ""
            signingConfig = signingConfigs.findByName("ce")
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    /* 1.6.7: push delivery that survives the app being swiped out of recents. */
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
}
