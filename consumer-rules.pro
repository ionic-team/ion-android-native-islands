# Consumers register island factories and implement the island protocols against this
# library's public surface; keep it intact under minification (R8 in host apps).
-keep class io.ionic.libs.ionnativeislandslib.** { public *; }
