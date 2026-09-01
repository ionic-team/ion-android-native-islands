# IONNativeIslandsLib

The Android runtime for Native Islands. It places app-owned native views in a web
document, keeps their geometry synchronized during native WebView scrolling, clips
their declared rounded shape, preserves CSS paint order, and assigns each gesture to
one owner at pointer-down. Transparent rounded corners remain owned by the web layer.

Capacitor and Cordova bridge packages consume this library. App and plugin authors
also use it to register their own native component factories.

## Installation

```groovy
dependencies {
    implementation 'io.ionic.libs:ionnativeislands-android:1.0.0'
}
```

The artifact is expected from Maven Central:

```groovy
repositories {
    google()
    mavenCentral()
}
```

## Register a native component

Register before the first page mounts the component, such as from a Capacitor
plugin's `load()`, a Cordova plugin's `initialize()`, or
`MainActivity.onCreate()`:

```kotlin
NativeIslandsRegistry.register(
    componentName = "app.badge",
    accessibility = NativeIslandAccessibility.WEB,
) { context, _ ->
    BadgeIsland(context)
}
```

`WEB` keeps hidden web semantics as the accessibility owner. Use `NATIVE` only when
the native view intentionally owns and exposes the accessible interface. The
matching `defineNativeIsland` call must use the same ownership (`web` is the
default; set `accessibility: "native"` for `NATIVE`) so only one semantic face
exists.

Implement the small component contract:

```kotlin
class BadgeIsland(context: Context) :
    NativeIsland,
    NativeIslandEventEmitting {
    private val badge = BadgeView(context)

    override val view: View = badge
    override var eventSink: ((String, Map<String, Any?>) -> Unit)? = null

    override fun create(properties: Map<String, Any?>) {
        update(properties)
    }

    override fun update(properties: Map<String, Any?>) {
        (properties["count"] as? Number)?.let {
            badge.count = it.toInt()
        }
    }

    override fun onDestroy() {
        badge.release()
    }
}
```

The runtime accepts only `create` and `update`. It validates protocol version,
component identity, JSON compatibility, and payload size before
calling the component. `NativeIslandEventEmitting` is optional; emitted payloads
are stamped with the island id.

`onResume`, `onPause`, `onDestroy`, and `setViewportVisible` have default
implementations. Components that own active resources should use those callbacks
to stop work while backgrounded, offscreen, or disposed.

## Whole-scene effects

Shell integrations can find the rigid native scene that contains the WebView and
every island plane:

```kotlin
val scene = NativeIslandsScenes.find(webView)
```

Move or wrap `scene` for effects such as pull-to-refresh or a whole-page transition.
Do not move the WebView or individual island hosts separately.

## Errors

Command failures use stable codes: `invalid_request`, `unknown_command`,
`handler_failed`, `payload_too_large`, `unsupported_version`, and
`internal_error`. A factory failure emits `islandError` for only the affected
component.

## Requirements

- Android SDK 24+
- Kotlin 1.9+
- JDK 17 or newer

## License

MIT. See [LICENSE](LICENSE).

## Support

Report issues on the
[issue tracker](https://github.com/ionic-team/ion-android-native-islands/issues).
