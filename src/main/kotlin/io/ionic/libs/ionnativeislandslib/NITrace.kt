package io.ionic.libs.ionnativeislandslib

import android.os.Build
import android.os.Trace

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

    inline fun offsets(
        sequence: Long,
        layoutSeq: Long,
        body: () -> Unit,
    ) = section("NI.offsets#$sequence@$layoutSeq", body)

    private fun marker(name: String) {
        if (!enabled()) return
        Trace.beginSection(name)
        Trace.endSection()
    }

    fun offsetQueued(
        sequence: Long,
        layoutSeq: Long,
    ) = marker("NI.offsets#$sequence@$layoutSeq=queued")

    fun offsetDequeued(
        sequence: Long,
        layoutSeq: Long,
    ) = marker("NI.offsets#$sequence@$layoutSeq=dequeued")

    fun offsetOutcome(
        sequence: Long,
        outcome: String,
    ) = marker("NI.offsets#$sequence=$outcome")

    fun heldDrained(
        sequence: Long,
        installedLayoutSeq: Long,
    ) = marker("NI.held#$sequence@$installedLayoutSeq")

    fun layoutInstalled(layoutSeq: Long) = marker("NI.layout#$layoutSeq=installed")
}
