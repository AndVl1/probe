# DevLens Integration Guide

Step-by-step instructions for integrating DevLens into your app and connecting to the DevLens CLI.

## Table of Contents

- [CLI Setup](#cli-setup)
- [Android](#android)
- [iOS](#ios)
- [General Workflow](#general-workflow)
- [Coming from 0.4.0 (migration)](#coming-from-040-migration)
- [Further reading](#further-reading)

---

## CLI Setup

The DevLens CLI is the server side — it listens for SDK connections and renders captured data in the terminal.

### Build from source

```bash
git clone https://github.com/AndVl1/probe
cd probe
cargo build --release
./target/release/devlens
```

Requires [Rust toolchain](https://rustup.rs/) 1.70+.

### Homebrew (coming soon)

```bash
# brew install devlens   ← formula not yet published; build from source for now
```

### Common flags

```
OPTIONS:
    -p, --port <PORT>          Port to listen on [default: 8484]
    -f, --filter <PATTERN>     Filter transactions by URL pattern (regex)
    -v, --verbose              Show request and response headers
    -b, --bodies               Show request and response bodies (truncated to 4KB)
        --min-size <BYTES>     Only show responses larger than N bytes
        --save <FILE>          Save all captured transactions to a JSONL file
        --no-color             Disable colored output
    -h, --help                 Print help
    -V, --version              Print version
```

**Examples:**

```bash
# Watch all traffic
devlens

# Filter to a specific host
devlens --filter "api\.example\.com"

# Full verbose output including bodies
devlens --verbose --bodies

# Save session for later analysis
devlens --save session.jsonl

# Monitor AI API calls only
devlens --filter "openai\.com|anthropic\.com"

# Show only large responses (>10KB)
devlens --min-size 10240
```

Start the CLI **before** launching your app. The SDK reconnects automatically when the CLI is running.

---

## Android

### 1. Add the SDK dependencies

DevLens 0.5 split the network plugin and the WebSocket transport into
separate artifacts. The four coordinates you need for a standard OkHttp +
WebSocket setup:

```kotlin
dependencies {
    debugImplementation("tech.devlens:core:0.5.0")
    debugImplementation("tech.devlens:transport-okhttp:0.5.0")
    debugImplementation("tech.devlens:plugin-network:0.5.0")
    debugImplementation("tech.devlens:plugin-network-okhttp:0.5.0")
}
```

| Coordinate | Role |
|---|---|
| `tech.devlens:core` | `Probe`, `Probe.Builder`, `ProbePlugin`, `ProbeHost`, `ProbeTransport` SPI. |
| `tech.devlens:transport-okhttp` | Reference WebSocket transport (`WebSocketTransport`). |
| `tech.devlens:plugin-network` | Neutral network plugin + `MockEngine` SPI + recording buffer. |
| `tech.devlens:plugin-network-okhttp` | OkHttp interceptor adapter over the neutral SPI. |

Drop the BOM if you prefer not to repeat the version:

```kotlin
dependencies {
    debugImplementation(platform("tech.devlens:devlens-bom:0.5.0"))
    debugImplementation("tech.devlens:core")
    debugImplementation("tech.devlens:transport-okhttp")
    debugImplementation("tech.devlens:plugin-network")
    debugImplementation("tech.devlens:plugin-network-okhttp")
}
```

Use `debugImplementation`, not `implementation`. DevLens must never ship in release builds.

#### Local development — composite build

If you're contributing to DevLens itself or testing against `main`, use a
[composite build](https://docs.gradle.org/current/userguide/composite_builds.html):

```kotlin
// settings.gradle.kts (your app project)
includeBuild("../path/to/probe/sdk/android") {
    dependencySubstitution {
        substitute(module("tech.devlens:core")).using(project(":core"))
        substitute(module("tech.devlens:transport-okhttp")).using(project(":transport-okhttp"))
        substitute(module("tech.devlens:plugin-network")).using(project(":plugin-network"))
        substitute(module("tech.devlens:plugin-network-okhttp")).using(project(":plugin-network-okhttp"))
    }
}
```

### 2. Initialize in Application.onCreate()

```kotlin
import tech.devlens.Probe
import tech.devlens.network.NetworkPlugin
import tech.devlens.transport.okhttp.WebSocketTransport

class MyApp : Application() {

    companion object {
        // Keep a reference so other parts of the app can call dump()
        val networkPlugin = NetworkPlugin()
    }

    override fun onCreate() {
        super.onCreate()

        if (BuildConfig.DEBUG) {
            // Emulator connects to the host machine at 10.0.2.2 automatically.
            // Physical device needs `adb reverse tcp:8484 tcp:8484` first.
            val serverUrl = if (isEmulator()) "ws://10.0.2.2:8484" else "ws://localhost:8484"

            Probe.install(
                Probe.Builder(this)
                    .transport(
                        WebSocketTransport(
                            serverUrl = serverUrl,
                            appPackage = packageName,
                        )
                    )
                    .plugin(networkPlugin)
                    // .plugin(DatabasePlugin(db))   // future
                    // .plugin(PreferencesPlugin())  // future
                    .build()
            )
        }
    }

    private fun isEmulator(): Boolean =
        android.os.Build.PRODUCT.contains("sdk") ||
        android.os.Build.FINGERPRINT.startsWith("generic")
}
```

Always wrap the `Probe.install` call in `BuildConfig.DEBUG`. The `if` check ensures the Proguard/R8 shrinker can remove all DevLens code from release builds even if `debugImplementation` is used.

Note: `Probe.Builder.transport(...)` is **required** since 0.5. There is no
default WebSocket transport bundled into `:core` anymore — pick
`:transport-okhttp` (the reference) or supply your own `ProbeTransport`
implementation (see [Custom probe transport](./custom-probe-transport.md)).

### 3. Add the OkHttp interceptor

```kotlin
import tech.devlens.network.okhttp.okHttpInterceptor

val client = OkHttpClient.Builder()
    // Add the Probe interceptor last so it captures the final request
    // (after all other interceptors have applied their modifications)
    .addInterceptor(MyApp.networkPlugin.okHttpInterceptor())
    .build()
```

If you use Retrofit, pass the client to the builder:

```kotlin
val retrofit = Retrofit.Builder()
    .baseUrl("https://api.example.com/")
    .client(client)
    .addConverterFactory(GsonConverterFactory.create())
    .build()
```

The interceptor is provided by `:plugin-network-okhttp` as a Kotlin extension
on `NetworkPlugin`. Under the hood it consults the plugin's neutral
`MockEngine` SPI on every call and short-circuits matched mock rules without
touching the network.

### 4. Dump recent transactions (no CLI required)

The `NetworkPlugin` maintains an in-memory ring buffer (default 1000 transactions). You can read from it at any time without the CLI running:

```kotlin
// Get the last 50 captured transactions
val recent: List<HttpTransaction> = MyApp.networkPlugin.dump(last = 50)

// Clear the buffer
MyApp.networkPlugin.clearBuffer()
```

This is useful for in-app debug screens or automated tests.

### 5. Port forwarding — physical device

```bash
# Run once after plugging in the device (or after reboot)
adb reverse tcp:8484 tcp:8484
```

Android Emulator does not need this — `ws://10.0.2.2:8484` routes to `localhost` on the host machine automatically.

For WiFi connections (no USB), point `serverUrl` directly at your machine's LAN IP:

```kotlin
.serverUrl("ws://192.168.1.100:8484")
```

---

## iOS

### Current limitations

The iOS SDK is a **stub**. The public API compiles and the data models are complete, but the WebSocket transport that sends data to the DevLens CLI is not yet implemented. `Probe.install(_:)` is a no-op.

What works today:
- `NetworkPlugin.record(_:)` — manually populate the in-memory buffer
- `NetworkPlugin.dump(last:)` — read back captured transactions
- Full `HttpTransaction` model matching the wire protocol

What requires implementation before connecting to the CLI:
- WebSocket transport
- Automatic URLSession traffic capture (URLProtocol or swizzling)

### 1. Add the Swift Package

In Xcode: **File → Add Package Dependencies** → enter the repository URL, or add via local path for development.

```swift
// Package.swift
dependencies: [
    .package(path: "../path/to/probe/sdk/ios")
    // or, once published:
    // .package(url: "https://github.com/AndVl1/probe", from: "0.1.0")
],
targets: [
    .target(
        name: "MyApp",
        dependencies: [
            .product(name: "ProbeNetwork", package: "DevLens")
        ]
    )
]
```

### 2. Planned initialization (not functional yet)

```swift
// AppDelegate.swift
import ProbeCore
import ProbeNetwork

static let networkPlugin = NetworkPlugin()

func application(
    _ application: UIApplication,
    didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?
) -> Bool {
    #if DEBUG
    Probe.install(
        Probe.Builder()
            .serverUrl("ws://localhost:8484")
            .plugin(AppDelegate.networkPlugin)
            .build()
    )
    #endif
    return true
}
```

### 3. Manual transaction recording (available now)

You can integrate `NetworkPlugin` with a custom `URLProtocol` subclass today:

```swift
let tx = HttpTransaction(
    url: request.url?.absoluteString ?? "",
    method: request.httpMethod ?? "GET",
    requestHeaders: request.allHTTPHeaderFields ?? [:],
    statusCode: httpResponse?.statusCode,
    durationMs: elapsed,
    timestamp: Date().timeIntervalSince1970 * 1000
)
AppDelegate.networkPlugin.record(tx)
```

### 4. Port forwarding — physical device

The iOS equivalent of `adb reverse` for physical devices requires `idb` (Meta's iOS Development Bridge) or a manual TCP tunnel. On Simulator, `localhost` resolves to the host machine directly — no setup needed.

```bash
# iOS Simulator: no tunnel needed
# ws://localhost:8484 works directly

# Physical device: set up port forwarding via idb or instruments
# (exact steps depend on your toolchain)
```

---

## General Workflow

The recommended startup order:

1. Start the DevLens CLI on your machine.
2. If using a physical device, set up port forwarding (`adb reverse` for Android).
3. Launch the app. The SDK connects automatically and sends a `hello` handshake.
4. Exercise the app — captured events appear in the terminal in real-time.
5. Use `--save session.jsonl` to persist a session for offline analysis.

The CLI prints a banner when it is ready and logs each SDK connection:

```
╔═══════════════════════════════════════════════════╗
║  DevLens v0.1.0  •  Listening on :8484            ║
║  Waiting for plugin connection...                  ║
╚═══════════════════════════════════════════════════╝

[12:34:56] Connected: com.example.myapp (Pixel 8, Android 15)
[12:34:57] GET  https://api.example.com/users  200  124ms  1.2KB
```

---

## Coming from 0.4.0 (migration)

DevLens 0.5 introduces breaking changes. The OkHttp dependency was decoupled
from the SDK core, the bundled `WebSocketTransport` was extracted, and the
network plugin was split into a neutral SPI + an OkHttp adapter.

### Quick path — zero code change

If you just want your existing build to compile, swap the artifact:

```kotlin
// Before
debugImplementation("tech.devlens:plugin-network:0.4.0")

// After
debugImplementation("tech.devlens:plugin-network-legacy:0.5.0")
```

`tech.devlens:plugin-network-legacy` is a `@Deprecated` source-compat facade
that re-exports the legacy `NetworkPlugin` API (including the bundled
`interceptor()` extension) over the new neutral modules. Your existing code
keeps compiling; you'll see deprecation warnings pointing at the new
coordinates. The facade will be removed before 1.0.

### Recommended path — migrate to the neutral modules

Update your dependencies and call sites:

```kotlin
dependencies {
    debugImplementation("tech.devlens:core:0.5.0")
    debugImplementation("tech.devlens:transport-okhttp:0.5.0")
    debugImplementation("tech.devlens:plugin-network:0.5.0")
    debugImplementation("tech.devlens:plugin-network-okhttp:0.5.0")
}
```

Then in code:

```kotlin
// Before (0.4.0)
import tech.devlens.network.NetworkPlugin
val networkPlugin = NetworkPlugin()
Probe.install(
    Probe.Builder(this)
        .serverUrl(serverUrl)               // removed in 0.5
        .plugin(networkPlugin)
        .build()
)
val client = OkHttpClient.Builder()
    .addInterceptor(networkPlugin.interceptor())   // removed in 0.5
    .build()
```

```kotlin
// After (0.5.0)
import tech.devlens.network.NetworkPlugin
import tech.devlens.network.okhttp.okHttpInterceptor
import tech.devlens.transport.okhttp.WebSocketTransport

val networkPlugin = NetworkPlugin()
Probe.install(
    Probe.Builder(this)
        .transport(WebSocketTransport(serverUrl, packageName))   // required in 0.5
        .plugin(networkPlugin)
        .build()
)
val client = OkHttpClient.Builder()
    .addInterceptor(networkPlugin.okHttpInterceptor())           // new extension
    .build()
```

Three concrete changes:

1. **`Probe.Builder.serverUrl(...)` → `Probe.Builder.transport(WebSocketTransport(...))`.**
   The transport is now explicit — there's no default bundled into `:core`.
2. **`networkPlugin.interceptor()` → `networkPlugin.okHttpInterceptor()`.**
   The interceptor moved to `:plugin-network-okhttp` and became a Kotlin
   extension on the neutral `NetworkPlugin`.
3. **Package change for the interceptor call site.** Add
   `import tech.devlens.network.okhttp.okHttpInterceptor`.

### Custom HTTP client (Ktor, Cronet, …)

If your HTTP client isn't OkHttp, drop `:plugin-network-okhttp` and write a
small adapter against the neutral `MockEngine` SPI. See
[Custom transport adapter](./custom-transport-adapter.md).

### Custom WebSocket transport

If you don't want `:transport-okhttp` on your classpath (different WS client,
non-WS transport), implement `ProbeTransport` yourself. See
[Custom probe transport](./custom-probe-transport.md).

---

## Further reading

- [Custom transport adapter](./custom-transport-adapter.md) — non-OkHttp HTTP
  client integrations (Ktor, Cronet, native).
- [Custom probe transport](./custom-probe-transport.md) — non-OkHttp SDK↔CLI
  transports (different WebSocket client, non-WS transports).
- [OkHttp 4 vs 5](./okhttp-4-vs-5.md) — version compat details. Short version:
  DevLens never forces an OkHttp upgrade.

---

See the [main README](../README.md) for the full architecture overview, WebSocket protocol specification, and platform support matrix.
