package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NIWeakReferenceRegistryTest {
    @Test
    fun `a registered scene can be replaced and removed`() {
        val registry = NIWeakReferenceRegistry<Any, Any>()
        val key = Any()
        val first = Any()
        val second = Any()

        registry.put(key, first)
        assertSame(first, registry.get(key))

        registry.put(key, second)
        assertSame(second, registry.get(key))

        registry.remove(key)
        assertNull(registry.get(key))
    }
}
