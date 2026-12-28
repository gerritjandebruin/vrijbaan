plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.paparazzi)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

/** Versie van de server uit server/pyproject.toml; de app draagt hetzelfde nummer. */
fun serverVersion(): String {
    val pyproject = rootProject.file("server/pyproject.toml").readText()
    return Regex("""(?m)^version = "([^"]+)"""").find(pyproject)?.groupValues?.get(1)
        ?: error("geen versie in server/pyproject.toml")
}

android {
    namespace = "nl.vrijbaan"
    // Compose 1.13 vraagt API 37.1 of hoger; een minor-API-level kan alleen via deze DSL.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "nl.vrijbaan.app"
        minSdk = 26
        targetSdk = 35
        // In CI loopt het buildnummer op, zodat elke nieuwe APK als update over de vorige installeert.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        // Zelfde versie als de server (server/pyproject.toml, door tools/release.py opgehoogd), zodat je in
        // de app-info meteen ziet of telefoon en server bij elkaar passen.
        versionName = serverVersion()
    }

    signingConfigs {
        // Vaste sleutel uit de GitHub-secrets (VRIJBAAN_KEYSTORE_B64, VRIJBAAN_KEYSTORE_PASSWORD): zonder die
        // tekent elke CI-run met een andere sleutel en weigert Android de nieuwe APK als update. Zonder de
        // variabelen (lokaal, pull requests) gebruikt Gradle gewoon de eigen debugsleutel van de machine.
        val keystore = System.getenv("VRIJBAAN_KEYSTORE")?.let(::file)?.takeIf { it.exists() }
        if (keystore != null) {
            getByName("debug") {
                storeFile = keystore
                storeType = "pkcs12"
                storePassword = System.getenv("VRIJBAAN_KEYSTORE_PASSWORD")
                keyAlias = "vrijbaan"
                keyPassword = System.getenv("VRIJBAAN_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // De plaatsnamen in assets/ zijn voor de server (zie Dockerfile); de app krijgt ze van de server.
    androidResources {
        ignoreAssetsPattern = "vild_places.csv"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.car.app)

    testImplementation(libs.junit)
}
