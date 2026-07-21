package io.ionic.libs.ionnativeislandslib

internal object NIMotionPreflightScript {
    const val INTERFACE_NAME = "__NativeIslandsMotion"
    const val HELPER_NAME = "__CAPACITOR_NATIVE_ISLANDS_SCROLL_PREPARE__"

    fun source(token: String): String =
        """
        (() => {
          if (typeof window["$HELPER_NAME"] === "function") return;
          window["$HELPER_NAME"] = (containerIds, sequence) => {
            if (
              !Array.isArray(containerIds) ||
              containerIds.length > 256 ||
              !Number.isSafeInteger(sequence) ||
              sequence < 0
            ) {
              return false;
            }
            const seen = new Set();
            for (const id of containerIds) {
              if (
                typeof id !== "string" ||
                !/^[A-Za-z_][A-Za-z0-9._:-]*${'$'}/.test(id) ||
                id.length > 64 ||
                seen.has(id)
              ) {
                return false;
              }
              seen.add(id);
            }
            try {
              const bridge = window["$INTERFACE_NAME"];
              return bridge?.preflight(
                "$token",
                JSON.stringify({ containerIds, sequence }),
              ) === true;
            } catch (_) {
              return false;
            }
          };
        })();
        """.trimIndent()
}
