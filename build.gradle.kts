// Plugins worden per module gedeclareerd (versies staan in gradle/libs.versions.toml).
// Bewust geen "apply false"-declaraties hier: zo wordt de Android Gradle Plugin alleen
// geresolved wanneer de :app-module daadwerkelijk is ingeladen (zie settings.gradle.kts).
