package com.ghzzz.bmw.ql.domain

import kotlin.math.min

enum class Phase { OPENING, EMPTY, READY, DRAG, HANDOFF, LAUNCHING, CLOSED }
enum class Caller { SYSTEM, OTHER, UNKNOWN }
enum class EntryDecision { OPEN, BUSY, NOT_ARMED, NOT_SINGLE, NO_IDENTITY, TOUCH_ONLY, NOT_VALIDATED, ACCEPTED }

// protectedPair means the OS required the audited OEM signature permission on BOTH deliveries.
// It never means that ComponentCaller returned a UID when the platform withheld it.
data class EntrySignal(val quickSingle: Boolean, val caller: Caller, val approvedFirmware: Boolean,
                       val protectedPair: Boolean = false)
data class LaunchToken(val sid: Long, val component: String, val epoch: Long, val deadline: Long,
                       val viaKey: Boolean = false)

/**
 * A single-writer machine owned by the main thread. Timestamps are elapsed realtime,
 * never wall time. No Activity or package-manager object is kept here.
 */
class PanelSession(val sid: Long, val openedAt: Long) {
    var phase = Phase.OPENING
        private set
    var expiredWhileIdle = false
        private set
    var position = 0
        private set
    var deadline = openedAt + 2000
        private set
    var epoch = 0L
        private set
    private var options = listOf<String>()
    private var attached = false
    private var loaded = false
    private var hasFocus = false
    private var drawn = false
    private var timeout = 4000L
    private var auto = false
    private var holdRemaining: Long? = null
    private var pending: LaunchToken? = null
    private var committing: LaunchToken? = null
    private var transitionDeadline = Long.MAX_VALUE
    private var sawEntry = false
    private var canReturn = false
    val awaitingConfirmation get() = phase == Phase.HANDOFF && pending != null
    val active get() = phase == Phase.READY || phase == Phase.DRAG
    val selected get() = options.getOrNull(if (options.isEmpty()) 0 else Math.floorMod(position, options.size))
    val nextDeadline get() = min(deadline, transitionDeadline)

    fun attach(now: Long): Boolean {
        if (!alive(now) || phase != Phase.OPENING || attached) return false
        attached = true
        deadline = now + 2500
        return true
    }

    fun loaded(ids: List<String>, idle: Long, automatic: Boolean, now: Long) {
        if (!alive(now) || phase != Phase.OPENING || loaded || !attached) return
        require(ids.toSet().size == ids.size && ids.size <= QuickConfig.LIMIT && idle > 0)
        options = ids.toList()
        timeout = idle
        auto = automatic
        loaded = true
        maybeArm(now)
    }

    fun onFrame(now: Long) {
        if (!loaded || !alive(now)) return
        drawn = true
        maybeArm(now)
    }

    private fun maybeArm(now: Long) {
        if (phase == Phase.OPENING && loaded && drawn && hasFocus) {
            phase = if (options.isEmpty()) Phase.EMPTY else Phase.READY
            deadline = if (options.isEmpty()) Long.MAX_VALUE else now + timeout
        }
    }

    fun alive(now: Long): Boolean {
        if (phase != Phase.CLOSED && (now < openedAt || now >= nextDeadline)) {
            expiredWhileIdle = phase == Phase.READY && now >= deadline
            close()
        }
        return phase != Phase.CLOSED
    }

