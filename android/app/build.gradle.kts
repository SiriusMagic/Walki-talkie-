import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// La llave de la familia (la misma que la Tienda): keystore/keystore.properties si está, si no la de depuración.
val keystoreProperties = Properties().apply {
    rootProject.file("keystore/keystore.properties").takeIf { it.exists() }?.let { f -> f.inputStream().use { load(it) } }
}

android {
    namespace = "com.zirakusa.walkie"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zirakusa.walkie"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.0"
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) create("familia") {
            storeFile = rootProject.file("${keystoreProperties["KEYSTORE_FILE"]}")
            storePassword = keystoreProperties["KEYSTORE_PASSWORD"].toString()
            keyAlias = keystoreProperties["KEY_ALIAS"].toString()
            keyPassword = keystoreProperties["KEY_PASSWORD"].toString()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("familia") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true; buildConfig = true }

    // The language is chosen inside the app (first screen): every translation must ship in the APK.
    bundle { language { enableSplit = false } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // Reads a photo's orientation so portraits are not sent rotated.
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    // Nearby Connections: Wi-Fi Direct, Wi-Fi local y Bluetooth entre teléfonos cercanos, sin internet.
    implementation("com.google.android.gms:play-services-nearby:19.5.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}
