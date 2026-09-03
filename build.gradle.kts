// Plugins worden bewust PER MODULE gedeclareerd, niet hier met "apply false".
//
// Reden: de Kotlin Android-plugin heeft AGP-classes nodig zodra hij op een
// classpath geladen wordt. Zet je hem hier zonder AGP, dan faalt de sync met
// "Unable to load class 'com.android.build.gradle.api.BaseVariant'". En AGP
// hier wél toevoegen zou betekenen dat Google Maven ook geresolved moet worden
// in omgevingen zonder Android SDK, waar alleen :core wordt gebouwd
// (zie settings.gradle.kts).
//
// Gevolg: Gradle waarschuwt dat de Kotlin-plugin in meerdere subprojecten
// wordt geladen. Dat is hier onschadelijk — :app en :core gebruiken dezelfde
// Kotlin-versie uit gradle/libs.versions.toml.
