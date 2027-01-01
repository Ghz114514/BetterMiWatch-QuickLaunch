package com.ghzzz.bmw.ql.domain

/** Only count synchronous work in the current panel. Frame time, focus and other
 * sessions never consume setup budget. Times are monotonic. */
class FrostBudget(private val startedMs: Long) {
    private var slowFrames = 0
    private var firstLateNs = -1L
    private var firstDurationNs = 0L
    private var lastLateNs = -1L

    fun preparing(nowMs: Long) = nowMs - startedMs in 0..SETUP_MS

    fun acceptFrame(
        durationNs: Long, deadlineNs: Long = -1L, intendedVsyncNs: Long = -1L,
        firstMaskDrawNs: Long = 0L
    ): Boolean {
        // The panel has already been producing frames while the tray is outside
        // the dial. Their delayed callbacks cannot measure steady blur cost.
        if (durationNs < 0L || firstMaskDrawNs < 0L ||
            (intendedVsyncNs > 0L && intendedVsyncNs <= firstMaskDrawNs)) return true
        // During transitions SurfaceFlinger may give queued frames a larger budget.
        // Count sustained overruns, not on-time completions in a deeper queue.
        val limit = deadlineNs.coerceIn(SLOW_NS, MAX_NS)
        if (durationNs <= limit) {
            slowFrames = 0
            return true
        }
        // One stall may back up several frames in the same launch transition. Check
        // the intended display times, not when the queued callbacks reach the UI.
        if (intendedVsyncNs >= 0L && lastLateNs >= 0L) {
            val gap = intendedVsyncNs - lastLateNs
            if (gap < 0L || (gap > MAX_GAP_NS && durationNs < MAX_LATE_NS)) slowFrames = 0
        }
        if (slowFrames == 0) {
            firstLateNs = intendedVsyncNs
            firstDurationNs = durationNs
        }
        lastLateNs = intendedVsyncNs
        slowFrames++
        if (slowFrames < 3) return true
        // A missing timestamp retains the conservative three-frame cut-off.
        if (firstLateNs < 0L || intendedVsyncNs <= firstLateNs) return false
        val span = intendedVsyncNs - firstLateNs
        if (span < SUSTAINED_NS) return true
        if (span >= MAX_LATE_NS) return false
        // A backed-up queue may still be draining at a healthy rate. Estimate the
        // interval between frame completions, independently of callback delivery.
        val completedSpan = span + (durationNs - firstDurationNs)
        return completedSpan < SUSTAINED_NS || completedSpan / (slowFrames - 1) < FRAME_30HZ_NS
    }

    companion object {
        const val SETUP_MS = 48L
        private const val SLOW_NS = 50_000_000L
        private const val MAX_NS = 100_000_000L
        private const val SUSTAINED_NS = 100_000_000L
        private const val FRAME_30HZ_NS = 1_000_000_000L / 30
        private const val MAX_LATE_NS = 250_000_000L
        private const val MAX_GAP_NS = 250_000_000L
    }
}
