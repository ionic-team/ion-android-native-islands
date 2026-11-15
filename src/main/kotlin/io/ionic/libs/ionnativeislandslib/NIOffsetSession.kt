package io.ionic.libs.ionnativeislandslib

import org.json.JSONObject

/** An `applyScrollOffsets` report, sent against layout `layoutSeq`. */
internal data class NIOffsetReport(
    val sequence: Long,
    val layoutSeq: Long,
    val offsets: List<NIScrollOffset>,
    val documentOffsetY: Float?,
    val sentAt: Double?,
    val settled: Boolean,
    /** How far the document scrolls now; null when the page does not say. */
    val documentScrollRange: NIDocumentScrollRange? = null,
) {
    companion object {
        /** The report in `envelope`; null, after `failure`, when it is not a valid one. */
        fun read(envelope: JSONObject, failure: (code: String, message: String) -> Unit): NIOffsetReport? {
            NativeIslandsBridgeValidator.validateScrollOffsetsOperation(envelope)?.let {
                failure(it.code, it.message)
                return null
            }
            val layoutSeq = NativeIslandsBridgeValidator.readGenerations(envelope, "layoutSeq")?.get(0)
            if (layoutSeq == null) {
                failure("invalid_request", "layoutSeq must be a non-negative integer")
                return null
            }
            val offsets = envelope.getJSONArray("offsets")
            return NIOffsetReport(
                sequence = (envelope.opt("sequence") as Number).toLong(),
                layoutSeq = layoutSeq,
                offsets = List(offsets.length()) { index ->
                    val value = offsets.getJSONObject(index)
                    NIScrollOffset(value.getString("id"), value.getDouble("x").toFloat(), value.getDouble("y").toFloat())
                },
                documentOffsetY = (envelope.opt("documentOffsetY") as? Number)?.toFloat(),
                sentAt = (envelope.opt("sentAt") as? Number)?.toDouble(),
                settled = envelope.optBoolean("settled", false),
                documentScrollRange = documentScrollRange(envelope),
            )
        }
    }
}

/**
 * Whether this session's layouts and offsets carry generations, and, when they do, the newest
 * offset report sent against a layout that has not arrived yet.
 */
internal class NIOffsetSession(
    /** Carries a report's offsets on, as it applies: only reports that apply move the scroll follow. */
    private val follow: (NIOffsetReport) -> List<NIScrollOffset>,
    /** Tells the page the scrollers of a held report it could not apply. */
    private val scrollError: (containers: List<String>, reason: String) -> Unit,
) {
    private sealed interface Format {
        /** Nothing received since the session began. */
        data object Unknown : Format

        data object Unversioned : Format

        class Versioned : Format {
            var held: NIOffsetReport? = null
        }
    }

    private var format: Format = Format.Unknown

    /** Whether the report is waiting for its layout. */
    val holding: Boolean get() = (format as? Format.Versioned)?.held != null

    /** Whether a message that does or does not carry generations fits this session; the first one decides. */
    fun adopt(versioned: Boolean): Boolean =
        when (format) {
            Format.Unknown -> {
                format = if (versioned) Format.Versioned() else Format.Unversioned
                true
            }
            Format.Unversioned -> !versioned
            is Format.Versioned -> versioned
        }

    /** Applies `report` to `container`, or holds it until its layout arrives. */
    fun deliver(
        report: NIOffsetReport,
        container: NativeIslandsContainer?,
        failure: (code: String, message: String) -> Unit,
        complete: () -> Unit,
    ) {
        val sequence = report.sequence
        if (!adopt(report.layoutSeq >= 0L)) {
            failure("invalid_request", "scroll offsets must use the same generation format as this session")
            return
        }
        if (container == null) {
            hold(report)
            complete()
            return
        }
        NITrace.offsets(sequence, report.layoutSeq) {
            when (val result = container.applyScrollOffsets(report, followed(report))) {
                NIScrollOffsetResult.Applied -> {
                    NITrace.offsetOutcome(sequence, "applied")
                    complete()
                }

                NIScrollOffsetResult.Stale -> {
                    NITrace.offsetOutcome(sequence, "stale")
                    complete()
                }

                NIScrollOffsetResult.Future -> {
                    NITrace.offsetOutcome(sequence, "held")
                    hold(report)
                    complete()
                }

                is NIScrollOffsetResult.Invalid -> {
                    NITrace.offsetOutcome(sequence, "refused")
                    failure("invalid_request", result.message)
                }
            }
        }
    }

    /** Applies the held report once `container` has installed its layout; drops it when that has passed. */
    fun drain(container: NativeIslandsContainer) {
        val session = format as? Format.Versioned ?: return
        val held = session.held ?: return
        val installed = container.installedLayoutSeq
        if (held.layoutSeq > installed) return
        session.held = null
        if (held.layoutSeq < installed) return
        NITrace.heldDrained(held.sequence, installed)
        val result = container.applyScrollOffsets(held, followed(held))
        if (result is NIScrollOffsetResult.Invalid) scrollError(held.offsets.map(NIScrollOffset::id), result.message)
    }

    fun clear() {
        format = Format.Unknown
    }

    private fun followed(report: NIOffsetReport): (List<NIScrollOffset>) -> List<NIScrollOffset> =
        { admitted -> follow(report.copy(offsets = admitted)) }

    private fun hold(report: NIOffsetReport) {
        val session = format as? Format.Versioned ?: return
        val held = session.held
        if (held != null &&
            (held.layoutSeq > report.layoutSeq || (held.layoutSeq == report.layoutSeq && held.sequence >= report.sequence))
        ) {
            return
        }
        session.held = report
    }
}
