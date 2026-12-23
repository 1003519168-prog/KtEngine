pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "kotlin-filament-engine"
include(":engine-core", ":engine-desktop")
// Uncomment once Android SDK & build.gradle.kts are configured:
// include(":engine-android")