    /** A second launch is a hint, never an arbitrary target provided by the caller. */
    fun entry(signal: EntrySignal, now: Long): EntryDecision {
        if (!alive(now)) return EntryDecision.OPEN
        if (phase == Phase.OPENING || phase == Phase.LAUNCHING || pending != null) return EntryDecision.BUSY
        if (!active && phase != Phase.HANDOFF) return EntryDecision.NOT_ARMED
        val firstDelivery = !sawEntry
        if (phase == Phase.HANDOFF) sawEntry = true
        if (!auto) return EntryDecision.TOUCH_ONLY
        if (!signal.quickSingle) return EntryDecision.NOT_SINGLE
        if (signal.caller == Caller.OTHER || (signal.caller != Caller.SYSTEM && !signal.protectedPair))
            return EntryDecision.NO_IDENTITY
        if (!signal.approvedFirmware) return EntryDecision.NOT_VALIDATED
        if (signal.protectedPair && (!firstDelivery || !canReturn || phase != Phase.HANDOFF))
            return EntryDecision.NOT_ARMED
        if (active) handoff(now)
        sawEntry = true
        transitionDeadline = min(deadline, now + 500L)
        pending = LaunchToken(sid, selected!!, epoch, transitionDeadline, viaKey = true)
        return EntryDecision.ACCEPTED
    }

    fun loseFocus(now: Long, settled: Boolean = true) {
        if (!alive(now)) return
        hasFocus = false
        when {
            active -> {
                canReturn = settled && phase == Phase.READY && holdRemaining == null && hasDrawnSelection()
                handoff(now)
            }
            phase == Phase.LAUNCHING || phase == Phase.EMPTY -> close()
        }
    }

    private fun hasDrawnSelection() = drawn && loaded && selected != null

    private fun handoff(now: Long) {
        holdRemaining?.let { deadline = now + it }
        holdRemaining = null
        phase = Phase.HANDOFF
        transitionDeadline = min(deadline, now + 250L)
        sawEntry = false
    }

    fun focused(now: Long): LaunchToken? {
        if (!alive(now)) return null
        hasFocus = true
        maybeArm(now)
        if (phase != Phase.HANDOFF) return null
        val candidate = pending
        canReturn = false
        pending = null
        transitionDeadline = Long.MAX_VALUE
        phase = Phase.READY
        if (!sawEntry || candidate == null || candidate.epoch != epoch || candidate.component != selected) return null
        return reserve(candidate)
    }

    fun pauseIdle(now: Long) {
        if (!alive(now) || !active || holdRemaining != null) return
        holdRemaining = deadline - now
        deadline = Long.MAX_VALUE
    }

    fun resumeIdle(now: Long) {
        if (!alive(now) || !active) return
        holdRemaining = null
        deadline = now + timeout
    }

    fun beginDrag(now: Long) {
        if (alive(now) && active && options.size > 1) {
            pauseIdle(now)
            phase = Phase.DRAG
        }
    }
    fun endDrag(now: Long) {
        if (phase == Phase.DRAG) phase = Phase.READY
        resumeIdle(now)
    }
    fun moveTo(next: Int, now: Long): Boolean {
        if (!alive(now) || !active || !hasFocus || options.size < 2) return false
        if (holdRemaining == null) deadline = now + timeout
        if (position == next) return false
        val before = selected
        position = next
        epoch++
        return selected != before
    }

    fun tap(id: String, downEpoch: Long, now: Long): LaunchToken? {
        if (!alive(now) || phase != Phase.READY || !hasFocus || downEpoch != epoch || id !in options) return null
        return reserve(LaunchToken(sid, id, epoch, min(deadline, now + 1000)))
    }

    private fun reserve(token: LaunchToken): LaunchToken {
        phase = Phase.LAUNCHING
        transitionDeadline = token.deadline
        committing = token
        return token
    }

    /** Check again on the main thread *after* the package lookup. Only the owner can finish once. */
    fun consume(token: LaunchToken, valid: Boolean, now: Long): Boolean {
        if (!alive(now) || phase != Phase.LAUNCHING || committing !== token || !hasFocus) return false
        val ok = valid && epoch == token.epoch && token.sid == sid && token.component in options
        close()
        return ok
    }

    fun close() {
        phase = Phase.CLOSED
        pending = null
        committing = null
        canReturn = false
        holdRemaining = null
        hasFocus = false
        deadline = Long.MAX_VALUE
        transitionDeadline = Long.MAX_VALUE
    }
}
