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

// El motor en Rust (android/motor): `cargo ndk` deja libwalkie_motor.so en build/motor/jniLibs/<abi>/, y para las pruebas se compila
// además para este ordenador. Necesita Rust 1.91 o posterior, `rustup target add aarch64-linux-android armv7-linux-androideabi`,
// `cargo install cargo-ndk` y el NDK. En un x86 la app funciona sin el motor: limpia la voz el propio teléfono ([Cleaner.available]).
val motorDir = rootProject.file("motor")
val motorOut = layout.buildDirectory.dir("motor/jniLibs")
val motorPc = layout.buildDirectory.file("motor/pc/libwalkie_motor.so")
// CARGO_TARGET_DIR, si está puesto, manda también aquí.
val motorTarget = System.getenv("CARGO_TARGET_DIR")?.let(::File) ?: motorDir.resolve("target")

android {
    ndkVersion = "27.3.13750724"
    namespace = "com.zirakusa.walkie"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zirakusa.walkie"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "1.2.0"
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

    sourceSets.getByName("main").jniLibs.srcDir(motorOut)
    testOptions { unitTests.all { it.systemProperty("java.library.path", motorPc.get().asFile.parent) } } // el motor, para este ordenador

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

fun Exec.fuentes() { workingDir = motorDir; inputs.dir(motorDir.resolve("src")); inputs.files(motorDir.resolve("Cargo.toml"), motorDir.resolve("Cargo.lock")) }
val buildMotor by tasks.registering(Exec::class) {
    description = "Compila el motor en Rust para Android."
    fuentes(); outputs.dir(motorOut)
    val ndk = android.ndkDirectory.absolutePath
    environment("ANDROID_NDK_HOME", ndk)
    commandLine("cargo", "ndk", "-t", "arm64-v8a", "-t", "armeabi-v7a", "-P", "26",
        "-o", motorOut.get().asFile.absolutePath, "build", "--release", "--locked")
    // cargo-ndk copia también la .so de una biblioteca que ya va dentro; la app solo carga libwalkie_motor.so.
    val out = motorOut.get().asFile
    doLast { out.walk().filter { it.isFile && it.name != "libwalkie_motor.so" }.forEach { it.delete() } }
}
val testMotor by tasks.registering(Exec::class) {
    description = "Pruebas del motor en Rust."
    fuentes(); inputs.dir(motorDir.resolve("tests"))
    commandLine("cargo", "test", "--release", "--locked")
}
val buildMotorPc by tasks.registering(Exec::class) {
    description = "Compila el motor en Rust para este ordenador: lo usan las pruebas de la app."
    fuentes(); outputs.file(motorPc)
    commandLine("cargo", "build", "--release", "--locked")
    val de = motorTarget.resolve("release/libwalkie_motor.so"); val a = motorPc.get().asFile
    doLast { de.copyTo(a, overwrite = true) }
}
tasks.named("preBuild") { dependsOn(buildMotor) }
tasks.matching { it.name.startsWith("test") && it.name.endsWith("UnitTest") }.configureEach { dependsOn(testMotor, buildMotorPc) }
