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

import devlens.okhttpVersion

plugins {
    id("devlens-library")
}

android {
    namespace = "tech.devlens.network.legacy"
}

// Honor -PokhttpVersion= so the CI matrix exercises the legacy facade against
// both OkHttp 4.12 and 5.x. The facade re-exports OkHttp types (Interceptor),
// so its compile classpath must follow the override. See
// buildSrc/.../okhttpVersion.kt.
val okhttpVersion = okhttpVersion()

dependencies {
    api(project(":plugin-network"))
    api(project(":plugin-network-okhttp"))
    api("com.squareup.okhttp3:okhttp:${okhttpVersion}")
}
