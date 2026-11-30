package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NativeIslandsRegistryTest {
    @Test
    fun `registering a name again replaces its factory`() {
        val first: (Context, Activity) -> NativeIsland = { _, _ -> error("first") }
        val second: (Context, Activity) -> NativeIsland = { _, _ -> error("second") }
        NativeIslandsRegistry.register("test.replaced", NativeIslandAccessibility.NATIVE, false, first)
        NativeIslandsRegistry.register("test.replaced", NativeIslandAccessibility.NATIVE, false, second)
        assertSame(second, NativeIslandsRegistry.entry("test.replaced")?.factory)
    }

    @Test
    fun `unregistering removes the name while it still makes that factory`() {
        val factory: (Context, Activity) -> NativeIsland = { _, _ -> error("unused") }
        NativeIslandsRegistry.register("test.unregistered", NativeIslandAccessibility.NATIVE, false, factory)
        NativeIslandsRegistry.unregister("test.unregistered", factory)
        assertNull(NativeIslandsRegistry.entry("test.unregistered"))
    }

    @Test
    fun `unregistering an earlier factory keeps a later registration`() {
        val earlier: (Context, Activity) -> NativeIsland = { _, _ -> error("earlier") }
        val later: (Context, Activity) -> NativeIsland = { _, _ -> error("later") }
        NativeIslandsRegistry.register("test.kept", NativeIslandAccessibility.NATIVE, false, earlier)
        NativeIslandsRegistry.register("test.kept", NativeIslandAccessibility.NATIVE, false, later)
        NativeIslandsRegistry.unregister("test.kept", earlier)
        assertSame(later, NativeIslandsRegistry.entry("test.kept")?.factory)
    }
}
