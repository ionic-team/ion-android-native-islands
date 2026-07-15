package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NIIslandFactoryRegistryTest {
    @Test fun missingTypeReturnsNull() {
        assertNull(NIIslandFactoryRegistry<String>().entry("missing"))
    }

    @Test fun entryKeepsFactoryAndPolicyTogether() {
        val registry = NIIslandFactoryRegistry<String>()
        registry.register(
            "engine", setOf("create", "start"), "custom.engine",
            permission = "engine.control",
            commandPermissions = mapOf("engine.start" to "engine.start"),
            accessibilityOwner = "native",
            factory = "factory-a",
        )

        assertEquals(
            NIIslandFactoryRegistry.Entry(
                setOf("create", "start"), "custom.engine", "engine.control",
                mapOf("engine.start" to "engine.start"), "native", "factory-a",
            ),
            registry.entry("engine"),
        )
    }

    @Test fun reRegistrationAtomicallyReplacesTheWholeEntry() {
        val registry = NIIslandFactoryRegistry<String>()
        registry.register("engine", setOf("old"), "old.capability", accessibilityOwner = "web", factory = "old-factory")
        registry.register("engine", setOf("new"), "new.capability", accessibilityOwner = "native", factory = "new-factory")

        assertEquals(
            NIIslandFactoryRegistry.Entry(setOf("new"), "new.capability", null, emptyMap(), "native", "new-factory"),
            registry.entry("engine"),
        )
    }

    @Test fun registrationSurvivesIndependentConsumerLifetimes() {
        val registry = NIIslandFactoryRegistry<String>()
        registry.register("engine", setOf("create"), "custom.engine", factory = "process-factory")
        repeat(3) {
            assertEquals("process-factory", registry.entry("engine")?.factory)
        }
    }
}
