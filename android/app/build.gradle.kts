plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ro.dunare.widget"
    compileSdk = 36

    defaultConfig {
        applicationId = "ro.dunare.widget"
        minSdk = 26
        targetSdk = 36
        versionCode = 50
        versionName = "3.12.2"
    }

    buildFeatures { buildConfig = true }

    // direct = APK de pe site (actualizare automata); play = Google Play (fara auto-update, fara localizare in fundal)
    flavorDimensions += "dist"
    productFlavors {
        create("direct") { dimension = "dist" }
        create("play") { dimension = "dist" }
    }

    signingConfigs {
        create("caviar") {
            val ks = System.getenv("CW_KEYSTORE")
            if (ks != null && file(ks).exists()) {
                storeFile = file(ks)
                storeType = "pkcs12"
                storePassword = System.getenv("CW_KEY_PASS")
                keyAlias = "caviar"
                keyPassword = System.getenv("CW_KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Semnat cu cheia de debug ca să poată fi instalat direct pe telefon.
            // Cheie fixă (din GitHub secret) ca actualizările să se instaleze peste versiunea veche.
            signingConfig = if (System.getenv("CW_KEYSTORE") != null) signingConfigs.getByName("caviar") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.google.android.play:app-update-ktx:2.1.0")
}
