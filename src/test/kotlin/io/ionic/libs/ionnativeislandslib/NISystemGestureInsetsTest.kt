package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NISystemGestureInsetsTest {
    private val insets = NISystemGestureInsets(left = 20f, top = 4f, right = 12f, bottom = 24f)

    @Test fun detectsEachProtectedEdge() {
        assertTrue(insets.contains(0f, 100f, 400f, 800f))
        assertTrue(insets.contains(200f, 0f, 400f, 800f))
        assertTrue(insets.contains(399f, 100f, 400f, 800f))
        assertTrue(insets.contains(200f, 799f, 400f, 800f))
    }

    @Test fun exactInnerBoundaryBelongsToContent() {
        assertFalse(insets.contains(20f, 100f, 400f, 800f))
        assertFalse(insets.contains(200f, 4f, 400f, 800f))
        assertFalse(insets.contains(387f, 100f, 400f, 800f))
        assertFalse(insets.contains(200f, 775f, 400f, 800f))
    }

    @Test fun interiorIsNotProtected() {
        assertFalse(insets.contains(200f, 300f, 400f, 800f))
    }

    @Test fun zeroInsetsProtectNothing() {
        assertFalse(NISystemGestureInsets().contains(0f, 0f, 400f, 800f))
    }

    @Test fun pointsOutsideTheViewAreNotClassifiedAsEdges() {
        assertFalse(insets.contains(-1f, 20f, 400f, 800f))
        assertFalse(insets.contains(400f, 20f, 400f, 800f))
    }
}
