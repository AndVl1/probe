// :plugin-network-okhttp-okhttp4-tests — OkHttp 4.12 contract test fixture module.
//
// WHY THIS MODULE EXISTS
//   AGP 9 integrates Kotlin natively and only compiles Kotlin for the `main`,
//   `test`, and `androidTest` source sets of an Android library. We could not
//   register additional JVM test source sets (`src/testOkhttp4`, `src/testOkhttp5`)
//   that get Kotlin compilation — see :plugin-network-okhttp/build.gradle.kts
//   for the trail. The spec's documented fallback for this case is a sibling
//   fixture module that runs the variant test against a pinned OkHttp version.
//
// WHAT THIS MODULE CONTAINS
//   - A copy of the shared `OkHttpAdapterContract` base class (test-only — see
//     the comment in src/test for why we duplicate instead of sharing).
//   - The concrete `OkHttp4ContractTest`, pinned to OkHttp + mockwebserver 4.12.0
//     via the dependencies below.
//
// The module is NOT publishable: it applies plain `com.android.library`, not the
// `devlens-library` convention, so it has no BCV .api file and no Maven
// publication. It exists solely to host the variant test.
//
// Wired in from :plugin-network-okhttp via:
//   `./gradlew :plugin-network-okhttp:testOkhttp4` → delegates to `:test` here.

plugins {
    id("com.android.library")
}

group = "tech.devlens"
val bomVersion = rootProject.extra["bomVersion"] as String
val isRelease = providers.gradleProperty("release").orElse("false").get().toBoolean()
version = if (isRelease) bomVersion else "$bomVersion-SNAPSHOT"

android {
    namespace = "tech.devlens.network.okhttp.okhttp4tests"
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
    // Share the abstract contract base (`OkHttpAdapterContract`) from
    // :plugin-network-okhttp's `src/contract/kotlin` rather than duplicating it.
    // Both variants compile the SAME source file, so the contract is enforced
    // literally, not by convention. The 5.x concrete test (`OkHttp5ContractTest`)
    // lives in `src/test/kotlin` of the main module and is NOT included here —
    // only the version-agnostic abstract base is.
    //
    // Applied to `test`, `testDebug`, AND `testRelease` because AGP compiles
    // unit tests against build-type-specific variant source sets.
    sourceSets {
        getByName("test") { kotlin.directories.add("../plugin-network-okhttp/src/contract/kotlin") }
        getByName("testDebug") { kotlin.directories.add("../plugin-network-okhttp/src/contract/kotlin") }
        getByName("testRelease") { kotlin.directories.add("../plugin-network-okhttp/src/contract/kotlin") }
    }
}

dependencies {
    // Main adapter under test, EXCLUDING its transitive OkHttp 5.x — otherwise Gradle
    // resolves the highest version (5.4.0) and the 4.x MockWebServer hits
    // `NoClassDefFoundError: okhttp3/internal/Util` at runtime because the
    // internal API moved between 4.x and 5.x.
    testImplementation(project(":plugin-network-okhttp")) {
        exclude(group = "com.squareup.okhttp3", module = "okhttp")
        exclude(group = "com.squareup.okhttp3", module = "okhttp-jvm")
        exclude(group = "com.squareup.okhttp3", module = "okhttp-android")
    }
    // Pinned OkHttp 4.12.0 + the OLD-package mockwebserver (4.x). Now wins because
    // no higher version is on the test runtime classpath.
    testImplementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // JUnit + mockk via the catalog so versions stay aligned with the rest of the build.
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
}
