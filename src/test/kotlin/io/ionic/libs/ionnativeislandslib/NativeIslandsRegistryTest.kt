package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.content.Context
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
}
