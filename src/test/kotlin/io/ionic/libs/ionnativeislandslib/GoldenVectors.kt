// Wire-codec golden vectors (test fixture; regenerate via codegen/golden-vectors.json).

package io.ionic.libs.ionnativeislandslib

internal data class NIGoldenVector(val name: String, val input: String, val canonical: String)

internal object NIGoldenVectors {
    val ALL = listOf(
        NIGoldenVector("empty", "{}", "{}"),
        NIGoldenVector("command", "{\"type\":\"command\",\"protocolVersion\":2,\"island\":\"map-1\",\"islandType\":\"map\",\"method\":\"setCamera\",\"params\":{\"zoom\":13,\"lng\":56.78,\"lat\":12.34}}", "{\"island\":\"map-1\",\"islandType\":\"map\",\"method\":\"setCamera\",\"params\":{\"lat\":12.34,\"lng\":56.78,\"zoom\":13},\"protocolVersion\":2,\"type\":\"command\"}"),
        NIGoldenVector("nested-unicode", "{\"label\":\"Harbor 🌊\",\"enabled\":true,\"nothing\":null,\"items\":[3,0.125,\"line\\nbreak\",{\"z\":false,\"a\":\"quote \\\" slash /\"}]}", "{\"enabled\":true,\"items\":[3,0.125,\"line\\nbreak\",{\"a\":\"quote \\\" slash /\",\"z\":false}],\"label\":\"Harbor 🌊\",\"nothing\":null}"),
    )
}
