# OkHttp 4.12 vs 5.x in DevLens

DevLens's OkHttp-touching modules (the network adapter and the WebSocket
transport) support both **OkHttp 4.12.x** and **OkHttp 5.x**. This doc explains
how, why, and what it means for consumers.

## TL;DR

- DevLens never forces an OkHttp upgrade. Whatever 4.12 / 5.x version your app
  already uses, DevLens plugs into it.
- The cross-version work happens entirely on the **production** classpath.
- The 4.12 vs 5.x **test** differences are internal to DevLens's own CI matrix —
  they don't affect consumers.

## Why both versions are supported

OkHttp 5.x was a long-running alpha/beta series that many Android apps could
not adopt for years. Even after 5.x stabilised, a large installed base remains
on 4.12.x (the last 4.x line). A debugging SDK that forces an OkHttp upgrade
defeats its own purpose — you can't debug the HTTP stack you actually ship if
the debugger insists on a different one.

So DevLens commits to: **production code uses only the OkHttp API surface
common to 4.12 and 5.x.** No 5.x-only APIs.

## What "common surface" means in practice

| API | 4.12 | 5.x | DevLens uses |
|---|---|---|---|
| `MediaType.Companion.toMediaTypeOrNull()` | ✅ | ✅ | ✅ |
| `MediaType.Companion.toMediaType()` | ❌ | ✅ | ❌ (5.x-only) |
| `Headers.toMultimap()` | ✅ | ✅ | ✅ |
| `Response.Builder.body(...)` (non-null) | required non-null | nullable | always supply a body |
| `okhttp3.mockwebserver.*` package | ✅ (artifact `mockwebserver`) | ✅ (artifact `mockwebserver`) | test-only |
| `mockwebserver3.*` package | ❌ | ✅ (artifact `mockwebserver3`) | test-only |
| `okhttp3.OkHttp.VERSION` constant | ✅ | ✅ | used in tests only |

The adapter (`OkHttpNetworkInterceptor`) is the load-bearing file. Its kdoc
calls out the constraints above explicitly; preserve them when modifying.

## Production compat — verified

The OkHttp coordinate is parameterised by the `-PokhttpVersion=` Gradle
property (see `buildSrc/.../okhttpVersion.kt`). CI runs an OkHttp matrix
([`4.12.0`, `5.4.0`]) that runs `./gradlew assembleRelease -PokhttpVersion=$V`
under each. The release runtime classpath of `:plugin-network-okhttp` resolves
to the requested version (not silently up-resolved) — verified in CI.

## Test-only differences

Tests cannot be version-agnostic the same way production code is, because
MockWebServer lived in different packages across the 4→5 transition:

- 5.x tests use `import mockwebserver3.MockResponse` (artifact `mockwebserver3`,
  top-level `mockwebserver3.*` package).
- 4.x tests use `import okhttp3.mockwebserver.MockResponse` (artifact
  `mockwebserver`, package `okhttp3.mockwebserver.*`).

DevLens splits the contract tests by variant:

| Source set | OkHttp line | What it proves |
|---|---|---|
| `:plugin-network-okhttp/src/test` | 5.x (`5.4.0`) | The adapter + the SPI behave correctly against 5.x MockWebServer. |
| `:plugin-network-okhttp-okhttp4-tests/src/test` | 4.x (`4.12.0`, pinned) | The same abstract contract holds against 4.x MockWebServer. |
| `:transport-okhttp/src/test` | 5.x | WebSocket transport against 5.x MockWebServer. |

> **Note on `:transport-okhttp` 4.12 coverage (M6)**: the runtime WebSocket
> test is 5.x-only — it uses `mockwebserver3.*` (5.x package), which
> transitively pins OkHttp to 5.x on the test classpath. The 4.12 line is
> verified for this module at COMPILE TIME only, via
> `./gradlew :transport-okhttp:assembleRelease -PokhttpVersion=4.12.0` in
> the CI matrix (the production code path uses the OkHttp API surface
> common to 4.12 and 5.x — `OkHttpClient`, `WebSocketListener`,
> `Request.Builder` — so compile-time resolution against 4.12 is strong
> evidence the runtime works too). Adding a 4.12 runtime WS test would
> require a sibling fixture module mirroring
> `:plugin-network-okhttp-okhttp4-tests`; not done in v1 because the
> transport's WS use is small and stable.

The shared abstract contract (`OkHttpAdapterContract`) lives in
`:plugin-network-okhttp/src/contract/kotlin` and is compiled into both variants,
so the same assertions run against both OkHttp versions literally — not by
convention, by sharing the source.

## Overriding the version locally

Want to verify your specific pinned OkHttp version still works? From
`sdk/android`:

```bash
./gradlew assembleRelease -PokhttpVersion=4.12.0
./gradlew assembleRelease -PokhttpVersion=5.3.0
./gradlew assembleRelease -PokhttpVersion=5.4.0
```

Default (no property) is whatever the version catalog pins — currently `5.4.0`.

The override does **not** flip the unit-test classpath of modules that pull
`mockwebserver3-junit4:5.x`, because that artifact transitively constrains
OkHttp to 5.x. Only the production classpath truly flips under the override.
The 4.x contract is covered by the pinned `:plugin-network-okhttp-okhttp4-tests`
fixture regardless of the property.

## Consumer guidance

If your app uses OkHttp 4.12.x:

```kotlin
dependencies {
    debugImplementation("tech.devlens:core:0.5.0")
    debugImplementation("tech.devlens:transport-okhttp:0.5.0")
    debugImplementation("tech.devlens:plugin-network:0.5.0")
    debugImplementation("tech.devlens:plugin-network-okhttp:0.5.0")
    // Your existing OkHttp 4.12.x dependency stays as-is.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
```

DevLens's `:plugin-network-okhttp` will resolve to your 4.12.x at runtime
(Gradle's "highest wins" picks the higher of equal-major versions; 4.12 vs
5.x has different majors so the resolver prefers the one already on the
classpath when DevLens declares its `api` constraint).

If your app uses OkHttp 5.x:

```kotlin
dependencies {
    debugImplementation("tech.devlens:plugin-network-okhttp:0.5.0")
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
}
```

Either way: no OkHttp version is forced on you.

## CI matrix coverage

`.github/workflows/ci.yml` job `android-okhttp-matrix` runs both 4.12 and 5.x
against every PR. Failures under either version block merge.

## See also

- [Custom transport adapter](./custom-transport-adapter.md) — how to write an
  adapter if your HTTP client isn't OkHttp at all.
- [Integration guide](./integration-guide.md) — top-level setup.
