// :plugin-network-reference-adapter — TEST FIXTURE (NOT published).
//
// Proves the neutral :plugin-network SPI (MockRequest / MockDecision /
// MockEngine / NetworkPlugin.record) is usable from a third-party adapter
// WITHOUT internal access and WITHOUT any HTTP-client dependency.
//
// This module is deliberately a plain `com.android.library` (not the
// `devlens-library` convention): no Maven publication, no BCV .api file, no
// BOM entry. It exists solely to compile a tiny adapter against the public
// SPI and run a small unit test that exercises the respond/fail mock paths
// against a real NetworkPlugin.
//
// compileOnly(:plugin-network) on main → the adapter must compile against
// the public surface alone. testImplementation(:plugin-network) → the test
// runs against a real NetworkPlugin at runtime.

plugins {
    id("com.android.library")
}

group = "tech.devlens"
val bomVersion = rootProject.extra["bomVersion"] as String
val isRelease = providers.gradleProperty("release").orElse("false").get().toBoolean()
version = if (isRelease) bomVersion else "$bomVersion-SNAPSHOT"

android {
    namespace = "tech.devlens.network.test"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    // compileOnly: the adapter proves the SPI compiles without bundling the
    // plugin (a real consumer brings their own NetworkPlugin instance).
    compileOnly(project(":plugin-network"))

    // Runtime for the unit test: a real NetworkPlugin drives the mock engine.
    testImplementation(project(":plugin-network"))
    testImplementation(libs.junit)
}
