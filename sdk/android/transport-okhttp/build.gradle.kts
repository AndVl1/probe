import devlens.okhttpVersion

plugins {
    id("devlens-library")
}

android {
    namespace = "tech.devlens.transport.okhttp"
    testOptions {
        // WebSocketTransport calls android.util.Log and reads android.os.Build.*
        // (via defaultDeviceInfo()). On a plain JVM those android.* calls would
        // throw "not mocked"; this built-in AGP flag makes them return null/0
        // instead so the transport can be exercised without Robolectric/device.
        //
        // CAVEAT: module-level — silently stubs ALL android.* references in
        // src/test. Revisit if pure-JVM tests that rely on real android.*
        // behavior are added later.
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

// OkHttp version honoring -PokhttpVersion= so the CI matrix (4.12 / 5.x)
// actually swaps this module's OkHttp. See buildSrc/.../okhttpVersion.kt.
//
// M6: 4.12 verification scope for this module is COMPILE-TIME only.
// `WebSocketTransport` calls the OkHttp API surface common to 4.12 and 5.x
// (OkHttpClient, WebSocketListener, Request.Builder); the production code
// path compiles cleanly against either line (CI runs `assembleRelease
// -PokhttpVersion=4.12.0` against this module — that is the real 4.12
// gate). The runtime WebSocket test (`src/test`) uses mockwebserver3 which
// transitively pins OkHttp to 5.x, so the test does NOT run against 4.12
// in CI. See docs/okhttp-4-vs-5.md ("Test matrix coverage") for the full
// matrix story.
val okhttpVersion = okhttpVersion()

dependencies {
    api(project(":core"))
    implementation(libs.gson)
    implementation("com.squareup.okhttp3:okhttp:${okhttpVersion}")
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation("com.squareup.okhttp3:mockwebserver3:${okhttpVersion}")
    testImplementation(libs.mockwebserver) // mockwebserver3-junit4
    androidTestImplementation(libs.junit)
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:${okhttpVersion}")
    androidTestImplementation(libs.mockwebserver)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
