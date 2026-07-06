package devlens

import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension

/**
 * Resolves the OkHttp version to use for this build, honoring the
 * `-PokhttpVersion=` override with a fallback to the version catalog default
 * (`libs.okhttp`).
 *
 * Why a shared helper:
 *   The OkHttp 4.12 / 5.x CI matrix flips OkHttp via a single Gradle property.
 *   Without a shared helper, each module that touches OkHttp would inline its
 *   own `providers.gradleProperty("okhttpVersion").orElse(...)` lookup — easy
 *   to forget in one module and silently break the matrix (Gradle's
 *   highest-wins resolution would mask the divergence). Centralising the lookup
 *   in [okhttpVersion] makes the contract obvious and consistent.
 *
 * Where it is used:
 *   - `:transport-okhttp` (production + test + androidTest)
 *   - `:plugin-network-okhttp` (production + test + androidTest)
 *   - `:plugin-network-legacy` (production, typealiases reach into OkHttp types)
 *   - `:sample` (demo app)
 *
 * Where it is NOT used:
 *   - `:plugin-network-okhttp-okhttp4-tests` — the 4.12 fixture is deliberately
 *     pinned to `4.12.0` regardless of the override; flipping it via the
 *     property would defeat its purpose as the 4.12 regression anchor.
 */
fun Project.okhttpVersion(): String {
    val catalog = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")
    return providers.gradleProperty("okhttpVersion")
        .orElse(catalog.findVersion("okhttp").get().requiredVersion)
        .get()
}
