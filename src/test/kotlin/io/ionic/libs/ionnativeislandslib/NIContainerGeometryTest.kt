package io.ionic.libs.ionnativeislandslib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NIContainerGeometryTest {
    private val rect = IslandRectK(x = 10f, y = 20f, w = 30f, h = 40f, r = 0f)

    @Test fun cssScaleTracksWebViewZoomRelativeToItsInitialScale() {
        assertEquals(3f, NIContainerGeometry.cssScale(3f, 1.5f, 1.5f), 0.0001f)
        assertEquals(4f, NIContainerGeometry.cssScale(3f, 1.5f, 2f), 0.0001f)
        assertEquals(3f, NIContainerGeometry.cssScale(3f, 0f, Float.NaN), 0.0001f)
    }

    @Test fun documentRectScalesThenSubtractsNativeScroll() {
        assertEquals(
            NIViewRect(15f, 45f, 75f, 125f),
            NIContainerGeometry.screenRect(rect, cssScale = 2f, scrollX = 5f, scrollY = -5f),
        )
    }

    @Test fun fixedRectIgnoresNativeScroll() {
        assertEquals(
            NIViewRect(20f, 40f, 80f, 120f),
            NIContainerGeometry.screenRect(rect, cssScale = 2f, scrollX = 500f, scrollY = 600f, fixed = true),
        )
    }

    @Test fun containmentUsesHalfOpenEdges() {
        val subject = NIViewRect(10f, 20f, 30f, 40f)
        assertTrue(subject.contains(10f, 20f))
        assertTrue(subject.contains(29.999f, 39.999f))
        assertFalse(subject.contains(30f, 30f))
        assertFalse(subject.contains(20f, 40f))
    }

    @Test fun touchCoordinatesInvertHostTranslationAndZoom() {
        assertEquals(
            NIViewPoint(25f, 30f),
            NIContainerGeometry.localPoint(
                screenX = 150f,
                screenY = 260f,
                hostX = 100f,
                hostY = 200f,
                scaleX = 2f,
                scaleY = 2f,
            ),
        )
    }
}
