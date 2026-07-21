package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NIIslandFactoryRegistryTest {
    @Test
    fun `registration preserves author options`() {
        val registry = NIIslandFactoryRegistry<String>()
        registry.register(
            "acme.map",
            NativeIslandAccessibility.NATIVE,
            true,
            "factory",
        )
        val entry = registry.entry("acme.map")
        assertEquals(NativeIslandAccessibility.NATIVE, entry?.accessibility)
        assertEquals(true, entry?.requiresUnobscuredSurface)
        assertEquals("factory", entry?.factory)
    }

    @Test
    fun `identical registration keeps first factory`() {
        val registry = NIIslandFactoryRegistry<Any>()
        val first = Any()
        registry.register(
            "acme.map",
            NativeIslandAccessibility.WEB,
            false,
            first,
        )
        registry.register(
            "acme.map",
            NativeIslandAccessibility.WEB,
            false,
            Any(),
        )
        assertSame(first, registry.entry("acme.map")?.factory)
    }
}
