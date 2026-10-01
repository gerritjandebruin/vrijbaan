plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Doelbytecode 17 zodat de Android-module (:app) deze library kan gebruiken.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}

// Valideert de parsers tegen de live NDW-feeds; zie tools/ValidateFeeds.kt.
tasks.register<JavaExec>("validateFeeds") {
    group = "verification"
    description = "Valideert de NDW-parsers tegen de live open-datafeeds."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nl.vrijbaan.core.tools.ValidateFeedsKt")
}

// Maakt app/src/main/assets/vild_places.csv uit de nieuwste VILD; zie tools/GeneratePlaces.kt.
tasks.register<JavaExec>("generatePlaces") {
    group = "build"
    description = "Haalt plaatsnamen langs de weg uit de NDW-VILD voor de app."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("nl.vrijbaan.core.tools.GeneratePlacesKt")
}
