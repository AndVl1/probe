plugins {
    id("devlens-library")
}

android {
    namespace = "tech.devlens.network"
}

dependencies {
    api(project(":core"))
    implementation(libs.gson)
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
}
