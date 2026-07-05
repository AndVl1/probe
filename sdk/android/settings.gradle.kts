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

rootProject.name = "probe-android"

include(
    ":core",
    ":transport-okhttp",
    ":plugin-network",
    ":plugin-network-okhttp",
    ":plugin-network-okhttp-okhttp4-tests",
    ":plugin-network-legacy",
    ":plugin-db",
    ":plugin-prefs",
    ":plugin-layout",
    ":bom",
    ":sample",
)
