plugins {
    id("devlens-library")
}

android {
    namespace = "tech.devlens"
    testOptions {
        unitTests {
            // WebSocketTransport (the original reason for this flag) moved to
            // :transport-okhttp. Kept here defensively: remaining core tests are
            // pure-JVM (QueryResultPayloadTest) and don't touch android.*, but
            // future core tests that reference android.util.Log / android.os.Build
            // would hit "not mocked" without this. AGP flag returns null/0 for
            // android.* stubs instead of throwing.
            //
            // CAVEAT: module-level — silently stubs ALL android.* references in
            // src/test. Revisit if pure-JVM tests that rely on real android.*
            // behavior are added later.
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(libs.gson)
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
