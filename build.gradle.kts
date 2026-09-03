// De Kotlin-plugins worden hier één keer op de root-classpath gezet (apply false),
// zodat ze niet per subproject opnieuw geladen worden — dat laatste veroorzaakt de
// waarschuwing "Kotlin Gradle plugin was loaded multiple times". De modules passen
// ze toe via dezelfde alias uit gradle/libs.versions.toml.
//
// De Android Gradle Plugin staat hier bewust NIET: die komt van Google Maven en zou
// ook geresolved worden in omgevingen zonder Android SDK, waar alleen :core wordt
// gebouwd (zie settings.gradle.kts). AGP wordt maar in één module geladen (:app),
// dus die veroorzaakt de waarschuwing niet.
plugins {
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
