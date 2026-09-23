package io.ionic.libs.ionnativeislandslib

import android.os.Build
import android.os.Trace

/**
 * Systrace sections for offset processing: the handler handoff, main-thread
 * work, the sample outcome, and the installation a held sample is waiting for.
 *
 * These exist so a delay can be attributed to a stage instead of guessed at. A
 * section is opened only while a capture is actually being traced, so nothing
 * is recorded on an ordinary run, and the identifiers carried are the same
 * generation and sequence numbers the web side records: the two clocks are not
 * shared, so the records are lined up by identifier, never by subtraction.
 *
 * Capture with `perfetto` or `systrace` and read the sections named `NI.*`.
 * Nothing here decides whether a frame was presented; that is what Android's
 * own frame timeline is for.
 */
internal object NITrace {
    private fun enabled(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()

    private inline fun section(
        name: String,
        body: () -> Unit,
    ) {
        if (!enabled()) {
            body()
            return
        }
        Trace.beginSection(name)
        try {
            body()
        } finally {
            Trace.endSection()
        }
    }

    /** The main-thread work for one offset sample, before its outcome is known. */
    inline fun offsets(
        sequence: Long,
        layoutSeq: Long,
        body: () -> Unit,
    ) = section("NI.offsets#$sequence@$layoutSeq", body)

    /**
     * A moment rather than a span, written as an empty section. Trace capture
     * is disabled below API 29, where Trace.isEnabled() is unavailable.
     */
    private fun marker(name: String) {
        if (!enabled()) return
        Trace.beginSection(name)
        Trace.endSection()
    }

    /** Parsed offsets are about to be posted to the Android main handler. */
    fun offsetQueued(
        sequence: Long,
        layoutSeq: Long,
    ) = marker("NI.offsets#$sequence@$layoutSeq=queued")

    /** The posted callback has started, before format/container checks. */
    fun offsetDequeued(
        sequence: Long,
        layoutSeq: Long,
    ) = marker("NI.offsets#$sequence@$layoutSeq=dequeued")

    /** What became of a sample: applied, stale, held for a layout, or refused. */
    fun offsetOutcome(
        sequence: Long,
        outcome: String,
    ) = marker("NI.offsets#$sequence=$outcome")

    /** A held sample released because the layout it named is now installed. */
    fun heldDrained(
        sequence: Long,
        installedLayoutSeq: Long,
    ) = marker("NI.held#$sequence@$installedLayoutSeq")

    /** A layout generation finished installing on the main thread. */
    fun layoutInstalled(layoutSeq: Long) = marker("NI.layout#$layoutSeq=installed")
}
