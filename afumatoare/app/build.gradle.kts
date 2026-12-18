plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ro.caviar.afumatoare"
    compileSdk = 35

    defaultConfig {
        applicationId = "ro.caviar.afumatoare"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "2.4"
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
    // Fără biblioteci externe: doar Android + Kotlin.
}
