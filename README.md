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

The runtime accepts only `create` and `update`. It validates component identity and
JSON compatibility before calling the component. Each `create` call includes the web
instance ID. Matching the current instance updates the existing component, while a new
instance replaces it with a fresh component from the factory.
`NativeIslandEventEmitting` is optional and stamps emitted payloads with the island ID
and instance. Events from replaced or disposed components are ignored.

`onResume`, `onPause`, `onDestroy`, and `setViewportVisible` have default
implementations. Components that own active resources should use those callbacks
to stop work while backgrounded, offscreen, or disposed.

A component with a protected system surface can be registered with
`register(componentName, accessibility, requiresUnobscuredSurface = true, factory)`.
The runtime clips its view, and every SurfaceView in it, to the part that is visible,
and fails it with `unsupported_surface` when it is below the WebView. From API 36, while
the page covers it, the runtime lowers its SurfaceViews below the window, where the page
cuts and tints it and the system refuses its touches, cut to the view's outline when it
has one.

A native host that places components itself, such as a list that recycles cells,
can make one with `NativeIslandsRegistry.make(componentName, context, activity)`.
It returns null for an unregistered name, and the caller owns the component's
lifecycle.

The registry lives as long as the process. A factory that holds onto its host, such
as a plugin instance, should be removed when that host is destroyed:
`NativeIslandsRegistry.unregister(componentName, factory)` removes the name only while
it still makes that factory, so a registration made since stays.

## Launch snapshot

The runtime saves the islands of the screen the app opens on, as they show at a fixed
place (not transformed, sticky, clipped, or in an inner scroller): their type, position,
shape, and last properties. It saves for three seconds after the page's first layout, if
that layout comes within ten seconds of launch, and stops at the person's first touch, so
a screen they moved to is never saved. It stores them in the app's private
SharedPreferences (`io.ionic.nativeislands.launch_cache_v2`) and shows them at the next
launch until the page's first layout replaces them. If the person touches the page before
it lays out any island, the saved islands come down and are cleared. Do not pass
properties you would not store on disk.

A host that shows a view before it creates its WebView can show these islands in it:
`NativeIslandsFirstFrame.make(activity)` returns them on a window-sized layer that takes
no touches, or `null`. Keep it in the window until the controller installs its container,
which takes the islands over instead of making them again.

## Whole-scene effects

Shell integrations can find the rigid native scene that contains the WebView and
every island plane:

```kotlin
val scene = NativeIslandsScenes.find(webView)
```

Move or wrap `scene` for effects such as pull-to-refresh or a whole-page transition.
Do not move the WebView or individual island hosts separately.

## Capabilities

`reset` reports `heldOffsets`, `tintAlphaGradient` (vertical alpha gradients on tint
regions), `protectedSurfaceCover` (from API 36, covered protected surfaces are lowered),
and `motionScale`.

## Errors

Command failures use the codes `invalid_request`, `unknown_command`, `handler_failed`,
and `internal_error`. A factory failure emits `islandError` for only the affected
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
