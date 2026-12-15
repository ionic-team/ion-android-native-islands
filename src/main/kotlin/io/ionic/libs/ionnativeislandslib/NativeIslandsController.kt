package io.ionic.libs.ionnativeislandslib

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.annotation.MainThread
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong

class NativeIslandsController(
    private val events: (event: String, payload: JSONObject) -> Unit,
) {
    private val mainHandler =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Handler.createAsync(Looper.getMainLooper())
        else Handler(Looper.getMainLooper())
    private var container: NativeIslandsContainer? = null
    private var webViewRef = WeakReference<WebView>(null)
    private var activityRef = WeakReference<Activity>(null)
    private val islands = NIMountedIslands(
        events,
        mainHandler,
        stage = { container },
        activity = { activityRef.get() },
        propertiesChanged = ::saveLaunchSnapshotIfNeeded,
    )

    /** The layout the islands show now, as accepted: the page's last, or the launch snapshot's. */
    private var shown = NILayout.EMPTY

    /** How far the page has got in replacing the launch snapshot with its own layouts. */
    private sealed interface LaunchPhase {
        /** No layout from the page yet, and no launch snapshot shown. */
        data object Waiting : LaunchPhase

        /** The launch snapshot's islands are up until the page's first layout replaces them. */
        data object ShowingSnapshot : LaunchPhase

        /** The page's first layout was applied at `sinceNanos`. */
        data class Live(val sinceNanos: Long) : LaunchPhase
    }

    private var launch: LaunchPhase = LaunchPhase.Waiting

    /** When this controller started, with its app. */
    private val startedAt = System.nanoTime()

    /** The person has touched the page, so what it shows from then on may be a screen they moved to. */
    private var touched = false
    private var launchSaveQueued = false
    private val pageClock = NIPageClock()
    private val frameClock = NIFrameClock()
    private val scrollFollow = NIScrollFollow(pageClock, frameClock) { offsets -> container?.stepScrollOffsets(offsets) }
    private val offsetSession = NIOffsetSession(
        follow = { report -> scrollFollow.offsets(report, frameClock.now()) { id -> container?.fingerScrollVelocity(id) } },
        scrollError = { containers, reason ->
            events("scrollError", JSONObject().put("containers", JSONArray(containers)).put("reason", reason))
        },
    )
    private var hostResumed = true

    /**
     * The page session a bridge message was sent in: a reset starts a new one on the thread that
     * asks for it, so what the page sent before it and reaches the main thread after it is dropped.
     */
    private val session = AtomicLong()

    @Volatile private var disposed = false

    fun bind(webView: WebView?, activity: Activity?) {
        if (disposed) return
        if (webView != null) webViewRef = WeakReference(webView)
        if (activity != null) activityRef = WeakReference(activity)
    }

    fun ensureContainer() {
        if (disposed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::ensureContainer)
            return
        }
        if (container != null) return
        val webView = webViewRef.get() ?: return
        val installed = NativeIslandsContainer.install(webView, pageClock, frameClock, scrollFollow, islands::setViewportVisible) ?: return
        container = installed
        installed.onPageTouch = ::pageTouched
        installed.setResumed(hostResumed)
        loadLaunchSnapshot()
    }

    /** Validates and applies an `applyLayout` envelope; `complete` gets the acknowledgement for the page. */
    fun submitLayout(
        envelope: JSONObject,
        failure: (code: String, message: String) -> Unit,
        complete: (JSONObject) -> Unit,
    ) {
        val epoch = session.get()
        val receivedAt = System.nanoTime()
        val layout = NILayoutPayload.read(envelope, failure) ?: return
        postInSession(epoch, failure) { applyLayout(layout, receivedAt, failure, complete) }
    }

    /** Validates and applies an `applyScrollOffsets` envelope. */
    fun submitScrollOffsets(
        envelope: JSONObject,
        failure: (code: String, message: String) -> Unit,
        complete: () -> Unit,
    ) {
        val epoch = session.get()
        val receivedAt = System.nanoTime()
        val report = NIOffsetReport.read(envelope, failure) ?: return
        NITrace.offsetQueued(report.sequence, report.layoutSeq)
        postInSession(epoch, failure) { applyOffsets(report, receivedAt, failure, complete) }
    }

    /** Validates a `command` envelope and delivers it to its island. */
    fun submitCommand(
        envelope: JSONObject,
        failure: (code: String, message: String) -> Unit,
        complete: () -> Unit,
    ) {
        val epoch = session.get()
        val command = readCommand(envelope, failure) ?: return
        postInSession(epoch, failure) { applyCommand(command, failure, complete) }
    }

    /** Runs `block` on the main thread, unless the session `epoch` was reset before it gets there. */
    private fun postInSession(epoch: Long, failure: (code: String, message: String) -> Unit, block: () -> Unit) {
        mainHandler.post {
            if (epoch == session.get()) block() else failure("internal_error", RESET)
        }
    }

    /** Receives scroll offsets from the page's scroll channel. */
    @MainThread
    fun receiveScrollOffsets(message: String) {
        if (disposed) return
        val receivedAt = System.nanoTime()
        val envelope = parseObject(message) ?: run {
            reportScrollRejected("scroll offsets must be a JSON object")
            return
        }
        val rejected = { _: String, reason: String -> reportScrollRejected(reason) }
        val report = NIOffsetReport.read(envelope, rejected) ?: return
        NITrace.offsetQueued(report.sequence, report.layoutSeq)
        applyOffsets(report, receivedAt, rejected)
    }

    /** Answers a `{ id, operation, payload }` message from the page's direct channel through `reply`. */
    @MainThread
    fun receiveDirect(message: String, reply: (String) -> Unit) {
        val outer = parseObject(message) ?: run {
            reply(directError(null, "invalid_request", "operation payload must be a JSON object"))
            return
        }
        val id = (outer.opt("id") as? Number)?.toLong()
        if (disposed) {
            reply(directError(id, "internal_error", DISPOSED))
            return
        }
        val operation = outer.opt("operation") as? String
        val envelope = outer.optJSONObject("payload")
        if (operation == null || envelope == null) {
            reply(directError(id, "invalid_request", "operation payload must be an object"))
            return
        }
        val failure = { code: String, reason: String -> reply(directError(id, code, reason)) }
        when (operation) {
            "applyLayout" -> {
                val receivedAt = System.nanoTime()
                NILayoutPayload.read(envelope, failure)?.let { layout ->
                    applyLayout(layout, receivedAt, failure) { reply(directResult(id, it)) }
                }
            }
            "command" -> readCommand(envelope, failure)?.let { command ->
                applyCommand(command, failure) { reply(directResult(id, JSONObject())) }
            }
            else -> failure("invalid_request", "unknown operation")
        }
    }

    private fun directResult(id: Long?, result: JSONObject): String =
        JSONObject().apply {
            if (id != null) put("id", id)
            put("result", result)
        }.toString()

    private fun directError(id: Long?, code: String, message: String): String =
        JSONObject().apply {
            if (id != null) put("id", id)
            put("error", JSONObject().put("code", code).put("message", message))
        }.toString()

    /**
     * Applies a checked layout that arrived at `receivedAt`; `complete` gets the acknowledgement,
     * with the page time it was applied at.
     */
    @MainThread
    private fun applyLayout(
        layout: NILayout,
        receivedAt: Long,
        failure: (code: String, message: String) -> Unit,
        complete: (JSONObject) -> Unit,
    ) {
        if (disposed) {
            failure("internal_error", DISPOSED)
            return
        }
        layout.sentAt?.let { pageClock.sample(it, receivedAt) }
        ensureContainer()
        if (!offsetSession.adopt(layout.layoutSeq >= 0L)) {
            failure("invalid_request", "layout generation format does not match the rest of this session")
            return
        }
        if (container?.acceptsLayout(layout.layoutSeq) == false) {
            complete(NativeIslandsCapabilities.layoutAcknowledgement())
            return
        }
        if (layout.components.any { it.active } && container?.isBeside(webViewRef.get()) != true) {
            failure(
                "internal_error",
                "Native Islands could not install its native host because the WebView is not attached.",
            )
            return
        }
        val wasShowingSnapshot = launch == LaunchPhase.ShowingSnapshot
        if (launch !is LaunchPhase.Live) launch = LaunchPhase.Live(System.nanoTime())
        val accepted = islands.accept(layout, adoptSnapshot = wasShowingSnapshot)
        shown = layout.copy(components = accepted, scrollContainers = scrollFollow.layout(layout, offsetSession.holding))
        container?.applyLedger(shown)
        saveLaunchSnapshotIfNeeded()
        NITrace.layoutInstalled(layout.layoutSeq)
        container?.let(offsetSession::drain)
        complete(NativeIslandsCapabilities.layoutAcknowledgement(pageClock.pageTime(System.nanoTime())))
    }

    /** Applies a checked report that arrived at `receivedAt`, or holds it for its layout. */
    @MainThread
    private fun applyOffsets(
        report: NIOffsetReport,
        receivedAt: Long,
        failure: (code: String, message: String) -> Unit,
        complete: () -> Unit = {},
    ) {
        NITrace.offsetDequeued(report.sequence, report.layoutSeq)
        if (disposed) {
            failure("internal_error", DISPOSED)
            return
        }
        report.sentAt?.let { pageClock.sample(it, receivedAt) }
        offsetSession.deliver(report, container, failure, complete)
    }

    private fun reportScrollRejected(reason: String) {
        events("scrollRejected", JSONObject().put("reason", reason))
    }

    /** `message` as a JSON object; null when it is not one, or nests deeper than Android's recursive parser reaches. */
    private fun parseObject(message: String): JSONObject? =
        try {
            JSONObject(message)
        } catch (_: org.json.JSONException) {
            null
        } catch (_: StackOverflowError) {
            null
        }

    private fun readCommand(envelope: JSONObject, failure: (code: String, message: String) -> Unit): NIIslandCommand? {
        NativeIslandsBridgeValidator.validateCommandOperation(envelope)?.let {
            failure(it.code, it.message)
            return null
        }
        return NIIslandCommand(
            island = envelope.opt("island") as String,
            type = envelope.opt("islandType") as String,
            method = envelope.opt("method") as String,
            params = NativeIslandsJson.objectToMap(envelope.opt("params") as? JSONObject ?: JSONObject()),
            instance = NativeIslandsBridgeValidator.commandInstance(envelope),
        )
    }

    @MainThread
    private fun applyCommand(
        command: NIIslandCommand,
        failure: (code: String, message: String) -> Unit,
        complete: () -> Unit,
    ) {
        if (disposed) {
            failure("internal_error", DISPOSED)
            return
        }
        islands.command(command, failure, complete)
    }

    /** Validates a `reset` envelope and resets the session; `complete` gets native's capabilities. */
    fun submitReset(
        envelope: JSONObject,
        failure: (code: String, message: String) -> Unit,
        complete: (JSONObject) -> Unit,
    ) {
        NativeIslandsBridgeValidator.validateOperation("reset", envelope)?.let {
            failure(it.code, it.message)
            return
        }
        reset { complete(NativeIslandsCapabilities.sessionCapabilities()) }
    }

    fun reset(complete: () -> Unit = {}) {
        session.incrementAndGet()
        mainHandler.post {
            if (disposed) {
                complete()
                return@post
            }
            if (launch == LaunchPhase.ShowingSnapshot) {
                // The launch snapshot stays up until the page's first layout replaces it.
                islands.resetKeepingIslands()
            } else {
                islands.destroyAll()
                shown = NILayout.EMPTY
            }
            clearScrollSession()
            complete()
        }
    }

    fun onHostResume() = setHostResumed(true)

    fun onHostPause() = setHostResumed(false)

    private fun setHostResumed(resumed: Boolean) {
        if (disposed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setHostResumed(resumed) }
            return
        }
        hostResumed = resumed
        islands.setHostResumed(resumed)
        container?.setResumed(resumed)
    }

    fun dispose() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::dispose)
            return
        }
        if (disposed) return
        disposed = true
        islands.destroyAll()
        clearScrollSession()
        container?.uninstall()
        container = null
    }

    private fun clearScrollSession() {
        offsetSession.clear()
        scrollFollow.clear()
        pageClock.clear()
    }

    /**
     * Shows the islands of a first frame shown before the WebView, or reads the launch snapshot off the
     * main thread and shows it unless the page has laid out first.
     */
    private fun loadLaunchSnapshot() {
        if (launch != LaunchPhase.Waiting) return
        NativeIslandsFirstFrame.take(webViewRef.get())?.let { (snapshot, made) ->
            showLaunchSnapshot(snapshot, made)
            return
        }
        val context = activityRef.get()?.applicationContext ?: return
        Thread({
            val snapshot = NativeIslandsLaunchCache.load(context) ?: return@Thread
            mainHandler.post { showLaunchSnapshot(snapshot) }
        }, "NativeIslandsLaunchCache").start()
    }

    private fun showLaunchSnapshot(snapshot: NativeIslandsLaunchCache.Snapshot, made: Map<String, NativeIsland> = emptyMap()) {
        if (disposed || container == null || launch != LaunchPhase.Waiting || touched || !islands.isEmpty) {
            made.values.forEach(NativeIsland::onDestroy)
            return
        }
        val components = islands.mountSnapshot(snapshot, made) {
            NativeIslandsLaunchCache.clear(activityRef.get()?.applicationContext)
        }
        if (components.isEmpty()) return
        val validIds = components.mapTo(HashSet()) { it.id }
        shown = NILayout(
            components,
            snapshot.order.filter(validIds::contains),
            canvasColor = snapshot.canvasColor,
            webViewOrigin = snapshot.webViewOrigin,
        )
        container?.applyLedger(shown)
        launch = LaunchPhase.ShowingSnapshot
    }

    /**
     * The person touched the page: a launch snapshot still up, with no layout from the page, belongs to
     * another screen, since the page is in use and shows no islands. It comes down and is cleared.
     */
    private fun pageTouched() {
        if (touched) return
        touched = true
        if (launch != LaunchPhase.ShowingSnapshot) return
        // Not while the touch is being dispatched to the islands it removes.
        mainHandler.post {
            if (disposed || launch != LaunchPhase.ShowingSnapshot) return@post
            islands.destroyAll()
            shown = NILayout.EMPTY
            launch = LaunchPhase.Waiting
            NativeIslandsLaunchCache.clear(activityRef.get()?.applicationContext)
        }
    }

    /** Saves the launch snapshot once this main-loop turn ends, while the page is in its launch window. */
    private fun saveLaunchSnapshotIfNeeded() {
        if (launchSaveQueued || !inLaunchWindow()) return
        launchSaveQueued = true
        mainHandler.post {
            launchSaveQueued = false
            if (disposed || !inLaunchWindow()) return@post
            val webView = webViewRef.get() ?: return@post
            val origin = IntArray(2)
            webView.getLocationInWindow(origin)
            val density = webView.resources.displayMetrics.density
            NativeIslandsLaunchCache.save(
                webView.context.applicationContext,
                shown,
                origin[0] / density to origin[1] / density,
                islands::properties,
            )
        }
    }

    private fun inLaunchWindow(): Boolean {
        val live = launch as? LaunchPhase.Live ?: return false
        return !touched && NativeIslandsLaunchCache.inLaunchWindow(startedAt, live.sinceNanos, System.nanoTime())
    }

    internal companion object {
        private const val DISPOSED = "Native Islands controller is disposed."
        private const val RESET = "Native Islands session was reset before this operation arrived."
    }
}
