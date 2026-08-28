pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "vrijbaan"

include(":core")

// De :app-module vereist een Android SDK. In omgevingen zonder SDK (bijv. CI die
// alleen :core test) wordt de module overgeslagen zodat het project configureerbaar blijft.
val hasAndroidSdk = System.getenv("ANDROID_HOME") != null ||
    System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }
if (hasAndroidSdk) {
    include(":app")
} else {
    logger.lifecycle("Geen Android SDK gevonden; module :app wordt overgeslagen (alleen :core beschikbaar).")
}
