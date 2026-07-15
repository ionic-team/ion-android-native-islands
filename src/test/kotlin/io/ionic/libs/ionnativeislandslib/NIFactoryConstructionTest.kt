package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NIFactoryConstructionTest {
    @Test fun createsExactlyOnce() {
        val expected = Any()
        var calls = 0

        val result = NIFactoryConstruction.run {
            calls++
            expected
        }

        assertEquals(1, calls)
        assertTrue(result is NIFactoryConstruction.Created)
        assertSame(expected, (result as NIFactoryConstruction.Created).value)
    }

    @Test fun distinguishesMissingFactoryWithoutInvokingAnything() {
        val result = NIFactoryConstruction.run<Any>(null)
        assertSame(NIFactoryConstruction.Missing, result)
    }

    @Test fun convertsThrownFactoryIntoStableFailureType() {
        val result = NIFactoryConstruction.run<Any> {
            throw IllegalStateException("secret app-owned detail")
        }

        assertEquals(
            NIFactoryConstruction.Failed("IllegalStateException"),
            result,
        )
    }
}
