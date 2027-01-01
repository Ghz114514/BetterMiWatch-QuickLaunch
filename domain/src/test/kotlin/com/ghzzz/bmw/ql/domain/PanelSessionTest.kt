package com.ghzzz.bmw.ql.domain

import org.junit.Assert.*
import org.junit.Test

class PanelSessionTest {
    private val trusted = EntrySignal(true, Caller.SYSTEM, true)
    private val protected = EntrySignal(true, Caller.UNKNOWN, true, protectedPair = true)
    private val ids = listOf("a", "b", "c", "d")
    private fun ready(timeout: Long = 4000L, auto: Boolean = true, list: List<String> = ids) =
        PanelSession(41L, 0).apply {
            assertTrue(attach(10))
            loaded(list, timeout, auto, 12)
            onFrame(15)
            assertNull(focused(20))
        }

    @Test fun onlyIdleExpiryAsksForAVisibleExit() {
        for (timeout in QuickConfig.IDLE_VALUES) {
            val session = ready(timeout)
            assertTrue(session.alive(timeout + 19))
            assertFalse(session.alive(timeout + 20))
            assertTrue(session.expiredWhileIdle)
            assertEquals(Phase.CLOSED, session.phase)
            assertNull(session.tap("a", 0, timeout + 20))
            val lost = ready(timeout)
            lost.loseFocus(100)
            assertFalse(lost.alive(350))
            assertFalse(lost.expiredWhileIdle)
            val launching = ready(timeout)
            assertNotNull(launching.tap("a", 0, 100))
            assertFalse(launching.alive(1100))
            assertFalse(launching.expiredWhileIdle)
        }
        val cold = PanelSession(1L, 0)
        assertFalse(cold.alive(2100))
        assertFalse(cold.expiredWhileIdle)
    }

    @Test fun waitsForRealFrameAndFocus() {
        val s = PanelSession(1, 1)
        assertEquals(EntryDecision.BUSY, s.entry(trusted, 2))
        assertFalse(s.active)
        assertTrue(s.attach(3))
        assertFalse(s.attach(4))
        s.focused(5)
        s.onFrame(6)
        s.loaded(ids, 4000, true, 7)
        assertNull(s.tap("a", 0, 8))
        s.onFrame(9)
        assertTrue(s.active)
    }

    @Test fun emptyHasNoConfirmationOrTimeout() {
        val s = ready(list = emptyList())
        assertEquals(Phase.EMPTY, s.phase)
        assertTrue(s.alive(200000))
        assertNull(s.selected)
        assertNull(s.tap("a", 0, 200001))
        assertEquals(EntryDecision.NOT_ARMED, s.entry(trusted, 200002))
        s.loseFocus(200003)
        assertFalse(s.alive(200004))
    }

    @Test fun duplicateEntryDuringLoadCannotConfirm() {
        val s = PanelSession(1, 50)
        assertEquals(EntryDecision.BUSY, s.entry(trusted, 53))
        assertFalse(s.alive(2050))
        assertFalse(s.attach(2051))
    }

    @Test fun lostThenEntryThenRefocusCommitsOnce() {
        val s = ready()
        s.moveTo(1, 110)
        s.loseFocus(112)
        assertEquals(EntryDecision.ACCEPTED, s.entry(trusted, 170))
        assertEquals(EntryDecision.BUSY, s.entry(trusted, 171))
        val token = s.focused(190)!!
        assertEquals("b", token.component)
        assertNull(s.focused(192))
        assertNull(s.tap("b", s.epoch, 193))
        assertTrue(s.consume(token, true, 194))
        assertFalse(s.consume(token, true, 195))
    }

    @Test fun entryCanArriveBeforeWindowPause() {
        val s = ready()
        assertEquals(EntryDecision.ACCEPTED, s.entry(trusted, 81))
        s.loseFocus(82)
        s.loseFocus(90)
        assertEquals("a", s.focused(96)?.component)
    }

    @Test fun noCandidateMeansNoLaunchOnResume() {
        val s = ready()
        s.loseFocus(53)
        assertNull(s.focused(55))
        assertNull(s.focused(57))
        assertTrue(s.active)
    }

    @Test fun identityAndReadinessAreIndependent() {
        for (caller in listOf(Caller.UNKNOWN, Caller.OTHER)) {
            val s = ready()
            s.loseFocus(51)
            assertEquals(EntryDecision.NO_IDENTITY, s.entry(trusted.copy(caller = caller), 54))
            assertNull(s.focused(56))
        }
        assertEquals(EntryDecision.NOT_VALIDATED, ready().entry(trusted.copy(approvedFirmware = false), 100))
        assertEquals(EntryDecision.NOT_SINGLE, ready().entry(trusted.copy(quickSingle = false), 100))
        assertEquals(EntryDecision.TOUCH_ONLY, ready(auto = false).entry(trusted, 100))
    }

    @Test fun lateFocusCannotConsume() {
        val s = ready()
        s.loseFocus(500)
        s.entry(trusted, 501)
        assertNull(s.focused(1001))
        assertFalse(s.active)
    }

