package io.ionic.libs.ionnativeislandslib

import android.os.Build
import android.os.Trace

/** System trace sections and markers; their names are only built while tracing is on. */
internal object NITrace {
    @PublishedApi
    internal fun enabled(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()

    inline fun offsets(
        sequence: Long,
        layoutSeq: Long,
        body: () -> Unit,
    ) {
        if (!enabled()) {
            body()
            return
        }
        Trace.beginSection("NI.offsets#$sequence@$layoutSeq")
        try {
            body()
        } finally {
            Trace.endSection()
        }
    }

    private inline fun marker(name: () -> String) {
        if (enabled()) mark(name())
    }

    private fun mark(name: String) {
        Trace.beginSection(name)
        Trace.endSection()
    }

    fun offsetQueued(
        sequence: Long,
        layoutSeq: Long,
    ) = marker { "NI.offsets#$sequence@$layoutSeq=queued" }

    fun offsetDequeued(
        sequence: Long,
        layoutSeq: Long,
    ) = marker { "NI.offsets#$sequence@$layoutSeq=dequeued" }

    fun offsetOutcome(
        sequence: Long,
        outcome: String,
    ) = marker { "NI.offsets#$sequence=$outcome" }

    fun heldDrained(
        sequence: Long,
        installedLayoutSeq: Long,
    ) = marker { "NI.held#$sequence@$installedLayoutSeq" }

    fun layoutInstalled(layoutSeq: Long) = marker { "NI.layout#$layoutSeq=installed" }

    fun fingerDrag(message: () -> String) = marker { "NI.fingerDrag ${message()}" }
}
