import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Version = tag git année.mois.itération (ex. 2026.12.1), transmise par GitHub Actions.
val tag = System.getenv("APP_VERSION") ?: "0.0.1"
val parts = Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(tag)?.groupValues?.drop(1)?.map { it.toInt() }
    ?: error("Version attendue au format année.mois.itération, reçu : $tag")

android {
    namespace = "com.mpicaud.cartescadeaux"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mpicaud.cartescadeaux"
        minSdk = 30
        targetSdk = 36
        versionName = tag
        versionCode = parts[0] * 10000 + parts[1] * 100 + parts[2]
    }

    val keystore = System.getenv("KEYSTORE_FILE")
    if (keystore != null) signingConfigs.create("release") {
        storeFile = file(keystore)
        storePassword = System.getenv("KEYSTORE_PASSWORD")
        keyAlias = "cartes-cadeaux"
        keyPassword = System.getenv("KEYSTORE_PASSWORD")
    }
    buildTypes.getByName("release") {
        isMinifyEnabled = false
        if (keystore != null) signingConfig = signingConfigs.getByName("release")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
