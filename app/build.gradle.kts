plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.flippulse.ai"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.flippulse.ai"
        minSdk = 26
        targetSdk = 34
        versionCode = 24
        versionName = "2.1.1"

        buildConfigField("String", "GITHUB_OWNER", "\"vysochak1-collab\"")
        buildConfigField("String", "DEFAULT_GITHUB_REPO", "\"FlipPulse-AI\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("ota") {
            storeFile = file("flippulse-ota.jks")
            storePassword = System.getenv("OTA_STORE_PASS") ?: "FlipPulseOTA2026!"
            keyAlias = System.getenv("OTA_KEY_ALIAS") ?: "flippulse_ota"
            keyPassword = System.getenv("OTA_KEY_PASS") ?: "FlipPulseOTA2026!"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("ota")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ota")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okio:okio:3.6.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
}
