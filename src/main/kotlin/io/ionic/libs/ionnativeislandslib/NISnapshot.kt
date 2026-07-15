package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.ImageView
import java.io.File

/**
 * Snapshot-first cold start (docs/ARCHITECTURE.md §5.6, task 32): persist a compressed frame of the composed
 * scene when the app pauses; at the NEXT launch the host activity shows it as a full-window overlay
 * IMMEDIATELY (before the WebView has painted anything), and the plugin fades it out once the first
 * ledger has applied — killing Capacitor's blank-flash / island pop-in beat.
 *
 * The overlay never intercepts input: a touch dismisses it early (the page below is already live
 * enough to receive that same touch — the listener observes and passes through).
 */
object NISnapshot {
    private const val FILE = "ni-snapshot.jpg"
    private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

    @Volatile private var overlay: ImageView? = null
    @Volatile private var shownAt = 0L

    /** Save a composed-window frame (PixelCopy — SurfaceViews included) to disk. Call on pause,
     *  while the window is still valid. Downscaled ~half + JPEG 70, encoded off-main. */
    fun save(activity: Activity, container: ViewGroup?) {
        val c = container ?: return
        if (c.width < 2 || c.height < 2) return
        // Window PixelCopy exists from API 26; older devices simply skip the boot snapshot.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        try {
            val loc = IntArray(2)
            c.getLocationInWindow(loc)
            val rect = android.graphics.Rect(loc[0], loc[1], loc[0] + c.width, loc[1] + c.height)
            val bmp = Bitmap.createBitmap(c.width / 2, c.height / 2, Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(activity.window, rect, bmp, { result ->
                if (result == android.view.PixelCopy.SUCCESS) {
                    Thread {
                        try {
                            val f = File(activity.filesDir, FILE)
                            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 70, it) }
                        } catch (_: Exception) {}
                    }.start()
                }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        } catch (_: Exception) {}
    }

    /** Show the persisted snapshot over everything, NOW. Call from the host activity's onCreate
     *  (after super) — the earliest visible moment. No-ops without a fresh, orientation-matching file. */
    fun showIfAvailable(activity: Activity) {
        try {
            val f = File(activity.filesDir, FILE)
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE_MS) return
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return
            val dm = activity.resources.displayMetrics
            if ((bmp.width > bmp.height) != (dm.widthPixels > dm.heightPixels)) return // rotated since
            val iv = ImageView(activity)
            iv.setImageBitmap(bmp)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setOnTouchListener { v, _ -> dismiss(); v.performClick(); false } // observe + pass through
            activity.addContentView(
                iv,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            overlay = iv
            shownAt = SystemClock.uptimeMillis()
            NIStartupTrace.mark("snapshotShown")
        } catch (_: Exception) {}
    }

    /** Fade the overlay out (idempotent). The plugin calls this once the first ledger applied. */
    fun dismiss() {
        val iv = overlay ?: return
        overlay = null
        NIStartupTrace.mark("snapshotDismissed")
        iv.post {
            iv.animate().alpha(0f).setDuration(280).withEndAction {
                (iv.parent as? ViewGroup)?.removeView(iv)
            }.start()
        }
    }

    fun isShowing(): Boolean = overlay != null
}

/**
 * Startup trace (the perf-HUD half of task 32, console-flavored per the owner's inspector-removal):
 * milestones as ms since process start; read from DevTools via `NativeIslands.startupTrace()`.
 */
object NIStartupTrace {
    private val marks = LinkedHashMap<String, Long>()
    private val t0: Long = android.os.Process.getStartUptimeMillis()

    @Synchronized
    fun mark(name: String) {
        if (!marks.containsKey(name)) marks[name] = SystemClock.uptimeMillis() - t0
    }

    @Synchronized
    fun snapshot(): Map<String, Long> = LinkedHashMap(marks)
}
