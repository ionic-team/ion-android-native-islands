# IONNativeIslandsLib

The Android native library for Native Islands: real platform views composited into web
content at arbitrary z-index. It hosts island views behind (or above) a transparent
WebView, keeps them glued to the page through native scroll riding, routes touches to
whichever layer owns them, and enforces a per-type command/permission policy for every
island an app or plugin registers.

This library is consumed by the bridge plugins (`@capacitor/native-islands`,
`cordova-outsystems-native-islands`). Depend on it directly when a native plugin
registers its own island types.

## Installation

### Gradle

Add the following to your module's `build.gradle` file:

```groovy
dependencies {
    implementation 'io.ionic.libs:ionnativeislands-android:1.0.0'
}
```

Make sure you have the appropriate Maven repository declared in your project-level
`build.gradle` or `settings.gradle`:

```groovy
repositories {
    google()
    mavenCentral()
}
```

## Usage

### Registering an island

An island type is a native view factory plus its command policy. Register it before the
first page that uses it lays out — a Capacitor plugin's `load()`, a Cordova plugin's
`initialize`, or the app's `MainActivity.onCreate` are all early enough:

```kotlin
NativeIslandsRegistry.register(
    type = "acme.badge",
    allowedCommands = setOf("create", "setCount", "setTheme"),
    capability = "acme.badge",
    permission = "acme.badge.view",
    factory = { context, activity -> AcmeBadgeIsland(context) },
)
```

The web side references the type from markup (`defineIsland` in the JS package); the
host app grants `capability` and `permission` in its plugin configuration. A type whose
permission the app has not granted degrades to its web fallback at mount — nothing
crashes and nothing renders half-native.

### Island protocol

```kotlin
class AcmeBadgeIsland(context: Context) : NativeIsland, NativeIslandEventEmitting {
    override val view: View = BadgeView(context)
    override var eventSink: ((String, Map<String, Any?>) -> Unit)? = null

    override fun command(method: String, params: Map<String, Any?>) {
        when (method) {
            "create", "setCount" -> (params["count"] as? Number)?.let { view.count = it.toInt() }
        }
    }

    override fun onResume() {}
    override fun onPause() {}
    override fun onDestroy() {}
}
```

- `NativeIslandResponding` — implement for commands that answer with a value; the
  controller tries it first and falls through to `command` when it returns `false`.
- `NativeIslandEventEmitting` — the controller installs `eventSink` and stamps every
  payload with the island id, so events always reach the web as `{island, ...payload}`.
- `TouchObserver` — receive touch coordinates at native event rate without taking
  ownership of the gesture (a page scroll stays a page scroll).
- `NIActivityVisibilityGate` — combine `setViewportVisible` and `onResume`/`onPause`
  so an offscreen or backgrounded island never burns battery.

### Container integration

The bridge plugins own container installation. An embedder wiring the library directly
binds the controller to its WebView and forwards lifecycle:

```kotlin
val controller = NativeIslandsController(security) { event, payload -> /* deliver to web */ }
controller.bind(webView, activity)
controller.ensureContainer()
```

## Error handling

Command dispatch answers with typed codes rather than exceptions: `invalid_request`,
`unknown_command`, `permission_denied`, `handler_failed`, `payload_too_large`,
`unsupported_version`, `internal_error`. A failed island mount reports `islandError`
to the web and degrades only that island.

## Requirements

- Android SDK 24+ (scene capture requires 26+ and degrades gracefully below)
- Kotlin 1.9+
- Java 17

## License

`IONNativeIslandsLib` is available under the MIT license. See the [LICENSE](LICENSE)
file for more info.

## Support

- Report issues on the [issue tracker](https://github.com/ionic-team/ion-android-native-islands/issues)
