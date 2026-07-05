// :plugin-network-okhttp — OkHttp Interceptor adapter over the neutral
// MockEngine SPI declared in :plugin-network.
//
// Production code targets the OkHttp API surface common to 4.12 and 5.x (no
// mockwebserver3 imports, no 5.x-only `toMediaType()`). The OkHttp 5.x variant
// of the contract test lives in this module's default `src/test`; the OkHttp
// 4.12 variant lives in the sibling fixture module `:plugin-network-okhttp-okhttp4-tests`.
//
// The `testOkhttp4` and `testOkhttp5` tasks on this module are entry points so
// the verify command set is symmetric (`:plugin-network-okhttp:testOkhttp{4,5}`);
// they fan out to the right underlying Test task(s).

import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    id("devlens-library")
}

android {
    namespace = "tech.devlens.network.okhttp"
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
    // The shared contract base (`OkHttpAdapterContract`) lives in `src/contract`
    // so the sibling 4.x fixture module can include the same source dir without
    // also pulling in the 5.x-specific concrete test. AGP 9's sourceSets DSL
    // (`kotlin { directories += ... }`) is the non-deprecated way to add extra
    // source dirs to the built-in Kotlin compilation.
    //
    // Applied to `test`, `testDebug`, AND `testRelease` because AGP compiles
    // unit tests against build-type-specific variant source sets, not the base
    // `test`.
    sourceSets {
        getByName("test") { kotlin.directories.add("src/contract/kotlin") }
        getByName("testDebug") { kotlin.directories.add("src/contract/kotlin") }
        getByName("testRelease") { kotlin.directories.add("src/contract/kotlin") }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// OkHttp version override.
//
// `-PokhttpVersion=4.12.0` swaps the OkHttp used by main + the default `test`
// source set. Without the property, the version catalog default (currently
// 5.4.0) is used. The 4.12 matrix always runs against 4.12.0 regardless of this
// property — the fixture module pins its own OkHttp version explicitly.
// ─────────────────────────────────────────────────────────────────────────────
val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
val okhttpVersion = providers.gradleProperty("okhttpVersion")
    .orElse(catalog.findVersion("okhttp").get().requiredVersion)
    .get()

dependencies {
    api(project(":plugin-network"))
    api("com.squareup.okhttp3:okhttp:${okhttpVersion}")

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation("com.squareup.okhttp3:okhttp:${okhttpVersion}")
    // `mockwebserver3` brings `mockwebserver3.*` (top-level package); `mockwebserver3-junit4`
    // brings only the JUnit 4 rule helper. The catalog's `libs.mockwebserver` is the
    // junit4 artifact, so we add `mockwebserver3` explicitly to get the core classes on the
    // compile classpath (the junit4 artifact depends on it transitively, but adding it
    // directly makes the intent explicit and survives any future upstream POM trimming).
    testImplementation("com.squareup.okhttp3:mockwebserver3:${okhttpVersion}")
    testImplementation(libs.mockwebserver) // mockwebserver3-junit4:5.x

    androidTestImplementation(libs.junit)
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:${okhttpVersion}")
    androidTestImplementation(libs.mockwebserver)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // FullPipelineE2ETest drives Probe → WebSocketTransport → MockWebServer WS endpoint,
    // so the test needs the Phase 1 transport on its classpath + Gson to parse envelopes.
    androidTestImplementation(project(":transport-okhttp"))
    androidTestImplementation(project(":core"))
    androidTestImplementation(libs.gson)
}

// ─────────────────────────────────────────────────────────────────────────────
// Test matrix entry points.
//
// Why sibling fixture module instead of custom source sets:
//   AGP 9 integrates Kotlin natively (no kotlin-android plugin). Built-in Kotlin
//   compilation is registered ONLY for `main`, `test`, and `androidTest` source
//   sets. Adding a custom JVM source set via the `java-base` plugin registers
//   Java compile tasks (`compileTestOkhttp4Java`) but NO Kotlin compile task —
//   Kotlin sources in `src/testOkhttp4/kotlin` are silently ignored, and the
//   Test task ends up with no test classes.
//
//   Trying to register a Kotlin compile task manually would require reaching
//   into AGP 9's built-in Kotlin compiler wiring (unstable, undocumented). The
//   spec explicitly anticipates this case: "If AGP 9 source-set registration
//   proves fiddly … fall back to a documented simpler mechanism (e.g. a sibling
//   fixture module `:plugin-network-okhttp-okhttp4-tests`)".
//
// Wiring:
//   - `testOkhttp5` → alias for the default `test` task (5.x is the catalog
//     default, so the contract test under `src/test` IS the OkHttp 5.x variant).
//   - `testOkhttp4` → delegates to the sibling module's `test` task, which
//     compiles the same contract test against the pinned 4.12.0 okhttp +
//     mockwebserver artifacts.
// ─────────────────────────────────────────────────────────────────────────────

tasks.register("testOkhttp5") {
    description = "Runs the OkHttp 5.x contract test (alias for :test)."
    group = "verification"
    dependsOn(tasks.named("test"))
}

tasks.register("testOkhttp4") {
    description = "Runs the OkHttp 4.12 contract test in the sibling fixture module."
    group = "verification"
    dependsOn(":plugin-network-okhttp-okhttp4-tests:test")
}

tasks.named("check") {
    dependsOn("testOkhttp4", "testOkhttp5")
}
