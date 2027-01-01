package com.ghzzz.bmw.ql.domain

import org.junit.Assert.*
import org.junit.Test

class FrostBudgetTest {
    @Test fun expiredOrOutOfOrderPreparationIsNeverActivated() {
        val budget = FrostBudget(1100)
        assertFalse(budget.preparing(1099))
        assertTrue(budget.preparing(1100))
        assertTrue(budget.preparing(1148))
        assertFalse(budget.preparing(1149))
    }

    @Test fun sustainedLateFramesDisableBlurButBreathingRoomResetsTheCount() {
        val budget = FrostBudget(0)
        repeat(2) { assertTrue(budget.acceptFrame(55_000_000L)) }
        assertTrue(budget.acceptFrame(20_000_000L))
        assertTrue(budget.acceptFrame(55_000_000L))
        assertTrue(budget.acceptFrame(-1L))
        assertTrue(budget.acceptFrame(53_000_000L))
        assertFalse(budget.acceptFrame(65_000_000L))
    }

    @Test fun lateFramesAndExpiredWorkCannotSuppressTheNextLaunch() {
        val first = FrostBudget(1000)
        assertFalse(first.preparing(1200))
        repeat(3) { first.acceptFrame(99_000_000) }
        assertFalse(first.acceptFrame(60_000_000))
        val reopened = FrostBudget(1201)
        assertTrue(reopened.preparing(1209))
        assertTrue(reopened.acceptFrame(61_000_000))
    }

    @Test fun startupFramesWhichMeetAnExtendedDeadlineDoNotDisableTheFrost() {
        val budget = FrostBudget(0)
        for ((duration,deadline) in listOf(69 to 50, 70 to 83, 61 to 83, 71 to 50, 51 to 50)) {
            assertTrue(budget.acceptFrame(duration * 1_000_000L, deadline * 1_000_000L))
        }
        assertFalse(budget.acceptFrame(52_000_000L, 50_000_000L))
    }

    @Test fun aBadOrMissingPlatformDeadlineStillHasAHardUpperBound() {
        val budget = FrostBudget(0)
        assertTrue(budget.acceptFrame(120_000_000L,Long.MAX_VALUE))
        assertTrue(budget.acceptFrame(120_000_000L,-1))
        assertFalse(budget.acceptFrame(120_000_000L,0))
    }

    @Test fun aSingleLaunchStallInTheRenderQueueDoesNotDisableTheEntireTray() {
        val budget = FrostBudget(0)
        fun frame(ms: Long, duration: Long, deadline: Long) =
            budget.acceptFrame(duration * 1_000_000, deadline * 1_000_000, ms * 1_000_000)
        // Intended vsync, total duration, app deadline from two Wear OS transitions.
        assertTrue(frame(117, 78, 33))
        assertTrue(frame(133, 100, 83))
        assertTrue(frame(150, 145, 100))
        assertTrue(frame(200, 119, 117))
        assertTrue(frame(267, 70, 83))
        assertTrue(frame(333, 105, 50))
        assertTrue(frame(350, 117, 117))
        assertTrue(frame(367, 158, 117))
        assertTrue(frame(450, 92, 100))
        assertTrue(frame(500, 80, 33))
        assertTrue(frame(550, 80, 33))
        assertFalse(frame(600, 80, 33))
    }

    @Test fun separateGesturesAndClockDiscontinuitiesStartFreshSequences() {
        val budget = FrostBudget(0)
        fun late(ms: Long) = budget.acceptFrame(110_000_000L, 50_000_000L, ms * 1_000_000)
        assertTrue(late(100))
        assertTrue(late(160))
        assertTrue(late(430))
        assertTrue(late(490))
        assertTrue(late(350))
        assertTrue(late(410))
        assertFalse(late(460))
    }

    @Test fun aFrozenClockCannotSuppressTheSafetyCutoff() {
        val budget = FrostBudget(0)
        repeat(2) { assertTrue(budget.acceptFrame(65_000_000, 30_000_000, 0)) }
        assertFalse(budget.acceptFrame(65_000_000, 30_000_000, 0))
    }

    @Test fun framesDrainingFromOneGpuStallAreNotIndependentSlowFrames() {
        val budget = FrostBudget(0)
        // On screen recording the queue spans 117 ms but drains in about 69 ms.
        fun frame(ms: Long, duration: Long, deadline: Long) =
            budget.acceptFrame(duration * 1_000_000, deadline * 1_000_000, ms * 1_000_000)
        assertTrue(frame(150, 116, 50))
        assertTrue(frame(167, 118, 117))
        assertTrue(frame(183, 131, 133))
        assertTrue(frame(267, 68, 67))
        assertTrue(frame(300, 50, 67))
    }

    @Test fun aDeepQueueWithFastOutputStillHasAHardLatencyLimit() {
        val budget = FrostBudget(0)
        for (ms in 0L..225L step 25) {
            assertTrue(budget.acceptFrame(90_000_000L, 40_000_000L, ms * 1_000_000))
        }
        assertFalse(budget.acceptFrame(90_000_000L, 40_000_000L, 250_000_000L))
    }

    @Test fun repeatedSevereStallsAreNotTreatedAsIdleGestures() {
        val budget = FrostBudget(0)
        assertTrue(budget.acceptFrame(300_000_000L, 33_000_000L, 0))
        assertTrue(budget.acceptFrame(300_000_000L, 33_000_000L, 300_000_000L))
        assertFalse(budget.acceptFrame(300_000_000L, 33_000_000L, 600_000_000L))
    }

    @Test fun doNotBlameTheFrostForFramesBeforeItsFirstVisibleDraw() {
        val budget = FrostBudget(0)
        repeat(4) { assertTrue(budget.acceptFrame(120_000_000, firstMaskDrawNs = -1L)) }
        fun frame(ms: Long, duration: Long, deadline: Long) =
            budget.acceptFrame(duration * 1_000_000, deadline * 1_000_000, ms * 1_000_000, 117_000_000)
        // Reports for initial off-dial frames can arrive after the first mask draw.
        assertTrue(frame(17, 122, 117))
        assertTrue(frame(117, 81, 50))
        assertTrue(frame(133, 94, 83))
        assertTrue(frame(150, 99, 83))
        assertTrue(frame(200, 67, 66))
        assertTrue(frame(233, 51, 50))
        assertTrue(frame(250, 51, 67))
        assertTrue(frame(300, 120, 33))
        assertTrue(frame(360, 120, 33))
        assertFalse(frame(420, 120, 33))
    }
}
