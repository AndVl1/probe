// :plugin-network-legacy — @Deprecated source-compat facade over the neutral
// :plugin-network SPI + :plugin-network-okhttp adapter.
//
// This module exists ONLY so legacy consumers of the pre-0.4
// `tech.devlens:plugin-network` artifact can keep compiling after the OkHttp
// decoupling. It republishes the neutral NetworkPlugin / HttpTransaction /
// MockRule / SanitizeRule types under the legacy package via @Deprecated
// typealiases and a thin delegating NetworkPlugin class whose `interceptor()`
// forwards to the OkHttp adapter from :plugin-network-okhttp.
//
// New code should depend on `tech.devlens:plugin-network` +
// `tech.devlens:plugin-network-okhttp` directly. This facade will be removed
// before 1.0.

plugins {
    id("devlens-library")
}

android {
    namespace = "tech.devlens.network.legacy"
}

dependencies {
    api(project(":plugin-network"))
    api(project(":plugin-network-okhttp"))
    api(libs.okhttp)
}
