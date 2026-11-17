package io.ionic.libs.ionnativeislandslib

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

/**
 * Checks native geometry against the browser. `geometry-oracle.json` holds random pages Chrome
 * drew: the layout the page sent for each, then the page scrolled to a few places, with the
 * offsets the page reported there and the box Chrome drew every island in. Given only that layout
 * and those offsets, native must draw each island in the same box. A page the runtime plans on
 * every frame (`follows`), as native cannot follow it from offsets alone, is checked against the
 * layout it sent for each place. A navigation is checked at times as it runs, against the layout
 * native holds at each.
 *
 * Regenerate it from capacitor-native-islands, after `npm run build` and
 * `npm --prefix example-app run build`:
 * `node scripts/geometry-oracle.mjs android ../ion-android-native-islands/src/test/resources/geometry-oracle.json`
 */
class NIGeometryOracleTest {
    @Test
    fun `native draws every island in the box Chrome draws it in, as the page scrolls`() {
        val fixture = JSONObject(javaClass.classLoader!!.getResource("geometry-oracle.json")!!.readText())
        val cases = fixture.getJSONArray("cases")
        val misses = ArrayList<String>()
        var checked = 0
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val seed = case.getInt("seed")
            val viewport = case.getJSONArray("viewport")
            val scrollers = NIInnerScrollState()
            var layout = read(case.getJSONObject("layout"), seed)
            scrollers.replaceTopology(layout.scrollContainers, layout.offsetSeq)
            val states = case.getJSONArray("states")
            for (place in 0 until states.length()) {
                val state = states.getJSONObject(place)
                // A page planned on every frame sent native a layout for this place.
                state.optJSONObject("layout")?.let {
                    layout = read(it, seed)
                    scrollers.replaceTopology(layout.scrollContainers, layout.offsetSeq)
                }
                scrollers.step(offsets(state.getJSONArray("offsets")))
                val projection = NIScreenProjection(
                    scale = 1f,
                    rootScrollX = state.getDouble("scrollX").toFloat(),
                    documentY = state.getDouble("scrollY").toFloat(),
                    viewportWidth = viewport.getDouble(0).toFloat(),
                    viewportHeight = viewport.getDouble(1).toFloat(),
                    scrollers = scrollers,
                    motions = layout.motions,
                    // A navigation was read at a time as it ran; a scroll, whenever.
                    pageTime = if (state.has("time")) state.getDouble("time") else layout.sentAt ?: 0.0,
                )
                val chrome = state.getJSONObject("islands")
                for (component in layout.components) {
                    val rect = component.shownRect ?: continue
                    val expected = chrome.optJSONArray(component.id) ?: continue
                    val box = projection.drawn(component, rect).box
                    val drawn = floatArrayOf(box.left, box.top, box.right, box.bottom)
                    checked++
                    val off = (0 until 4).maxOf { abs(drawn[it] - expected.getDouble(it).toFloat()) }
                    if (off > TOLERANCE_PX) {
                        misses += "page $seed, place $place, ${component.id}: native ${drawn.joinToString()} " +
                            "Chrome ${(0 until 4).joinToString { expected.getDouble(it).toString() }} (off $off px)"
                    }
                }
            }
        }
        assertTrue("the fixture checked no island", checked > 0)
        assertTrue(
            "${misses.size} of $checked island boxes differ from Chrome's (${fixture.getString("browser")}):\n" +
                misses.take(MISSES_SHOWN).joinToString("\n"),
            misses.isEmpty(),
        )
    }

    private fun read(payload: JSONObject, seed: Int): NILayout =
        NILayoutPayload.read(payload) { code, message -> fail("page $seed: the layout was refused ($code: $message)") }!!

    private fun offsets(values: JSONArray): List<NIScrollOffset> = List(values.length()) {
        val value = values.getJSONObject(it)
        NIScrollOffset(value.getString("id"), value.getDouble("x").toFloat(), value.getDouble("y").toFloat())
    }

    private companion object {
        /** Layouts round to hundredths of a CSS px, and Chrome draws at quarters. */
        const val TOLERANCE_PX = 0.5f
        const val MISSES_SHOWN = 20
    }
}