    @Test fun repeatedLossDoesNotExtendHandoff() {
        val s = ready()
        s.loseFocus(100)
        s.loseFocus(298)
        assertEquals(EntryDecision.OPEN, s.entry(trusted, 351))
        assertEquals(Phase.CLOSED, s.phase)
    }

    @Test fun focusLossWhileResolvingInvalidatesToken() {
        val s = ready()
        val t = s.tap("c", 0, 100)!!
        s.loseFocus(101)
        assertFalse(s.consume(t, true, 103))
        assertNull(s.focused(104))
    }

    @Test fun futureCallbacksCannotReplayAcrossInstances() {
        val old = ready().tap("a", 0, 80)!!
        val s = ready()
        val new = s.tap("a", 0, 80)!!
        assertFalse(s.consume(old, true, 90))
        assertTrue(s.consume(new, true, 91))
    }

    @Test fun explicitStopAndTimeLimitCancelPending() {
        for (timeout in QuickConfig.IDLE_VALUES) {
            val s = ready(timeout)
            s.entry(trusted, timeout + 19)
            assertNull(s.focused(timeout + 20))
            val x = ready(timeout)
            x.entry(trusted, 101)
            x.close()
            assertNull(x.focused(105))
        }
    }

    @Test fun touchTargetsExactItemNotFocus() {
        val s = ready()
        assertNull(s.tap("untrusted", s.epoch, 45))
        val t = s.tap("c", s.epoch, 78)!!
        assertEquals("c", t.component)
        assertEquals(EntryDecision.BUSY, s.entry(trusted, 79))
        assertFalse(s.consume(t, false, 80))
        assertFalse(s.consume(t, true, 81))
    }

    @Test fun staleUpAfterRoundTripIsIgnored() {
        val s = ready()
        val press = s.epoch
        s.moveTo(1, 33)
        s.moveTo(0, 35)
        assertNull(s.tap("a", press, 40))
        assertEquals("a", s.selected)
    }

    @Test fun holdThenDragResetsTimeoutAndUsesNearestItem() {
        val s = ready()
        s.pauseIdle(3100)
        assertTrue(s.alive(10000))
        s.beginDrag(10001)
        s.moveTo(-1, 10010)
        assertNull(s.tap("a", s.epoch, 10012))
        s.endDrag(10018)
        assertEquals("d", s.selected)
        assertTrue(s.alive(14017))
        assertFalse(s.alive(14018))
    }

    @Test fun handoffDuringHoldKeepsOnlyRemainingTime() {
        val s = ready()
        s.pauseIdle(3990)
        s.loseFocus(5000)
        s.entry(trusted, 5010)
        assertNull(s.focused(5030))
    }

    @Test fun singleItemIgnoresWheelAndDrag() {
        val s = ready(list = listOf("only"))
        assertFalse(s.moveTo(-1, 33))
        s.beginDrag(34)
        assertEquals(Phase.READY, s.phase)
        assertEquals("only", s.selected)
    }

    @Test fun protectedReturnNeedsStableFocusedSelectionAndExactlyOneEntry() {
        val s = ready()
        assertEquals(EntryDecision.NOT_ARMED, s.entry(protected, 100))
        assertTrue(s.moveTo(2, 120))
        s.loseFocus(300)
        assertEquals(EntryDecision.ACCEPTED, s.entry(protected, 329))
        assertTrue(s.awaitingConfirmation)
        s.loseFocus(374)
        val t = s.focused(450)!!
        assertTrue(t.viaKey)
        assertEquals("c", t.component)
        assertTrue(s.consume(t, true, 460))
        assertFalse(s.consume(t, true, 461))
    }

    @Test fun noGuardNoProfileWrongUidOrMixedEventsCannotConfirm() {
        for (bad in listOf(protected.copy(protectedPair = false), protected.copy(approvedFirmware = false),
            protected.copy(caller = Caller.OTHER), protected.copy(quickSingle = false))) {
            val s = ready()
            s.loseFocus(35)
            assertNotEquals(EntryDecision.ACCEPTED, s.entry(bad, 64))
            assertNotEquals(EntryDecision.ACCEPTED, s.entry(protected, 65))
            assertFalse(s.awaitingConfirmation)
            assertNull(s.focused(104))
        }
    }

    @Test fun noProtectedReturnFromDragHoldUnsettledOrTouchOnly() {
        val dragging = ready().apply { beginDrag(32); moveTo(2, 40) }
        val holding = ready().apply { pauseIdle(49) }
        val moving = ready()
        for (s in listOf(dragging, holding, moving, ready(auto = false))) {
            s.loseFocus(100, settled = s !== moving)
            assertNotEquals(EntryDecision.ACCEPTED, s.entry(protected, 128))
            assertNull(s.focused(210))
        }
    }

    @Test fun bouncingFocusCannotOutliveOriginalExpiration() {
        val s = ready()
        s.loseFocus(111)
        assertEquals(EntryDecision.ACCEPTED, s.entry(protected, 120))
        s.loseFocus(205)
        s.loseFocus(570)
        assertNull(s.focused(620))
        assertEquals(Phase.CLOSED, s.phase)
        assertFalse(s.awaitingConfirmation)
    }
}
